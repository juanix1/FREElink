package com.freelink.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import com.freelink.app.security.LocalVault

/**
 * Small local SQLite inbox/outbox. Message bodies are encrypted before being written.
 * Routing metadata and per-peer relay attempts remain queryable for restart recovery.
 */
class MessageStore(context: Context, private val vault: LocalVault = LocalVault()) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        createMessagesTable(db)
        createRelayAttemptsTable(db)
        createFinalReceiptsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createRelayAttemptsTable(db)
        if (oldVersion < 3) db.execSQL("ALTER TABLE messages ADD COLUMN route_path TEXT NOT NULL DEFAULT '[]'")
        if (oldVersion in 2..3) {
            db.execSQL("ALTER TABLE relay_attempts ADD COLUMN forwarded_route_path TEXT NOT NULL DEFAULT '[]'")
        }
        if (oldVersion < 5) createFinalReceiptsTable(db)
    }

    private fun createMessagesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY NOT NULL,
                sender_id TEXT NOT NULL,
                recipient_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                hop_limit INTEGER NOT NULL,
                encrypted_payload TEXT NOT NULL,
                state TEXT NOT NULL,
                received INTEGER NOT NULL DEFAULT 0,
                route_path TEXT NOT NULL DEFAULT '[]'
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX messages_recipient_state ON messages(recipient_id, state)")
        db.execSQL("CREATE INDEX messages_expiry ON messages(expires_at)")
    }

    private fun createRelayAttemptsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS relay_attempts (
                message_id TEXT NOT NULL,
                peer_id TEXT NOT NULL,
                forwarded_hop_limit INTEGER NOT NULL,
                state TEXT NOT NULL,
                attempt_count INTEGER NOT NULL DEFAULT 0,
                next_attempt_at INTEGER NOT NULL,
                last_error TEXT,
                updated_at INTEGER NOT NULL,
                forwarded_route_path TEXT NOT NULL DEFAULT '[]',
                PRIMARY KEY(message_id, peer_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS relay_attempts_due ON relay_attempts(state, next_attempt_at)")
    }

    private fun createFinalReceiptsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_final_receipts (
                message_id TEXT NOT NULL,
                peer_id TEXT NOT NULL,
                receipt_json TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(message_id, peer_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS pending_final_receipts_peer ON pending_final_receipts(peer_id, expires_at)")
    }

    /**
     * Persist a final-recipient receipt before attempting reverse-path delivery.
     * The receipt is retained until message expiry so reconnects can safely replay it;
     * origin-side processing is idempotent by message ID.
     */
    @Synchronized
    fun persistFinalReceipt(
        messageId: String,
        previousPeerId: String,
        receiptJson: String,
        expiresAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        require(messageId.isNotBlank() && previousPeerId.isNotBlank()) { "Receipt identity is required" }
        require(receiptJson.isNotBlank() && receiptJson.length <= 16_384) { "Invalid receipt payload" }
        require(expiresAtMillis > nowMillis) { "Receipt is already expired" }
        val values = ContentValues().apply {
            put("message_id", messageId)
            put("peer_id", previousPeerId)
            put("receipt_json", receiptJson)
            put("expires_at", expiresAtMillis)
            put("updated_at", nowMillis)
        }
        return writableDatabase.insertWithOnConflict(
            "pending_final_receipts", null, values, SQLiteDatabase.CONFLICT_REPLACE
        ) != -1L
    }

    @Synchronized
    fun pendingFinalReceipts(
        peerId: String,
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 100
    ): List<String> {
        require(peerId.isNotBlank()) { "Peer ID is required" }
        val receipts = mutableListOf<String>()
        readableDatabase.query(
            "pending_final_receipts",
            arrayOf("receipt_json"),
            "peer_id = ? AND expires_at > ?",
            arrayOf(peerId, nowMillis.toString()),
            null, null, "updated_at ASC",
            limit.coerceIn(1, 500).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) receipts += cursor.getString(0)
        }
        return receipts
    }

    @Synchronized
    fun insert(envelope: MessageEnvelope, state: MessageState, received: Boolean): Boolean {
        val values = ContentValues().apply {
            put("id", envelope.id)
            put("sender_id", envelope.senderId)
            put("recipient_id", envelope.recipientId)
            put("created_at", envelope.createdAtMillis)
            put("expires_at", envelope.expiresAtMillis)
            put("hop_limit", envelope.hopLimit)
            put("encrypted_payload", vault.encrypt(envelope.payload))
            put("state", state.name)
            put("received", if (received) 1 else 0)
            put("route_path", JSONArray().apply { envelope.visitedDeviceIds.forEach { put(it) } }.toString())
        }
        return writableDatabase.insertWithOnConflict(
            "messages", null, values, SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    @Synchronized
    fun updateState(messageId: String, state: MessageState) {
        writableDatabase.update(
            "messages",
            ContentValues().apply { put("state", state.name) },
            "id = ?",
            arrayOf(messageId)
        )
    }

    /** Resets unacknowledged direct sends when their authenticated session closes. */
    @Synchronized
    fun resetPendingForPeer(peerId: String): Int {
        require(peerId.isNotBlank()) { "Peer ID is required" }
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.update(
            "relay_attempts",
            ContentValues().apply {
                put("state", RelayAttemptState.RETRY.name)
                put("next_attempt_at", now)
                put("last_error", "Authenticated peer session closed")
                put("updated_at", now)
            },
            "peer_id = ? AND state = ?",
            arrayOf(peerId, RelayAttemptState.WAITING_ACK.name)
        )
        return db.update(
            "messages",
            ContentValues().apply { put("state", MessageState.QUEUED.name) },
            "recipient_id = ? AND received = 0 AND state = ?",
            arrayOf(peerId, MessageState.SENT_TO_PEER.name)
        )
    }

    /** Requeues one failed transport write without downgrading a receipt that already arrived. */
    @Synchronized
    fun resetOutgoingToQueuedIfUnacknowledged(messageId: String, peerId: String): Boolean {
        require(peerId.isNotBlank()) { "Peer ID is required" }
        val updated = writableDatabase.update(
            "messages",
            ContentValues().apply { put("state", MessageState.QUEUED.name) },
            "id = ? AND recipient_id = ? AND received = 0 AND state = ?",
            arrayOf(messageId, peerId, MessageState.SENT_TO_PEER.name)
        )
        return updated > 0
    }

    /** Marks delivery only when the authenticated peer is the envelope's intended recipient. */
    @Synchronized
    fun acknowledgeOutgoing(messageId: String, authenticatedRecipientId: String): Boolean {
        require(authenticatedRecipientId.isNotBlank()) { "Authenticated recipient ID is required" }
        val updated = writableDatabase.update(
            "messages",
            ContentValues().apply { put("state", MessageState.DELIVERED.name) },
            "id = ? AND received = 0 AND recipient_id = ?",
            arrayOf(messageId, authenticatedRecipientId)
        )
        return updated > 0
    }


    @Synchronized
    fun queuedForRelay(nowMillis: Long = System.currentTimeMillis(), limit: Int = 100): List<StoredMessage> =
        queryMessages(
            selection = "expires_at > ? AND hop_limit > 0 AND received = 1 AND state = ?",
            args = arrayOf(nowMillis.toString(), MessageState.QUEUED.name),
            orderBy = "created_at ASC",
            limit = limit
        )

    /**
     * Persist a selected next hop and its decremented hop count. Existing rows are retained
     * across restarts and duplicate scheduling is idempotent for the (message, peer) pair.
     */
    @Synchronized
    fun queueRelayAttempt(
        messageId: String,
        peerId: String,
        forwardedHopLimit: Int,
        forwardedVisitedDeviceIds: List<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        require(peerId.isNotBlank() && peerId.length <= MessageEnvelope.MAX_IDENTITY_LENGTH &&
            !peerId.any { it.isISOControl() }) { "Invalid relay peer ID" }
        require(forwardedHopLimit in 0 until MessageEnvelope.DEFAULT_HOP_LIMIT) {
            "Invalid forwarded hop limit"
        }
        val db = writableDatabase
        val eligible = db.rawQuery(
            "SELECT 1 FROM messages WHERE id = ? AND received = 1 AND hop_limit > 0 AND expires_at > ?",
            arrayOf(messageId, nowMillis.toString())
        ).use { it.moveToFirst() }
        if (!eligible) return false
        require(forwardedVisitedDeviceIds.size <= MessageEnvelope.DEFAULT_HOP_LIMIT + 1 &&
            forwardedVisitedDeviceIds.distinct().size == forwardedVisitedDeviceIds.size) {
            "Invalid forwarded relay path"
        }
        val values = ContentValues().apply {
            put("forwarded_route_path", JSONArray().apply { forwardedVisitedDeviceIds.forEach { put(it) } }.toString())
            put("message_id", messageId)
            put("peer_id", peerId)
            put("forwarded_hop_limit", forwardedHopLimit)
            put("state", RelayAttemptState.QUEUED.name)
            put("attempt_count", 0)
            put("next_attempt_at", nowMillis)
            putNull("last_error")
            put("updated_at", nowMillis)
        }
        return db.insertWithOnConflict(
            "relay_attempts", null, values, SQLiteDatabase.CONFLICT_IGNORE
        ) != -1L
    }

    /** Returns due relay work with the hop count that must be placed on the forwarded envelope. */
    @Synchronized
    fun pendingRelayAttempts(
        nowMillis: Long = System.currentTimeMillis(),
        limit: Int = 100
    ): List<PersistedRelayAttempt> {
        val db = writableDatabase
        db.execSQL(
            """
            UPDATE relay_attempts
            SET state = CASE WHEN attempt_count >= ? THEN ? ELSE ? END,
                updated_at = ?
            WHERE state = ? AND next_attempt_at <= ?
            """.trimIndent(),
            arrayOf<Any?>(
                MAX_RELAY_ATTEMPTS,
                RelayAttemptState.FAILED.name,
                RelayAttemptState.RETRY.name,
                nowMillis,
                RelayAttemptState.WAITING_ACK.name,
                nowMillis
            )
        )
        val results = mutableListOf<PersistedRelayAttempt>()
        readableDatabase.rawQuery(
            """
            SELECT m.id, m.sender_id, m.recipient_id, m.created_at, m.expires_at,
                   m.encrypted_payload, r.peer_id, r.forwarded_hop_limit,
                   r.attempt_count, r.state, r.next_attempt_at, r.forwarded_route_path
            FROM relay_attempts r
            INNER JOIN messages m ON m.id = r.message_id
            WHERE m.expires_at > ? AND r.next_attempt_at <= ?
              AND r.state IN (?, ?)
            ORDER BY r.next_attempt_at ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(
                nowMillis.toString(),
                nowMillis.toString(),
                RelayAttemptState.QUEUED.name,
                RelayAttemptState.RETRY.name,
                limit.coerceIn(1, 500).toString()
            )
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val envelope = MessageEnvelope(
                    id = cursor.getString(0),
                    senderId = cursor.getString(1),
                    recipientId = cursor.getString(2),
                    createdAtMillis = cursor.getLong(3),
                    expiresAtMillis = cursor.getLong(4),
                    hopLimit = cursor.getInt(7),
                    payload = vault.decrypt(cursor.getString(5)),
                    visitedDeviceIds = decodeRoutePath(cursor.getString(11)).ifEmpty { listOf(cursor.getString(1)) }
                )
                results += PersistedRelayAttempt(
                    peerId = cursor.getString(6),
                    envelope = envelope,
                    attemptCount = cursor.getInt(8),
                    state = RelayAttemptState.valueOf(cursor.getString(9)),
                    nextAttemptAtMillis = cursor.getLong(10)
                )
            }
        }
        return results
    }

    /** A socket write is not delivery; this only records that a send was attempted. */
    @Synchronized
    fun markRelayAttemptSent(messageId: String, peerId: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        // Increment atomically in SQL rather than storing an expression as a literal value.
        val db = writableDatabase
        return db.compileStatement(
            """
            UPDATE relay_attempts
            SET state = ?, attempt_count = attempt_count + 1, next_attempt_at = ?,
                last_error = NULL, updated_at = ?
            WHERE message_id = ? AND peer_id = ? AND state IN (?, ?)
            """.trimIndent()
        ).run {
            bindString(1, RelayAttemptState.WAITING_ACK.name)
            bindLong(2, nowMillis + RELAY_ACK_TIMEOUT_MILLIS)
            bindLong(3, nowMillis)
            bindString(4, messageId)
            bindString(5, peerId)
            bindString(6, RelayAttemptState.QUEUED.name)
            bindString(7, RelayAttemptState.RETRY.name)
            executeUpdateDelete() > 0
        }
    }

    /** Requeues a failed/timed-out next-hop send with bounded exponential backoff. */
    @Synchronized
    fun retryRelayAttempt(
        messageId: String,
        peerId: String,
        error: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val db = writableDatabase
        val attempts = db.rawQuery(
            "SELECT attempt_count FROM relay_attempts WHERE message_id = ? AND peer_id = ?",
            arrayOf(messageId, peerId)
        ).use { if (it.moveToFirst()) it.getInt(0) else return false }
        val exhausted = attempts >= MAX_RELAY_ATTEMPTS
        val delay = RelayRetrySchedule.retryDelayMillis(attempts)
        val values = ContentValues().apply {
            put("state", if (exhausted) RelayAttemptState.FAILED.name else RelayAttemptState.RETRY.name)
            put("next_attempt_at", nowMillis + delay)
            put("last_error", error.take(256))
            put("updated_at", nowMillis)
        }
        return db.update(
            "relay_attempts", values,
            "message_id = ? AND peer_id = ? AND state IN (?, ?, ?)",
            arrayOf(
                messageId, peerId,
                RelayAttemptState.WAITING_ACK.name,
                RelayAttemptState.QUEUED.name,
                RelayAttemptState.RETRY.name
            )
        ) > 0
    }

    /** Stops outstanding relay retries after a separately authenticated final-delivery receipt. */
    @Synchronized
    fun cancelRelayAttempts(messageId: String, nowMillis: Long = System.currentTimeMillis()): Int {
        val values = ContentValues().apply {
            put("state", RelayAttemptState.CANCELLED.name)
            put("updated_at", nowMillis)
        }
        return writableDatabase.update(
            "relay_attempts", values,
            "message_id = ? AND state IN (?, ?, ?)",
            arrayOf(
                messageId,
                RelayAttemptState.QUEUED.name,
                RelayAttemptState.RETRY.name,
                RelayAttemptState.WAITING_ACK.name
            )
        )
    }

    /** A next-hop receipt is not final-recipient delivery; it only completes this hop's attempt. */
    @Synchronized
    fun acknowledgeRelayHop(messageId: String, peerId: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val values = ContentValues().apply {
            put("state", RelayAttemptState.ACCEPTED.name)
            put("updated_at", nowMillis)
            putNull("last_error")
        }
        return writableDatabase.update(
            "relay_attempts", values, "message_id = ? AND peer_id = ? AND state = ?",
            arrayOf(messageId, peerId, RelayAttemptState.WAITING_ACK.name)
        ) > 0
    }

    @Synchronized
    fun pendingOutgoing(nowMillis: Long = System.currentTimeMillis(), limit: Int = 100): List<StoredMessage> =
        queryMessages(
            selection = "expires_at > ? AND received = 0 AND state = ?",
            args = arrayOf(nowMillis.toString(), MessageState.QUEUED.name),
            orderBy = "created_at ASC",
            limit = limit
        )

    @Synchronized
    fun findMessage(messageId: String): StoredMessage? {
        require(messageId.isNotBlank()) { "Message ID is required" }
        return queryMessages("id = ?", arrayOf(messageId), "created_at ASC", 1).firstOrNull()
    }

    @Synchronized
    fun recentMessages(limit: Int = 100): List<StoredMessage> =
        queryMessages(null, emptyArray(), "created_at DESC", limit).asReversed()

    private fun queryMessages(
        selection: String?,
        args: Array<String>,
        orderBy: String,
        limit: Int
    ): List<StoredMessage> {
        val results = mutableListOf<StoredMessage>()
        readableDatabase.query(
            "messages", null, selection, args, null, null, orderBy,
            limit.coerceIn(1, 500).toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val envelope = MessageEnvelope(
                    id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                    senderId = cursor.getString(cursor.getColumnIndexOrThrow("sender_id")),
                    recipientId = cursor.getString(cursor.getColumnIndexOrThrow("recipient_id")),
                    createdAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                    expiresAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow("expires_at")),
                    hopLimit = cursor.getInt(cursor.getColumnIndexOrThrow("hop_limit")),
                    payload = vault.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("encrypted_payload"))),
                    visitedDeviceIds = decodeRoutePath(
                        cursor.getString(cursor.getColumnIndexOrThrow("route_path"))
                    ).ifEmpty { listOf(cursor.getString(cursor.getColumnIndexOrThrow("sender_id"))) }
                )
                results += StoredMessage(
                    envelope,
                    MessageState.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("state"))),
                    cursor.getInt(cursor.getColumnIndexOrThrow("received")) == 1
                )
            }
        }
        return results
    }

    private fun decodeRoutePath(encoded: String): List<String> {
        val json = JSONArray(encoded)
        return (0 until json.length()).map { json.getString(it) }
    }

    @Synchronized
    fun clearAllMessages(): Int {
        val db = writableDatabase
        db.delete("relay_attempts", null, null)
        db.delete("pending_final_receipts", null, null)
        return db.delete("messages", null, null)
    }

    @Synchronized
    fun pruneExpired(nowMillis: Long = System.currentTimeMillis()): Int {
        val db = writableDatabase
        db.delete("pending_final_receipts", "expires_at <= ?", arrayOf(nowMillis.toString()))
        db.delete(
            "relay_attempts",
            "message_id IN (SELECT id FROM messages WHERE expires_at <= ?)",
            arrayOf(nowMillis.toString())
        )
        return db.delete("messages", "expires_at <= ?", arrayOf(nowMillis.toString()))
    }

    @Synchronized
    fun messageCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM messages", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    companion object {
        private const val DATABASE_NAME = "freelink_messages.db"
        private const val DATABASE_VERSION = 5
        const val RELAY_ACK_TIMEOUT_MILLIS = RelayRetrySchedule.ACK_TIMEOUT_MILLIS
        private const val MAX_RELAY_ATTEMPTS = RelayRetrySchedule.MAX_ATTEMPTS
    }
}

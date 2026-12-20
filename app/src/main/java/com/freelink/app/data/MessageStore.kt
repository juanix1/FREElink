package com.freelink.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.freelink.app.security.LocalVault

/**
 * Small local SQLite outbox/inbox. Message bodies are encrypted before being written.
 * The database stores routing metadata separately so expired/duplicate messages can be managed.
 */
class MessageStore(context: Context, private val vault: LocalVault = LocalVault()) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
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
                received INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX messages_recipient_state ON messages(recipient_id, state)")
        db.execSQL("CREATE INDEX messages_expiry ON messages(expires_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future schema migrations must be explicit; never silently discard user messages.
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

    /** Marks delivery only for a message this device originally sent. */
    @Synchronized
    fun acknowledgeOutgoing(messageId: String): Boolean {
        val updated = writableDatabase.update(
            "messages",
            ContentValues().apply { put("state", MessageState.DELIVERED.name) },
            "id = ? AND received = 0",
            arrayOf(messageId)
        )
        return updated > 0
    }

    @Synchronized
    fun queuedForRelay(nowMillis: Long = System.currentTimeMillis(), limit: Int = 100): List<StoredMessage> {
        val results = mutableListOf<StoredMessage>()
        readableDatabase.query(
            "messages",
            null,
            "expires_at > ? AND hop_limit > 0 AND received = 1 AND state = ?",
            arrayOf(nowMillis.toString(), MessageState.QUEUED.name),
            null,
            null,
            "created_at ASC",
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
                    payload = vault.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("encrypted_payload")))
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


    /**
     * Returns this device's unexpired outgoing messages that still await a recipient ACK.
     * Re-sending after reconnect is safe only because receivers deduplicate message IDs.
     */
    @Synchronized
    fun pendingOutgoing(nowMillis: Long = System.currentTimeMillis(), limit: Int = 100): List<StoredMessage> {
        val results = mutableListOf<StoredMessage>()
        readableDatabase.query(
            "messages",
            null,
            "expires_at > ? AND received = 0 AND state = ?",
            arrayOf(nowMillis.toString(), MessageState.QUEUED.name),
            null,
            null,
            "created_at ASC",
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
                    payload = vault.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("encrypted_payload")))
                )
                results += StoredMessage(envelope, MessageState.QUEUED, false)
            }
        }
        return results
    }

    @Synchronized
    fun recentMessages(limit: Int = 100): List<StoredMessage> {
        val results = mutableListOf<StoredMessage>()
        readableDatabase.query(
            "messages",
            null,
            null,
            null,
            null,
            null,
            "created_at DESC",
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
                    payload = vault.decrypt(cursor.getString(cursor.getColumnIndexOrThrow("encrypted_payload")))
                )
                results += StoredMessage(
                    envelope,
                    MessageState.valueOf(cursor.getString(cursor.getColumnIndexOrThrow("state"))),
                    cursor.getInt(cursor.getColumnIndexOrThrow("received")) == 1
                )
            }
        }
        return results.asReversed()
    }

    @Synchronized
    fun clearAllMessages(): Int = writableDatabase.delete("messages", null, null)

    @Synchronized
    fun pruneExpired(nowMillis: Long = System.currentTimeMillis()): Int =
        writableDatabase.delete("messages", "expires_at <= ?", arrayOf(nowMillis.toString()))

    @Synchronized
    fun messageCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM messages", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    companion object {
        private const val DATABASE_NAME = "freelink_messages.db"
        private const val DATABASE_VERSION = 1
    }
}

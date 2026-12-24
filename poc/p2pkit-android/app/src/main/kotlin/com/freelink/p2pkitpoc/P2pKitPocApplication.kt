package com.freelink.p2pkitpoc

import android.app.Application
import dev.p2pkit.core.android.P2pKitAndroid

class P2pKitPocApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        P2pKitAndroid.initialize(applicationContext)
    }
}

package org.futo.inputmethod.latin.uix.collections

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/** System-only screen-off notification. A locked screen must not retain a private picker. */
class SequenceLockObserver(private val context: Context, private val revoke: () -> Unit) : AutoCloseable {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) revoke()
        }
    }
    private var registered = false
    init {
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        registered = true
    }
    override fun close() {
        if (registered) {
            registered = false
            context.unregisterReceiver(receiver)
        }
    }
}

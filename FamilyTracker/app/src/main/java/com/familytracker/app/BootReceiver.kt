package com.familytracker.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (Prefs(c).serviceEnabled) {
            ChildService.start(c)
            KeepAliveWorker.schedule(c)
        }
    }
}

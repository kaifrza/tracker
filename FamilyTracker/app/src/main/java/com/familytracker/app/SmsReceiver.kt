package com.familytracker.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/** Parent phone: child ka "FTLOC lat lng ts bat" SMS pakadta hai */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (Prefs(c).role != "parent") return
        for (m in Telephony.Sms.Intents.getMessagesFromIntent(i)) {
            val body = m.messageBody?.trim() ?: continue
            if (!body.startsWith("FTLOC ")) continue
            val p = body.split(" ")
            if (p.size < 5) continue
            val lat = p[1].toDoubleOrNull() ?: continue
            val lng = p[2].toDoubleOrNull() ?: continue
            val ts = p[3].toLongOrNull() ?: System.currentTimeMillis()
            val pr = Prefs(c)
            if (ts >= pr.smsTs) {
                pr.smsLat = lat; pr.smsLng = lng; pr.smsTs = ts
                pr.smsBat = p[4].toIntOrNull() ?: -1
            }
        }
    }
}

package com.familytracker.app

import android.content.Context

class Prefs(c: Context) {
    private val sp = c.applicationContext.getSharedPreferences("ft", Context.MODE_PRIVATE)

    var role: String
        get() = sp.getString("role", "") ?: ""
        set(v) { sp.edit().putString("role", v).apply() }
    var parentPhone: String
        get() = sp.getString("phone", "") ?: ""
        set(v) { sp.edit().putString("phone", v).apply() }
    var pin: String
        get() = sp.getString("pin", "") ?: ""
        set(v) { sp.edit().putString("pin", v).apply() }
    var serviceEnabled: Boolean
        get() = sp.getBoolean("svc", false)
        set(v) { sp.edit().putBoolean("svc", v).apply() }
    var autostartDone: Boolean
        get() = sp.getBoolean("auto", false)
        set(v) { sp.edit().putBoolean("auto", v).apply() }

    // Parent side: SMS se aayi location
    var smsTs: Long
        get() = sp.getLong("sTs", 0L)
        set(v) { sp.edit().putLong("sTs", v).apply() }
    var smsLat: Double
        get() = sp.getString("sLat", "0")?.toDoubleOrNull() ?: 0.0
        set(v) { sp.edit().putString("sLat", v.toString()).apply() }
    var smsLng: Double
        get() = sp.getString("sLng", "0")?.toDoubleOrNull() ?: 0.0
        set(v) { sp.edit().putString("sLng", v.toString()).apply() }
    var smsBat: Int
        get() = sp.getInt("sBat", -1)
        set(v) { sp.edit().putInt("sBat", v).apply() }

    // Parent side: last known (internet) location cache - app kholte hi turant dikhane ke liye
    var lastTs: Long
        get() = sp.getLong("lTs", 0L)
        set(v) { sp.edit().putLong("lTs", v).apply() }
    var lastLat: Double
        get() = sp.getString("lLat", "0")?.toDoubleOrNull() ?: 0.0
        set(v) { sp.edit().putString("lLat", v.toString()).apply() }
    var lastLng: Double
        get() = sp.getString("lLng", "0")?.toDoubleOrNull() ?: 0.0
        set(v) { sp.edit().putString("lLng", v.toString()).apply() }
    var lastAcc: Double
        get() = sp.getString("lAcc", "0")?.toDoubleOrNull() ?: 0.0
        set(v) { sp.edit().putString("lAcc", v.toString()).apply() }
    var lastBat: Int
        get() = sp.getInt("lBat", -1)
        set(v) { sp.edit().putInt("lBat", v).apply() }

    var themeDark: Int   // -1 = system/unset, 0 = light, 1 = dark
        get() = sp.getInt("themeDark", -1)
        set(v) { sp.edit().putInt("themeDark", v).apply() }
    var lastSentTs: Long
        get() = sp.getLong("sent", 0L)
        set(v) { sp.edit().putLong("sent", v).apply() }
}

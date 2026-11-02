package com.familytracker.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.content.ContextCompat

class ChildActivity : Activity() {
    private class Row(val title: String, val hint: String, val check: () -> Boolean, val action: () -> Unit) {
        lateinit var badge: TextView
    }

    private lateinit var p: Pal
    private lateinit var prefs: Prefs
    private val rows = mutableListOf<Row>()
    private lateinit var status: TextView
    private lateinit var sub: TextView
    private lateinit var toggle: TextView
    private lateinit var phone: EditText
    private lateinit var pin: EditText

    private fun granted(x: String) = ContextCompat.checkSelfPermission(this, x) == PackageManager.PERMISSION_GRANTED
    private fun fineOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun locOk() = fineOk() && (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        p = Pal(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(p.bg); addView(col) })

        // Hero card
        val hero = cardBox(p)
        status = label("", 22f, p.text, true)
        sub = label("Ye phone family ke saath location share karta hai", 13f, p.sub)
        hero.addView(status)
        hero.addView(sub, lpm(top = 4))
        toggle = pill("", p.accent, Color.WHITE) { onToggle() }
        hero.addView(toggle, lpm(top = 16))
        col.addView(hero)

        // Setup rows
        col.addView(label("SETUP (sirf ek baar)", 12f, p.sub, true), lpm(top = 22))
        val setup = cardBox(p)
        rows.add(Row("Location", "\"Allow all the time\" chuno", { locOk() }) { askLocation() })
        rows.add(Row("SMS", "Net band ho to SMS se location. Grey ho to ⋮ > Allow restricted settings",
            { granted(Manifest.permission.SEND_SMS) }) { requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 2) })
        rows.add(Row("Do Not Disturb", "Silent mode mein bhi ring bajegi",
            { getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        })
        rows.add(Row("Battery", "\"No restrictions\" / Allow chuno",
            { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) }) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) { openAppSettings() }
        })
        rows.add(Row("Autostart", "Redmi/Vivo: Autostart ON karo (manual)", { prefs.autostartDone }) {
            prefs.autostartDone = true
            openAutostart()
        })
        rows.forEachIndexed { i, r ->
            if (i > 0) setup.addView(View(this).apply { setBackgroundColor(p.field) }, lpm(-1, 1, 0))
            setup.addView(buildRow(r))
        }
        col.addView(setup, lpm(top = 8))
        col.addView(label("Tip: Recent apps mein is app ko neeche kheench kar 🔒 lock karo.", 12f, p.sub), lpm(top = 8))

        // Settings
        col.addView(label("SETTINGS", 12f, p.sub, true), lpm(top = 22))
        val set = cardBox(p)
        phone = input("Parent ka mobile number (SMS ke liye)", p, InputType.TYPE_CLASS_PHONE).apply { setText(prefs.parentPhone) }
        set.addView(phone)
        pin = input("Stop PIN (optional)", p, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        set.addView(pin, lpm(top = 10))
        set.addView(pill("Save", p.field, p.text) {
            prefs.parentPhone = phone.text.toString().trim()
            if (pin.text.isNotEmpty()) prefs.pin = pin.text.toString()
            toast("Save ho gaya")
        }, lpm(top = 12))
        col.addView(set, lpm(top = 8))
    }

    private fun buildRow(r: Row): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            setOnClickListener { r.action() }
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(label(r.title, 15f, p.text, true))
        left.addView(label(r.hint, 12f, p.sub))
        row.addView(left, lpm(0, -2, 0, 1f))
        r.badge = TextView(this).apply { textSize = 13f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        row.addView(r.badge)
        return row
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        for (r in rows) {
            val done = r.check()
            r.badge.apply {
                if (done) {
                    text = "✓ Done"; setTextColor(p.ok); background = null; setPadding(dp(8), dp(6), dp(8), dp(6))
                } else {
                    text = "Allow"; setTextColor(Color.WHITE); background = rounded(p.accent, 10)
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                }
            }
        }
        val on = prefs.serviceEnabled
        status.text = if (on) "● Tracking ON" else "● Tracking OFF"
        status.setTextColor(if (on) p.ok else p.bad)
        toggle.text = if (on) "■  STOP tracking" else "▶  START tracking"
        toggle.background = rounded(if (on) p.bad else p.accent, 14)
    }

    private fun onToggle() {
        if (prefs.serviceEnabled) { if (prefs.pin.isEmpty()) stopAll() else askPin(); return }
        prefs.parentPhone = phone.text.toString().trim()
        if (!locOk()) { toast("Pehle Location: Allow all the time do"); return }
        prefs.serviceEnabled = true
        ChildService.start(this)
        KeepAliveWorker.schedule(this)
        refresh()
    }

    private fun askLocation() {
        if (Build.VERSION.SDK_INT >= 30) {
            // Android 11+: pehle normal location, phir "all the time" Settings se
            if (!fineOk()) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
            } else {
                toast("Permissions > Location > Allow all the time")
                openAppSettings()
            }
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION
                ), 1
            )
        }
    }

    private fun stopAll() {
        prefs.serviceEnabled = false
        stopService(Intent(this, ChildService::class.java))
        KeepAliveWorker.cancel(this)
        refresh()
    }

    private fun askPin() {
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD }
        AlertDialog.Builder(this).setTitle("PIN daalo").setView(et)
            .setPositiveButton("OK") { _, _ ->
                if (et.text.toString() == prefs.pin) stopAll() else toast("Galat PIN")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openAutostart() {
        val targets = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
        )
        for (t in targets) {
            try { startActivity(Intent().setComponent(t)); return } catch (_: Exception) {}
        }
        openAppSettings()
    }

    override fun onRequestPermissionsResult(rc: Int, perms: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, perms, r)
        refresh()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

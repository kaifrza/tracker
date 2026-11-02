package com.familytracker.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.*
import androidx.core.content.ContextCompat

class ChildActivity : Activity() {
    private val rows = mutableListOf<Triple<Button, String, () -> Boolean>>()
    private lateinit var info: TextView
    private lateinit var phone: EditText
    private lateinit var pin: EditText
    private lateinit var prefs: Prefs

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun locOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        setContentView(ScrollView(this).apply { addView(col) })

        col.addView(TextView(this).apply { text = "Child phone setup"; textSize = 22f })
        info = TextView(this).apply { setPadding(0, dp(8), 0, dp(12)) }
        col.addView(info)

        addRow(col, "1. Location: Allow all the time", { locOk() }) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION
                ), 1
            )
        }
        addRow(col, "2. SMS permission (net band hone par)", { granted(Manifest.permission.SEND_SMS) }) {
            requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 2)
        }
        addRow(col, "3. Do Not Disturb access (silent mein ring)", {
            getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        }) { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        addRow(col, "4. Battery: No restrictions", {
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        }) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) { openAppSettings() }
        }
        addRow(col, "5. Autostart ON (Redmi/Vivo) - manual", { prefs.autostartDone }) {
            prefs.autostartDone = true
            openAutostart()
        }
        col.addView(TextView(this).apply {
            text = "Tip: Recent apps mein is app ko neeche kheench kar LOCK karo."
            setPadding(0, dp(4), 0, dp(12))
        })

        phone = EditText(this).apply {
            hint = "Parent ka mobile number (SMS fallback ke liye)"
            inputType = InputType.TYPE_CLASS_PHONE
            setText(prefs.parentPhone)
        }
        col.addView(phone)
        pin = EditText(this).apply {
            hint = "Stop PIN (optional)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        col.addView(pin)
        col.addView(Button(this).apply {
            text = "PIN save karo"
            setOnClickListener { prefs.pin = pin.text.toString(); toast("PIN save ho gaya") }
        })

        col.addView(Button(this).apply {
            text = "▶ START tracking"
            setOnClickListener {
                prefs.parentPhone = phone.text.toString().trim()
                if (!locOk()) { toast("Pehle Location permission do"); return@setOnClickListener }
                prefs.serviceEnabled = true
                ChildService.start(this@ChildActivity)
                KeepAliveWorker.schedule(this@ChildActivity)
                refresh()
                toast("Tracking chalu")
            }
        })
        col.addView(Button(this).apply {
            text = "■ STOP tracking"
            setOnClickListener {
                if (prefs.pin.isEmpty()) stopAll() else askPin()
            }
        })
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        rows.forEach { (btn, label, check) -> btn.text = (if (check()) "✅ " else "⬜ ") + label }
        info.text = if (prefs.serviceEnabled) "Status: 🟢 Tracking ON" else "Status: 🔴 Tracking OFF"
    }

    private fun addRow(col: LinearLayout, label: String, check: () -> Boolean, action: () -> Unit) {
        val btn = Button(this).apply { isAllCaps = false; setOnClickListener { action() } }
        col.addView(btn)
        rows.add(Triple(btn, label, check))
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
            try {
                startActivity(Intent().setComponent(t))
                return
            } catch (_: Exception) {}
        }
        openAppSettings()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        refresh()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

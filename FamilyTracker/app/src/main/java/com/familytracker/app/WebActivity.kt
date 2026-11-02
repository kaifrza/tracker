package com.familytracker.app

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * Poora UI assets/web/index.html (HTML/CSS/JS) mein hai.
 * Ye activity sirf WebView host karti hai aur JS <-> Firebase/Android ka bridge hai.
 */
class WebActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var prefs: Prefs
    private val main = Handler(Looper.getMainLooper())

    private var root: DatabaseReference? = null
    private val listeners = mutableListOf<Pair<String, ValueEventListener>>()

    // parent state
    private var lat = 0.0; private var lng = 0.0; private var locTs = 0L
    private var acc = 0.0; private var locBat = -1
    private var hbTs = 0L; private var hbBat = -1; private var hbChg = false; private var hbNet = true
    private var mode = ""; private var ringOn = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        prefs = Prefs(this)
        web = WebView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.setSupportZoom(false)
            overScrollMode = WebView.OVER_SCROLL_NEVER
            webViewClient = object : WebViewClient() {
                // Sirf apna local page; koi bahar ka link nahi khulega
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
            }
            addJavascriptInterface(Bridge(), "Android")
            loadUrl("file:///android_asset/web/index.html")
        }
        setContentView(web)
    }

    inner class Bridge {
        @JavascriptInterface
        fun call(name: String, arg: String) {
            main.post {
                val a = try { JSONObject(if (arg.isEmpty()) "{}" else arg) } catch (_: Exception) { JSONObject() }
                handle(name, a)
            }
        }
    }

    private fun emit(name: String, o: JSONObject = JSONObject()) {
        val js = "window.onNative(${JSONObject.quote(name)},${JSONObject.quote(o.toString())})"
        web.evaluateJavascript(js, null)
    }

    private fun toast(m: String) = emit("toast", JSONObject().put("m", m))

    private fun handle(name: String, a: JSONObject) {
        when (name) {
            "boot" -> {
                val u = FirebaseAuth.getInstance().currentUser
                if (u != null && prefs.role.isNotEmpty()) {
                    emit("boot", JSONObject().put("loggedIn", true).put("role", prefs.role))
                    attach()
                } else emit("boot", JSONObject().put("loggedIn", false))
            }
            "login" -> login(a)
            "logout" -> {
                detach()
                FirebaseAuth.getInstance().signOut()
                prefs.role = ""
            }
            "ring" -> {
                val on = a.optBoolean("on")
                cmd("ringOn", on)
                if (on) cmd("locateNow", U.now())
            }
            "locate" -> cmd("locateNow", U.now())
            "live" -> { cmd("liveUntil", U.now() + 3 * 60_000L); pushState() }
            "route" -> loadRoute()
            "perms" -> pushPerms()
            "perm" -> perm(a.optString("name"))
            "track" -> track(a)
            "save" -> {
                prefs.parentPhone = a.optString("phone")
                val pin = a.optString("pin")
                if (pin.isNotEmpty()) prefs.pin = pin
                pushPerms()
            }
        }
    }

    // ---------- Auth ----------
    private fun login(a: JSONObject) {
        val email = a.optString("email"); val pass = a.optString("pass")
        val role = a.optString("role", "parent")
        val auth = FirebaseAuth.getInstance()
        val t = if (a.optBoolean("create")) auth.createUserWithEmailAndPassword(email, pass)
        else auth.signInWithEmailAndPassword(email, pass)
        t.addOnSuccessListener {
            prefs.role = role
            emit("auth", JSONObject().put("ok", true).put("role", role))
            attach()
        }.addOnFailureListener {
            emit("auth", JSONObject().put("ok", false).put("error", it.message ?: "Error"))
        }
    }

    private fun attach() {
        if (prefs.role == "parent") attachParent() else pushPerms()
    }

    private fun detach() {
        listeners.forEach { (p, l) -> root?.child(p)?.removeEventListener(l) }
        listeners.clear()
        root = null
    }

    // ---------- Parent ----------
    private fun attachParent() {
        detach()
        root = U.ref() ?: return
        lat = prefs.lastLat; lng = prefs.lastLng; locTs = prefs.lastTs; acc = prefs.lastAcc; locBat = prefs.lastBat
        pushState() // pichli known location turant
        listen("loc") { s ->
            lat = num(s, "lat"); lng = num(s, "lng"); locTs = num(s, "ts").toLong()
            acc = num(s, "acc"); locBat = num(s, "bat").toInt()
            if (locTs > 0) {
                prefs.lastLat = lat; prefs.lastLng = lng; prefs.lastTs = locTs; prefs.lastAcc = acc; prefs.lastBat = locBat
            }
            pushState()
        }
        listen("hb") { s ->
            hbTs = num(s, "ts").toLong(); hbBat = num(s, "bat").toInt()
            hbChg = (s.child("chg").value as? Boolean) ?: false
            hbNet = (s.child("net").value as? Boolean) ?: true
            mode = (s.child("mode").value as? String) ?: ""
            pushState()
        }
        listen("cmd") { s -> ringOn = (s.child("ringOn").value as? Boolean) ?: false; pushState() }
        cleanOldHistory()
    }

    private fun num(s: DataSnapshot, k: String) = (s.child(k).value as? Number)?.toDouble() ?: 0.0

    private fun listen(path: String, f: (DataSnapshot) -> Unit) {
        val r = root ?: return
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { f(s) }
            override fun onCancelled(e: DatabaseError) {}
        }
        r.child(path).addValueEventListener(l)
        listeners.add(Pair(path, l))
    }

    private fun cmd(k: String, v: Any) {
        (root ?: U.ref())?.child("cmd")?.child(k)?.setValue(v)
    }

    private fun pushState() {
        if (prefs.role != "parent") return
        val o = JSONObject()
            .put("lat", lat).put("lng", lng).put("ts", locTs).put("acc", acc).put("bat", locBat)
            .put("hbTs", hbTs).put("hbBat", hbBat).put("hbChg", hbChg).put("hbNet", hbNet)
            .put("mode", mode).put("ringOn", ringOn)
            .put("smsLat", prefs.smsLat).put("smsLng", prefs.smsLng)
            .put("smsTs", prefs.smsTs).put("smsBat", prefs.smsBat)
        emit("state", o)
    }

    private fun loadRoute() {
        val since = (U.now() - 24 * 3600_000L).toDouble()
        (root ?: U.ref())?.child("hist")?.orderByChild("ts")?.startAt(since)
            ?.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    val arr = JSONArray()
                    s.children.forEach { arr.put(JSONArray().put(num(it, "lat")).put(num(it, "lng"))) }
                    emit("route", JSONObject().put("pts", arr))
                }
                override fun onCancelled(e: DatabaseError) {}
            })
    }

    /** 30 din se purani history delete (free quota safe) */
    private fun cleanOldHistory() {
        val cutoff = (U.now() - 30L * 24 * 3600_000L).toDouble()
        root?.child("hist")?.orderByChild("ts")?.endAt(cutoff)
            ?.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) { s.children.forEach { it.ref.removeValue() } }
                override fun onCancelled(e: DatabaseError) {}
            })
    }

    // ---------- Child ----------
    private fun granted(x: String) = ContextCompat.checkSelfPermission(this, x) == PackageManager.PERMISSION_GRANTED
    private fun fineOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun locOk() = fineOk() && (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun pushPerms() {
        if (prefs.role != "child") return
        val o = JSONObject()
            .put("loc", locOk())
            .put("sms", granted(Manifest.permission.SEND_SMS))
            .put("dnd", getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted)
            .put("battery", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            .put("autostart", prefs.autostartDone)
            .put("tracking", prefs.serviceEnabled)
            .put("phone", prefs.parentPhone)
            .put("hasPin", prefs.pin.isNotEmpty())
        emit("perms", o)
    }

    private fun perm(n: String) {
        when (n) {
            "loc" -> askLocation()
            "sms" -> requestPermissions(arrayOf(Manifest.permission.SEND_SMS), 2)
            "dnd" -> startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            "battery" -> try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) { openAppSettings() }
            "autostart" -> { prefs.autostartDone = true; openAutostart(); pushPerms() }
        }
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

    private fun track(a: JSONObject) {
        if (a.optBoolean("on")) {
            if (!locOk()) { toast("Pehle Location: Allow all the time do"); return }
            prefs.serviceEnabled = true
            ChildService.start(this)
            KeepAliveWorker.schedule(this)
        } else {
            if (prefs.pin.isNotEmpty() && a.optString("pin") != prefs.pin) { toast("Galat PIN"); return }
            prefs.serviceEnabled = false
            stopService(Intent(this, ChildService::class.java))
            KeepAliveWorker.cancel(this)
        }
        pushPerms()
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
        pushPerms()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        pushPerms()
        pushState()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        detach()
        web.destroy()
        super.onDestroy()
    }
}

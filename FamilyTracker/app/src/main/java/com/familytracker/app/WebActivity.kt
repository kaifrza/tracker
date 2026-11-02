package com.familytracker.app

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.database.FirebaseDatabase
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
    private var hbGps = true; private var hbLocOk = true; private var stopped = false
    private var srv = true; private var lastErr = ""
    private var infoListener: ValueEventListener? = null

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
        if (prefs.themeDark >= 0) applyTheme(prefs.themeDark == 1)
        setContentView(web)
    }

    private fun applyTheme(dark: Boolean) {
        prefs.themeDark = if (dark) 1 else 0
        val c = if (dark) 0xFF0F1115.toInt() else 0xFFF4F6FA.toInt()
        window.statusBarColor = c
        window.navigationBarColor = c
        web.setBackgroundColor(c)
        val f = window.decorView.systemUiVisibility
        window.decorView.systemUiVisibility =
            if (dark) f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() else f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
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
            "theme" -> applyTheme(a.optBoolean("dark"))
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
            emit("auth", JSONObject().put("ok", false).put("error", friendly(it)))
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        is FirebaseNetworkException -> "No internet connection. Check your network and try again."
        is FirebaseAuthInvalidUserException -> "No account found for this email. Tap Create account first."
        is FirebaseAuthInvalidCredentialsException -> "Wrong email or password."
        is FirebaseAuthUserCollisionException -> "This email already has an account. Tap Sign in instead."
        else -> e.message ?: "Something went wrong. Try again."
    }

    private fun attach() {
        if (prefs.role == "parent") attachParent() else pushPerms()
    }

    private fun detach() {
        listeners.forEach { (p, l) -> root?.child(p)?.removeEventListener(l) }
        listeners.clear()
        infoListener?.let { FirebaseDatabase.getInstance().getReference(".info/connected").removeEventListener(it) }
        infoListener = null
        root = null
    }

    // ---------- Parent ----------
    private fun attachParent() {
        detach()
        root = U.ref() ?: return
        lat = prefs.lastLat; lng = prefs.lastLng; locTs = prefs.lastTs; acc = prefs.lastAcc; locBat = prefs.lastBat
        pushState() // pichli known location turant
        infoListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { srv = (s.value as? Boolean) ?: false; pushState() }
            override fun onCancelled(e: DatabaseError) {}
        }
        FirebaseDatabase.getInstance().getReference(".info/connected").addValueEventListener(infoListener!!)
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
            hbGps = (s.child("gps").value as? Boolean) ?: true
            hbLocOk = (s.child("locOk").value as? Boolean) ?: true
            stopped = (s.child("stopped").value as? Boolean) ?: false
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
            override fun onCancelled(e: DatabaseError) {
                lastErr = if (e.code == DatabaseError.PERMISSION_DENIED)
                    "Permission denied by Firebase rules. Publish the database rules in the Firebase console."
                else "Server error: ${e.message}"
                pushState()
            }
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
            .put("hbGps", hbGps).put("hbLocOk", hbLocOk).put("stopped", stopped)
            .put("net", U.online(this)).put("srv", srv).put("err", lastErr)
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
            .put("gps", gpsOn())
            .put("net", U.online(this))
            .put("lastSent", prefs.lastSentTs)
        emit("perms", o)
    }

    private fun gpsOn(): Boolean = try {
        LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))
    } catch (_: Exception) { true }

    private fun perm(n: String) {
        when (n) {
            "gps" -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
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
                toast("Open Permissions > Location and choose Allow all the time")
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
            if (!locOk()) { toast("Set Location to \"Allow all the time\" first"); return }
            prefs.serviceEnabled = true
            ChildService.start(this)
            KeepAliveWorker.schedule(this)
        } else {
            if (prefs.pin.isNotEmpty() && a.optString("pin") != prefs.pin) { toast("Wrong PIN"); return }
            U.ref()?.child("hb")?.child("stopped")?.setValue(true)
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

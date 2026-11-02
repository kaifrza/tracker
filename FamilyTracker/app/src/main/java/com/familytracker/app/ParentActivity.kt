package com.familytracker.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

class ParentActivity : Activity() {
    private lateinit var map: MapView
    private lateinit var info: TextView
    private var root: DatabaseReference? = null
    private var marker: Marker? = null
    private var line: Polyline? = null
    private val listeners = mutableListOf<Pair<String, ValueEventListener>>()
    private val handler = Handler(Looper.getMainLooper())

    private var lat = 0.0; private var lng = 0.0; private var locTs = 0L
    private var acc = 0.0; private var locBat = -1
    private var hbTs = 0L; private var hbBat = -1; private var hbChg = false; private var hbNet = true
    private var ringOn = false; private var centered = false

    // Map khula hai to B ko "live" rakhte hain (har 30s mein 3 min badhao)
    private val ticker = object : Runnable {
        override fun run() { liveKick(); render(); handler.postDelayed(this, 30_000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        root = U.ref()
        if (root == null) { logout(); return }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info = TextView(this).apply { setPadding(dp(12), dp(10), dp(12), dp(6)); textSize = 14f }
        col.addView(info)

        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(5.0)
            controller.setCenter(GeoPoint(20.59, 78.96))
        }
        col.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))

        val r1 = LinearLayout(this)
        r1.addView(btn("🔔 RING") { cmd("ringOn", true) }, w())
        r1.addView(btn("🔕 STOP") { cmd("ringOn", false) }, w())
        r1.addView(btn("📍 Abhi") { cmd("locateNow", U.now()) }, w())
        col.addView(r1)
        val r2 = LinearLayout(this)
        r2.addView(btn("🛣 24h route") { loadHistory() }, w())
        r2.addView(btn("🎯 Center") { centerNow() }, w())
        r2.addView(btn("Logout") { logout() }, w())
        col.addView(r2)
        setContentView(col)

        listen("loc") { s ->
            lat = n(s, "lat"); lng = n(s, "lng"); locTs = n(s, "ts").toLong()
            acc = n(s, "acc"); locBat = n(s, "bat").toInt(); render()
        }
        listen("hb") { s ->
            hbTs = n(s, "ts").toLong(); hbBat = n(s, "bat").toInt()
            hbChg = (s.child("chg").value as? Boolean) ?: false
            hbNet = (s.child("net").value as? Boolean) ?: true
            render()
        }
        listen("cmd") { s -> ringOn = (s.child("ringOn").value as? Boolean) ?: false; render() }
        cleanOldHistory()
    }

    private fun w() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun n(s: DataSnapshot, k: String) = (s.child(k).value as? Number)?.toDouble() ?: 0.0
    private fun btn(t: String, a: () -> Unit) = Button(this).apply { text = t; isAllCaps = false; setOnClickListener { a() } }

    private fun listen(path: String, f: (DataSnapshot) -> Unit) {
        val l = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { f(s) }
            override fun onCancelled(e: DatabaseError) {}
        }
        root!!.child(path).addValueEventListener(l)
        listeners.add(Pair(path, l))
    }

    private fun cmd(k: String, v: Any) {
        root?.child("cmd")?.child(k)?.setValue(v)
        if (k == "ringOn" && v == true) root?.child("cmd")?.child("locateNow")?.setValue(U.now())
    }

    private fun liveKick() { cmd("liveUntil", U.now() + 3 * 60_000L) }

    private fun render() {
        val p = Prefs(this)
        var la = lat; var ln = lng; var ts = locTs; var src = "Internet"
        if (p.smsTs > ts) { la = p.smsLat; ln = p.smsLng; ts = p.smsTs; src = "SMS" }
        val alive = maxOf(hbTs, locTs)
        val online = alive > 0 && U.now() - alive < 12 * 60_000L
        val sb = StringBuilder()
        sb.append(if (online) "🟢 B Online" else "🔴 B Offline, last seen ${U.ago(alive)}")
        if (online && !hbNet) sb.append(" (net nahi)")
        if (ringOn) sb.append("   🔔 Ring chal rahi hai")
        sb.append("\n")
        if (ts > 0) sb.append("📍 ${U.ago(ts)} via $src" + (if (src == "Internet") ", ±${acc.toInt()}m" else "") + "\n")
        else sb.append("📍 Abhi tak location nahi aayi\n")
        val bat = if (hbTs > 0) hbBat else if (src == "SMS") p.smsBat else locBat
        if (bat >= 0) sb.append("🔋 $bat%" + (if (hbChg) " (charging)" else ""))
        info.text = sb.toString()

        if (ts > 0) {
            val gp = GeoPoint(la, ln)
            if (marker == null) {
                marker = Marker(map).also { it.title = "B"; map.overlays.add(it) }
            }
            marker!!.position = gp
            if (!centered) { map.controller.setZoom(16.0); map.controller.setCenter(gp); centered = true }
            map.invalidate()
        }
    }

    private fun centerNow() {
        marker?.position?.let { map.controller.animateTo(it) }
    }

    private fun loadHistory() {
        val since = (U.now() - 24 * 3600_000L).toDouble()
        root?.child("hist")?.orderByChild("ts")?.startAt(since)
            ?.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    val pts = s.children.map { GeoPoint(n(it, "lat"), n(it, "lng")) }
                    line?.let { map.overlays.remove(it) }
                    if (pts.size < 2) { toast("Route data abhi kam hai"); map.invalidate(); return }
                    line = Polyline().apply { setPoints(pts); outlinePaint.color = Color.BLUE; outlinePaint.strokeWidth = 8f }
                    map.overlays.add(line)
                    map.invalidate()
                    toast("${pts.size} points")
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

    private fun logout() {
        FirebaseAuth.getInstance().signOut()
        Prefs(this).role = ""
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        if (::map.isInitialized) { map.onResume(); handler.removeCallbacks(ticker); handler.post(ticker) }
    }

    override fun onPause() {
        if (::map.isInitialized) { map.onPause(); handler.removeCallbacks(ticker) }
        super.onPause()
    }

    override fun onDestroy() {
        listeners.forEach { (p, l) -> root?.child(p)?.removeEventListener(l) }
        if (::map.isInitialized) map.onDetach()
        super.onDestroy()
    }
}

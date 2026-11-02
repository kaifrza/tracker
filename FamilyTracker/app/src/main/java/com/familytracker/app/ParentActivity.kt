package com.familytracker.app

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay

class ParentActivity : Activity() {
    private lateinit var p: Pal
    private lateinit var prefs: Prefs
    private lateinit var map: MapView
    private lateinit var chip: TextView
    private lateinit var tvBat: TextView
    private lateinit var tvLoc: TextView
    private lateinit var tvMode: TextView
    private lateinit var btnRing: TextView

    private var root: DatabaseReference? = null
    private var marker: Marker? = null
    private var circle: Polygon? = null
    private var line: Polyline? = null
    private var anim: ValueAnimator? = null
    private var routeOn = false
    private var centered = false
    private var shown: GeoPoint? = null
    private val listeners = mutableListOf<Pair<String, ValueEventListener>>()
    private val handler = Handler(Looper.getMainLooper())

    private var lat = 0.0; private var lng = 0.0; private var locTs = 0L
    private var acc = 0.0; private var locBat = -1
    private var hbTs = 0L; private var hbBat = -1; private var hbChg = false; private var hbNet = true
    private var mode = ""; private var ringOn = false

    // Map khula hai to B ko "live" rakhte hain (har 30s mein 3 min badhao)
    private val ticker = object : Runnable {
        override fun run() { liveKick(); render(); handler.postDelayed(this, 30_000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        p = Pal(this)
        prefs = Prefs(this)
        root = U.ref()
        if (root == null) { logout(); return }

        // Pichli known location turant (Firebase ka wait nahi)
        lat = prefs.lastLat; lng = prefs.lastLng; locTs = prefs.lastTs; acc = prefs.lastAcc; locBat = prefs.lastBat

        buildUi()

        listen("loc") { s ->
            lat = n(s, "lat"); lng = n(s, "lng"); locTs = n(s, "ts").toLong()
            acc = n(s, "acc"); locBat = n(s, "bat").toInt()
            if (locTs > 0) {
                prefs.lastLat = lat; prefs.lastLng = lng; prefs.lastTs = locTs; prefs.lastAcc = acc; prefs.lastBat = locBat
            }
            render()
        }
        listen("hb") { s ->
            hbTs = n(s, "ts").toLong(); hbBat = n(s, "bat").toInt()
            hbChg = (s.child("chg").value as? Boolean) ?: false
            hbNet = (s.child("net").value as? Boolean) ?: true
            mode = (s.child("mode").value as? String) ?: ""
            render()
        }
        listen("cmd") { s -> ringOn = (s.child("ringOn").value as? Boolean) ?: false; render() }
        cleanOldHistory()
        render()
    }

    // ---------- UI ----------
    private fun buildUi() {
        val frame = FrameLayout(this)

        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            isHorizontalMapRepetitionEnabled = false
            isVerticalMapRepetitionEnabled = false
            minZoomLevel = 3.0
            maxZoomLevel = 19.0
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(5.0)
            controller.setCenter(GeoPoint(20.59, 78.96))
            if (p.night) overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
        }
        frame.addView(map, FrameLayout.LayoutParams(-1, -1))

        // Upar status chip
        chip = TextView(this).apply {
            textSize = 14f; setTextColor(p.text); typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = rounded(p.card, 22)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            elevation = dp(6).toFloat()
        }
        frame.addView(chip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })

        // Right side round buttons
        val fabs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fabs.addView(fab("🎯", p) { centerNow() })
        fabs.addView(fab("🛣", p) { toggleRoute() })
        val menuBtn = fab("⋮", p) {}
        menuBtn.setOnClickListener { v ->
            PopupMenu(this, v).apply {
                menu.add("Logout")
                setOnMenuItemClickListener { logout(); true }
                show()
            }
        }
        fabs.addView(menuBtn)
        frame.addView(fabs, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(70); rightMargin = dp(12) })

        // Neeche card
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(p.card, 26)
            setPadding(dp(20), dp(18), dp(20), dp(22))
            elevation = dp(14).toFloat()
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("B ka phone", 19f, p.text, true), lpm(0, -2, 0, 1f))
        tvBat = label("", 15f, p.text, true)
        head.addView(tvBat)
        sheet.addView(head)
        tvLoc = label("", 13f, p.sub)
        sheet.addView(tvLoc, lpm(top = 6))
        tvMode = label("", 13f, p.sub)
        sheet.addView(tvMode, lpm(top = 2))

        val btns = LinearLayout(this)
        btnRing = pill("🔔  Ring karo", p.accent, Color.WHITE) { cmd("ringOn", !ringOn) }
        btns.addView(btnRing, lpm(0, -2, 0, 2f))
        val locate = pill("📍 Abhi", p.field, p.text) { cmd("locateNow", U.now()); toast("B se location maangi") }
        btns.addView(locate, lpm(0, -2, 0, 1f).apply { leftMargin = dp(10) })
        sheet.addView(btns, lpm(top = 16))
        frame.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(frame)
    }

    // ---------- Data ----------
    private fun n(s: DataSnapshot, k: String) = (s.child(k).value as? Number)?.toDouble() ?: 0.0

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
        if (!::map.isInitialized) return
        var la = lat; var ln = lng; var ts = locTs; var src = "Internet"
        if (prefs.smsTs > ts) { la = prefs.smsLat; ln = prefs.smsLng; ts = prefs.smsTs; src = "SMS" }
        val alive = maxOf(hbTs, locTs)
        val online = alive > 0 && U.now() - alive < 12 * 60_000L

        chip.text = if (online) "🟢  B Online" else if (alive > 0) "🔴  B Offline · ${U.ago(alive)}" else "⚪  B ka data nahi aaya"
        val bat = if (hbTs > 0) hbBat else if (src == "SMS") prefs.smsBat else locBat
        tvBat.text = if (bat >= 0) (if (hbChg) "⚡ $bat%" else "🔋 $bat%") else ""
        tvBat.setTextColor(if (bat in 0..15 && !hbChg) p.bad else p.text)

        tvLoc.text = if (ts > 0) {
            "📍 Location ${U.ago(ts)} · via $src" + (if (src == "Internet" && acc > 0) " · ±${acc.toInt()} m" else "")
        } else "📍 Abhi tak location nahi aayi. B par START tracking dabao."
        tvMode.text = when {
            !online && alive > 0 -> "📴 Net band ho to SMS se location aayegi"
            mode == "live" -> "⚡ Live mode (har 5 sec)"
            mode == "low" -> "🪫 Battery saver mode"
            online -> "✅ Normal mode"
            else -> ""
        }
        btnRing.text = if (ringOn) "🔕  Ring band karo" else "🔔  Ring karo"
        btnRing.background = rounded(if (ringOn) p.bad else p.accent, 14)

        if (ts > 0) showAt(GeoPoint(la, ln), if (src == "Internet") acc else 0.0)
    }

    // ---------- Map ----------
    private fun dot(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(p.accent)
        setStroke(dp(3), Color.WHITE)
        setSize(dp(24), dp(24))
    }

    private fun showAt(gp: GeoPoint, accuracy: Double) {
        val old = shown
        if (old != null && old.latitude == gp.latitude && old.longitude == gp.longitude) return
        if (marker == null) {
            val c = Polygon(map).apply {
                fillPaint.color = Color.argb(40, 61, 123, 255)
                outlinePaint.color = Color.argb(120, 61, 123, 255)
                outlinePaint.strokeWidth = 3f
            }
            val mk = Marker(map).apply {
                icon = dot()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setInfoWindow(null)
                position = gp
            }
            circle = c
            marker = mk
            map.overlays.add(c)
            map.overlays.add(mk)
        }
        val m = marker!!
        if (accuracy in 5.0..500.0) {
            circle?.setPoints(Polygon.pointsAsCircle(gp, accuracy))
        } else circle?.setPoints(ArrayList<GeoPoint>())

        if (!centered) {
            m.position = gp
            map.controller.setZoom(16.0)
            map.controller.setCenter(gp)
            centered = true
        } else {
            // smooth glide
            val from = m.position ?: gp
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700
                addUpdateListener {
                    val f = it.animatedFraction
                    m.position = GeoPoint(
                        from.latitude + (gp.latitude - from.latitude) * f,
                        from.longitude + (gp.longitude - from.longitude) * f
                    )
                    map.invalidate()
                }
                start()
            }
        }
        shown = gp
        map.invalidate()
    }

    private fun centerNow() {
        val g = shown ?: run { toast("Abhi location nahi hai"); return }
        map.controller.animateTo(g, 17.0, 600L)
    }

    private fun toggleRoute() {
        if (routeOn) {
            line?.let { map.overlays.remove(it) }
            routeOn = false
            map.invalidate()
            return
        }
        val since = (U.now() - 24 * 3600_000L).toDouble()
        root?.child("hist")?.orderByChild("ts")?.startAt(since)
            ?.addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    val pts = s.children.map { GeoPoint(n(it, "lat"), n(it, "lng")) }
                    if (pts.size < 2) { toast("Route data abhi kam hai"); return }
                    line?.let { map.overlays.remove(it) }
                    val pl = Polyline().apply {
                        setPoints(pts)
                        outlinePaint.color = p.accent
                        outlinePaint.strokeWidth = 10f
                    }
                    line = pl
                    // marker ke neeche rakho
                    map.overlays.add(0, pl)
                    routeOn = true
                    map.invalidate()
                    toast("${pts.size} points, pichle 24 ghante")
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
        anim?.cancel()
        listeners.forEach { (path, l) -> root?.child(path)?.removeEventListener(l) }
        if (::map.isInitialized) map.onDetach()
        super.onDestroy()
    }
}

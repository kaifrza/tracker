package com.familytracker.app

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.*
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener

/**
 * Child phone ka dil. Foreground service (notification hamesha dikhta hai: "Location sharing ON").
 * Modes: live (5s, parent map khula ho) / normal (5 min + 30m movement) / low (battery < 15%).
 */
class ChildService : Service() {
    companion object {
        const val ACTION_STOP_RING = "com.familytracker.STOP_RING"
        const val CH_FG = "ft_fg"
        const val CH_RING = "ft_ring"
        fun start(c: Context) {
            ContextCompat.startForegroundService(c, Intent(c, ChildService::class.java))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var fused: FusedLocationProviderClient
    private var root: DatabaseReference? = null
    private var cmdListener: ValueEventListener? = null

    private var liveUntil = 0L
    private var lastLocate = 0L
    private var curMode = ""
    private var lastLoc: Location? = null
    private var lastHist: Location? = null
    private var lastSms = 0L

    private var ringing = false
    private var player: MediaPlayer? = null
    private var oldVol = -1
    private var oldFilter = -1

    private val locCb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { onLoc(it) } }
    }
    private val hbRun = object : Runnable {
        override fun run() { heartbeat(); handler.postDelayed(this, 5 * 60 * 1000L) }
    }
    private val autoStop = Runnable { stopRing(true) }

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForeground(1, fgNotif())
        root = U.ref()
        if (root == null) { stopSelf(); return }
        fused = LocationServices.getFusedLocationProviderClient(this)
        listenCommands()
        applyMode(true)
        handler.post(hbRun)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == ACTION_STOP_RING) stopRing(true)
        return START_STICKY
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // App recents se hataayi to 3 sec baad wapas uthao
        val pi = PendingIntent.getForegroundService(
            this, 7, Intent(this, ChildService::class.java),
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
        getSystemService(AlarmManager::class.java)
            .set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 3000, pi)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { fused.removeLocationUpdates(locCb) } catch (_: Exception) {}
        cmdListener?.let { root?.child("cmd")?.removeEventListener(it) }
        if (ringing) stopRing(false)
        super.onDestroy()
    }

    // ---------- Location ----------
    private fun gpsOn(): Boolean = try {
        LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))
    } catch (_: Exception) { true }

    private fun hasLoc() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun applyMode(force: Boolean = false) {
        val bat = U.battery(this).first
        val mode = when {
            U.now() < liveUntil -> "live"
            bat in 0..14 -> "low"
            else -> "normal"
        }
        if (mode == curMode && !force) return
        curMode = mode
        if (!hasLoc()) return
        val req = when (mode) {
            "live" -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
                .setMinUpdateIntervalMillis(3_000L).build()
            "low" -> LocationRequest.Builder(Priority.PRIORITY_LOW_POWER, 20 * 60_000L)
                .setMinUpdateIntervalMillis(10 * 60_000L).setMinUpdateDistanceMeters(100f).build()
            else -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 5 * 60_000L)
                .setMinUpdateIntervalMillis(60_000L).setMinUpdateDistanceMeters(30f).build()
        }
        try {
            fused.removeLocationUpdates(locCb)
            fused.requestLocationUpdates(req, locCb, Looper.getMainLooper())
        } catch (_: SecurityException) {}
    }

    private fun locateOnce() {
        if (!hasLoc()) return
        try {
            fused.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { it?.let { l -> onLoc(l) } }
        } catch (_: SecurityException) {}
    }

    private fun onLoc(l: Location) {
        lastLoc = l
        if (U.online(this)) Prefs(this).lastSentTs = U.now()
        val (bat, chg) = U.battery(this)
        val ts = if (l.time > 0) l.time else U.now()
        root?.child("loc")?.setValue(
            mapOf<String, Any>(
                "lat" to l.latitude, "lng" to l.longitude, "acc" to l.accuracy.toDouble(),
                "ts" to ts, "bat" to bat, "chg" to chg, "mode" to curMode
            )
        )
        val h = lastHist
        if (h == null || l.distanceTo(h) > 25f || curMode == "live") {
            lastHist = l
            root?.child("hist")?.push()?.setValue(
                mapOf<String, Any>("lat" to l.latitude, "lng" to l.longitude, "ts" to ts)
            )
        }
        if (!U.online(this)) smsFallback()
    }

    // ---------- Heartbeat + SMS fallback ----------
    private fun heartbeat() {
        applyMode()
        if (U.online(this)) Prefs(this).lastSentTs = U.now()
        val (bat, chg) = U.battery(this)
        root?.child("hb")?.setValue(
            mapOf<String, Any>(
                "ts" to U.now(), "bat" to bat, "chg" to chg,
                "net" to U.online(this), "locOk" to hasLoc(), "gps" to gpsOn(), "mode" to curMode
            )
        )
        if (!U.online(this)) smsFallback()
    }

    private fun smsFallback() {
        val phone = Prefs(this).parentPhone
        val l = lastLoc ?: return
        if (phone.isBlank() || U.now() - lastSms < 15 * 60_000L) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val body = "FTLOC ${l.latitude} ${l.longitude} ${if (l.time > 0) l.time else U.now()} ${U.battery(this).first}"
            @Suppress("DEPRECATION")
            SmsManager.getDefault().sendTextMessage(phone, null, body, null, null)
            lastSms = U.now()
        } catch (_: Exception) {}
    }

    // ---------- Commands (parent -> child) ----------
    private fun listenCommands() {
        cmdListener = root!!.child("cmd").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                liveUntil = (s.child("liveUntil").value as? Number)?.toLong() ?: 0L
                val ringOn = (s.child("ringOn").value as? Boolean) ?: false
                val locateTs = (s.child("locateNow").value as? Number)?.toLong() ?: 0L
                applyMode(true)
                val wait = liveUntil - U.now()
                if (wait > 0) handler.postDelayed({ applyMode() }, wait + 1000)
                if (ringOn && !ringing) startRing() else if (!ringOn && ringing) stopRing(false)
                if (locateTs > lastLocate) { lastLocate = locateTs; locateOnce() }
            }
            override fun onCancelled(e: DatabaseError) {}
        })
    }

    // ---------- Ring ----------
    private fun startRing() {
        ringing = true
        try {
            val am = getSystemService(AudioManager::class.java)
            oldVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.isNotificationPolicyAccessGranted) {
                oldFilter = nm.currentInterruptionFilter
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                setDataSource(this@ChildService, uri)
                isLooping = true
                prepare()
                start()
            }
            getSystemService(Vibrator::class.java)
                .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0))
        } catch (_: Exception) {}
        getSystemService(NotificationManager::class.java).notify(2, ringNotif())
        handler.postDelayed(autoStop, 5 * 60_000L)
        locateOnce()
    }

    private fun stopRing(writeDb: Boolean) {
        ringing = false
        handler.removeCallbacks(autoStop)
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null
        try {
            getSystemService(Vibrator::class.java).cancel()
            val am = getSystemService(AudioManager::class.java)
            if (oldVol >= 0) am.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0)
            val nm = getSystemService(NotificationManager::class.java)
            if (oldFilter >= 0 && nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(oldFilter)
            nm.cancel(2)
        } catch (_: Exception) {}
        oldVol = -1; oldFilter = -1
        if (writeDb) root?.child("cmd")?.child("ringOn")?.setValue(false)
    }

    // ---------- Notifications ----------
    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_FG, "Location sharing", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_RING, "Phone ring", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun fgNotif(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, WebActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH_FG)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Location sharing is ON")
            .setContentText("This phone is sharing its location with your family")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun ringNotif(): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ChildService::class.java).setAction(ACTION_STOP_RING), PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        return Notification.Builder(this, CH_RING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("This phone is ringing")
            .setContentText("Tap STOP to silence it")
            .setOngoing(true)
            .addAction(0, "STOP", stop)
            .build()
    }
}

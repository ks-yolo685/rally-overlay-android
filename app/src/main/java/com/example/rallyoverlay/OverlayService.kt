package com.example.rallyoverlay

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.*
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.google.firebase.database.*
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_SET_MARCH = "ACTION_SET_MARCH"
        const val ACTION_TOGGLE_LOCK = "ACTION_TOGGLE_LOCK"
        const val ACTION_UPDATE_SCALE = "ACTION_UPDATE_SCALE"
        const val ACTION_END_PREVIEW = "ACTION_END_PREVIEW"
        const val ACTION_STOP = "ACTION_STOP"
        const val KEY_MARCH_REPLY = "KEY_MARCH_REPLY"
        const val CHANNEL_ID = "ks_rally_overlay_channel"
        const val NOTIF_ID = 1486
        const val DB_URL = "https://kingshot-rally-sync-default-rtdb.firebaseio.com"
    }

    data class WaveData(
        val status: String = "",
        val targetName: String = "",
        val oppName: String = "",
        val rallyPrepSec: Int = 300,
        val targetImpactMs: Long = 0L,
        val pushedAtMs: Long = 0L
    )

    data class BearData(
        val active: Boolean = false,
        val startMs: Long = 0L,
        val durationSec: Int = 1800,
        val intervalSec: Int = 10,
        val cycleSec: Int = 320,
        val cutoffSec: Int = 320,
        val slots: Map<String, Int> = emptyMap(),
        val pushedAtMs: Long = 0L
    )

    private lateinit var windowManager: WindowManager
    private lateinit var overlayLayout: LinearLayout
    private lateinit var topLabel: TextView
    private lateinit var mainLabel: TextView
    private lateinit var layoutParams: WindowManager.LayoutParams
    private lateinit var overlayBg: GradientDrawable
    private lateinit var scaleDetector: ScaleGestureDetector

    private val handler = Handler(Looper.getMainLooper())
    private var toneGen: ToneGenerator? = null

    private var roomCode = ""
    private var ign = ""
    private var leadId = ""
    private var marchSec = 0
    private var active = false
    private var isPreviewMode = false
    private var adjustSec = 0
    private var audioEnabled = false
    private var vibeEnabled = false
    private var isLocked = false
    private var overlayScale = 1.0f

    private var serverOffsetMs = 0L
    private var roomWave: WaveData? = null
    private var counterWave: WaveData? = null
    private var bearData: BearData? = null
    private var lastBeepKey = ""
    private var lastAbortTs = 0L
    private var serviceStartMs = 0L
    private var coordinatorOnline = false

    private var db: FirebaseDatabase? = null
    private var offsetRef: DatabaseReference? = null
    private var waveRef: DatabaseReference? = null
    private var leadRef: DatabaseReference? = null
    private var coordRef: DatabaseReference? = null
    private var bearRef: DatabaseReference? = null
    private var offsetListener: ValueEventListener? = null
    private var waveListener: ValueEventListener? = null
    private var leadListener: ValueEventListener? = null
    private var coordListener: ValueEventListener? = null
    private var bearListener: ValueEventListener? = null
    private var connectedRef: DatabaseReference? = null
    private var connectedListener: ValueEventListener? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateOverlayTick()
            handler.postDelayed(this, 100L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("ks_rally_prefs", Context.MODE_PRIVATE)
        leadId = prefs.getString("leadId", null) ?: ("and_" + UUID.randomUUID().toString().take(8)).also {
            prefs.edit().putString("leadId", it).apply()
        }
        overlayScale = prefs.getFloat("overlayScale", 1.0f).coerceIn(0.7f, 1.8f)
        createNotificationChannel()
        createOverlayView()
        try {
            toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 80)
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_LOCK -> {
                isLocked = !isLocked
                applyLockState()
                updateNotification()
                return START_STICKY
            }
            ACTION_UPDATE_SCALE -> {
                overlayScale = intent.getFloatExtra("scale", overlayScale).coerceIn(0.7f, 1.8f)
                applyOverlayScale()
                if (roomCode.isEmpty()) {
                    isPreviewMode = true
                    renderPill("#CC0B0F17", "#38BDF8", "CASTLE (PREVIEW)", "0:45.3", "#38BDF8")
                }
                return START_STICKY
            }
            ACTION_END_PREVIEW -> {
                if (isPreviewMode && roomCode.isEmpty()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_SET_MARCH -> {
                val input = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_MARCH_REPLY)?.toString()
                if (input != null) {
                    val parsed = parseTimeInput(input)
                    marchSec = parsed
                    active = parsed > 0
                    getSharedPreferences("ks_rally_prefs", Context.MODE_PRIVATE)
                        .edit().putString("marchRaw", input.trim()).apply()
                    leadRef?.updateChildren(
                        mapOf("ign" to ign, "marchSec" to marchSec, "active" to active)
                    )
                    updateNotification()
                }
                return START_STICKY
            }
            else -> {
                roomCode = intent?.getStringExtra("roomCode") ?: roomCode
                isPreviewMode = false
                ign = intent?.getStringExtra("ign") ?: ign
                val marchRaw = intent?.getStringExtra("marchRaw") ?: ""
                marchSec = parseTimeInput(marchRaw)
                active = marchSec > 0
                audioEnabled = intent?.getBooleanExtra("audio", false) ?: false
                vibeEnabled = intent?.getBooleanExtra("vibe", false) ?: false
                overlayScale = intent?.getFloatExtra("scale", overlayScale)?.coerceIn(0.7f, 1.8f) ?: overlayScale
                applyOverlayScale()

                startForeground(NOTIF_ID, buildNotification())
                connectFirebase()
                handler.removeCallbacks(tickRunnable)
                handler.post(tickRunnable)
            }
        }
        return START_STICKY
    }

    private fun applyOverlayScale() {
        topLabel.textSize = 11f * overlayScale
        mainLabel.textSize = 22f * overlayScale
        val padH = (28 * overlayScale).roundToInt()
        val padV = (14 * overlayScale).roundToInt()
        overlayLayout.setPadding(padH, padV, padH, padV)
        overlayBg.cornerRadius = 28f * overlayScale
        try {
            windowManager.updateViewLayout(overlayLayout, layoutParams)
        } catch (_: Exception) {}
    }

    private fun connectFirebase() {
        detachFirebase()
        if (roomCode.isEmpty()) return
        serviceStartMs = System.currentTimeMillis() + serverOffsetMs

        db = FirebaseDatabase.getInstance(DB_URL)
        offsetRef = db!!.getReference(".info/serverTimeOffset")
        offsetListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                serverOffsetMs = snapshot.getValue(Long::class.java) ?: 0L
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        offsetRef!!.addValueEventListener(offsetListener!!)

        leadRef = db!!.getReference("rooms/$roomCode/leads/$leadId")

        connectedRef = db!!.getReference(".info/connected")
        connectedListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.java) == true) {
                    leadRef?.onDisconnect()?.removeValue()
                    leadRef?.updateChildren(
                        mapOf("ign" to ign, "marchSec" to marchSec, "source" to "app", "active" to active)
                    )
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        connectedRef!!.addValueEventListener(connectedListener!!)
        waveRef = db!!.getReference("rooms/$roomCode/wave")
        waveListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                roomWave = parseWave(snapshot)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        waveRef!!.addValueEventListener(waveListener!!)

        leadListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) return
                active = snapshot.child("active").getValue(Boolean::class.java) ?: true
                adjustSec = snapshot.child("adjustSec").getValue(Int::class.java) ?: 0
                val remoteMarch = snapshot.child("marchSec").getValue(Int::class.java)
                if (remoteMarch != null && remoteMarch != marchSec) {
                    marchSec = remoteMarch
                    updateNotification()
                }
                counterWave = parseWave(snapshot.child("counterWave"))
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        leadRef!!.addValueEventListener(leadListener!!)

        coordRef = db!!.getReference("rooms/$roomCode/coordinatorOnline")
        coordListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                coordinatorOnline = snapshot.getValue(Boolean::class.java) ?: false
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        coordRef!!.addValueEventListener(coordListener!!)

        bearRef = db!!.getReference("rooms/$roomCode/bear")
        bearListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                bearData = parseBear(snapshot)
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        bearRef!!.addValueEventListener(bearListener!!)
    }

    private fun parseWave(snap: DataSnapshot): WaveData? {
        if (!snap.exists()) return null
        val status = snap.child("status").getValue(String::class.java) ?: return null
        return WaveData(
            status = status,
            targetName = snap.child("targetName").getValue(String::class.java) ?: "",
            oppName = snap.child("oppName").getValue(String::class.java) ?: "",
            rallyPrepSec = snap.child("rallyPrepSec").getValue(Int::class.java) ?: 300,
            targetImpactMs = snap.child("targetImpactMs").getValue(Long::class.java) ?: 0L,
            pushedAtMs = snap.child("pushedAtMs").getValue(Long::class.java) ?: 0L
        )
    }

    private fun parseBear(snap: DataSnapshot): BearData? {
        if (!snap.exists()) return null
        val isActive = snap.child("active").getValue(Boolean::class.java) ?: false
        val slotsMap = mutableMapOf<String, Int>()
        snap.child("slots").children.forEach { child ->
            val key = child.key
            val slotVal = child.getValue(Int::class.java)
            if (key != null && slotVal != null) slotsMap[key] = slotVal
        }
        return BearData(
            active = isActive,
            startMs = snap.child("startMs").getValue(Long::class.java) ?: 0L,
            durationSec = snap.child("durationSec").getValue(Int::class.java) ?: 1800,
            intervalSec = snap.child("intervalSec").getValue(Int::class.java) ?: 10,
            cycleSec = snap.child("cycleSec").getValue(Int::class.java) ?: 320,
            cutoffSec = snap.child("cutoffSec").getValue(Int::class.java) ?: 320,
            slots = slotsMap,
            pushedAtMs = snap.child("pushedAtMs").getValue(Long::class.java) ?: 0L
        )
    }

    private fun updateOverlayTick() {
        val now = System.currentTimeMillis() + serverOffsetMs

        // Bear Mode (no march time required)
        val bear = bearData
        if (bear != null && bear.active) {
            val mySlot = bear.slots[leadId]
            if (mySlot != null) {
                val bearEndMs = bear.startMs + (bear.durationSec * 1000L)
                val firstOpenMs = bear.startMs + (mySlot * bear.intervalSec * 1000L)
                val cycleMs = bear.cycleSec * 1000L
                val k = if (now > firstOpenMs + 2500L) {
                    ceil((now - 2500L - firstOpenMs).toDouble() / cycleMs.toDouble()).toLong()
                } else {
                    0L
                }
                val openMs = firstOpenMs + (k * cycleMs)
                val remBearSec = ((bearEndMs - openMs) / 1000.0).roundToInt()

                if (remBearSec < bear.cutoffSec) {
                    renderPill("#CC0D131F", "#263248", "BEAR MODE", "NO MORE RALLIES", "#64748B")
                    return
                }

                val topText = "BEAR #${k + 1} • @ ${formatMMSS(remBearSec)}"
                val diffOpenSec = (openMs - now) / 1000.0
                when {
                    diffOpenSec >= 1.0 -> {
                        val wholeSec = floor(diffOpenSec).toInt()
                        val tenths = floor((diffOpenSec - wholeSec) * 10.0).toInt()
                        val timeStr = "${formatMMSS(wholeSec)}.$tenths"
                        var color = "#38BDF8"
                        if (diffOpenSec <= 5.0) {
                            color = "#EF4444"
                            val key = "bear_${bear.pushedAtMs}_${k}_$wholeSec"
                            if (wholeSec in 1..5 && key != lastBeepKey) {
                                lastBeepKey = key
                                triggerStimuli(ToneGenerator.TONE_PROP_BEEP, 100, longArrayOf(0, 100))
                            }
                        } else if (diffOpenSec <= 10.0) {
                            color = "#F59E0B"
                        }
                        renderPill("#CC0B0F17", color, topText, timeStr, color)
                    }
                    else -> {
                        val key = "bear_${bear.pushedAtMs}_${k}_NOW"
                        if (key != lastBeepKey) {
                            lastBeepKey = key
                            triggerStimuli(ToneGenerator.TONE_PROP_ACK, 220, longArrayOf(0, 250))
                        }
                        renderPill("#E6052E16", "#22C55E", topText, "NOW", "#4ADE80")
                    }
                }
                return
            }
        }

        val wave = counterWave ?: if (active) roomWave else null

        if (wave == null || marchSec <= 0) {
            renderIdle()
            return
        }

        if (wave.status == "ABORTED") {
            if (wave.pushedAtMs <= 0L || wave.pushedAtMs < serviceStartMs || (now - wave.pushedAtMs) > 15_000L) {
                renderIdle()
                return
            }
            val flash = ((now / 350L) % 2L) == 0L
            renderPill(
                if (flash) "#E6450A0A" else "#CC1C0A0A",
                "#EF4444",
                wave.targetName.ifEmpty { "WAVE" },
                "ABORT / HOLD",
                "#FCA5A5"
            )
            if (wave.pushedAtMs > 0 && wave.pushedAtMs != lastAbortTs) {
                lastAbortTs = wave.pushedAtMs
                triggerStimuli(ToneGenerator.TONE_SUP_ERROR, 200, longArrayOf(0, 150, 80, 150))
            }
            return
        }

        val label = if (wave.oppName.isNotEmpty()) "VS ${wave.oppName}" else wave.targetName.ifEmpty { "TARGET" }
        val impactMs = wave.targetImpactMs + (adjustSec * 1000L)
        val marchStartMs = impactMs - (marchSec * 1000L)
        val openAtMs = marchStartMs - (wave.rallyPrepSec * 1000L)
        val diffOpenSec = (openAtMs - now) / 1000.0

        when {
            diffOpenSec >= 1.0 -> {
                val wholeSec = floor(diffOpenSec).toInt()
                val tenths = floor((diffOpenSec - wholeSec) * 10.0).toInt()
                val timeStr = "${formatMMSS(wholeSec)}.$tenths"
                var color = "#38BDF8"
                if (diffOpenSec <= 5.0) {
                    color = "#EF4444"
                    val key = "${wave.pushedAtMs}_$wholeSec"
                    if (wholeSec in 1..5 && key != lastBeepKey) {
                        lastBeepKey = key
                        triggerStimuli(ToneGenerator.TONE_PROP_BEEP, 100, longArrayOf(0, 100))
                    }
                } else if (diffOpenSec <= 10.0) {
                    color = "#F59E0B"
                }
                renderPill("#CC0B0F17", color, label, timeStr, color)
            }
            diffOpenSec > -2.5 -> {
                val key = "${wave.pushedAtMs}_NOW"
                if (key != lastBeepKey) {
                    lastBeepKey = key
                    triggerStimuli(ToneGenerator.TONE_PROP_ACK, 220, longArrayOf(0, 250))
                }
                renderPill("#E6052E16", "#22C55E", label, "NOW", "#4ADE80")
            }
            now < marchStartMs -> {
                val left = ceil((marchStartMs - now) / 1000.0).toInt()
                renderPill("#CC0B0F17", "#38BDF8", "$label • RALLY", formatMMSS(left), "#E6EDF7")
            }
            now < impactMs -> {
                val left = ceil((impactMs - now) / 1000.0).toInt()
                renderPill("#CC0B0F17", "#F59E0B", "$label • DEPLOY", formatMMSS(left), "#FBBF24")
            }
            else -> renderIdle()
        }
    }

    private fun renderPill(bgHex: String, borderHex: String, top: String, main: String, mainHex: String) {
        overlayBg.setColor(Color.parseColor(bgHex))
        overlayBg.setStroke(4, Color.parseColor(borderHex))
        if (top.isEmpty()) {
            topLabel.visibility = View.GONE
        } else {
            topLabel.visibility = View.VISIBLE
            topLabel.text = top.uppercase()
        }
        mainLabel.text = main
        mainLabel.setTextColor(Color.parseColor(mainHex))
    }

    private fun renderIdle() {
        if (!coordinatorOnline) {
            renderPill("#CC1C140A", "#92400E", "ROOM $roomCode", "COORD OFFLINE", "#FBBF24")
        } else {
            renderPill("#CC0D131F", "#263248", "", "STANDBY", "#64748B")
        }
    }

    private fun triggerStimuli(toneType: Int, durationMs: Int, pattern: LongArray) {
        if (audioEnabled) {
            try { toneGen?.startTone(toneType, durationMs) } catch (_: Exception) {}
        }
        if (vibeEnabled) {
            try {
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                vib.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } catch (_: Exception) {}
        }
    }

    private fun createOverlayView() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayBg = GradientDrawable().apply {
            setColor(Color.parseColor("#CC0D131F"))
            setStroke(4, Color.parseColor("#263248"))
            cornerRadius = 28f
        }

        overlayLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = overlayBg
            setPadding(28, 14, 28, 14)
        }

        topLabel = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        mainLabel = TextView(this).apply {
            text = "STANDBY"
            textSize = 22f
            setTextColor(Color.parseColor("#64748B"))
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        overlayLayout.addView(topLabel)
        overlayLayout.addView(mainLabel)

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 180
        }

        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                overlayScale = (overlayScale * detector.scaleFactor).coerceIn(0.7f, 1.8f)
                applyOverlayScale()
                getSharedPreferences("ks_rally_prefs", Context.MODE_PRIVATE)
                    .edit().putFloat("overlayScale", overlayScale).apply()
                return true
            }
        })

        var initX = 0; var initY = 0
        var touchX = 0f; var touchY = 0f
        overlayLayout.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            scaleDetector.onTouchEvent(event)
            if (scaleDetector.isInProgress || event.pointerCount > 1) return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = layoutParams.x; initY = layoutParams.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = initX + (event.rawX - touchX).toInt()
                    layoutParams.y = initY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(overlayLayout, layoutParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(overlayLayout, layoutParams)
        applyOverlayScale()
    }

    private fun applyLockState() {
        layoutParams.flags = if (isLocked) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        windowManager.updateViewLayout(overlayLayout, layoutParams)
    }

    private fun buildNotification(): Notification {
        val remoteInput = RemoteInput.Builder(KEY_MARCH_REPLY)
            .setLabel("March (e.g. 45 or 130)")
            .build()

        val marchPending = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayService::class.java).apply { action = ACTION_SET_MARCH },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val marchAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit, "Set March", marchPending
        ).addRemoteInput(remoteInput).build()

        val lockPending = PendingIntent.getService(
            this, 2,
            Intent(this, OverlayService::class.java).apply { action = ACTION_TOGGLE_LOCK },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this, 3,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val marchText = if (marchSec > 0) formatMMSS(marchSec) else "Standby"
        val lockLabel = if (isLocked) "Unlock" else "Lock"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Room $roomCode • $ign")
            .setContentText("March: $marchText | Overlay: ${if (isLocked) "Locked" else "Draggable"}")
            .setOngoing(true)
            .addAction(marchAction)
            .addAction(android.R.drawable.ic_lock_lock, lockLabel, lockPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    private fun updateNotification() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.notify(NOTIF_ID, buildNotification())
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Kingshot Rally Overlay", NotificationManager.IMPORTANCE_LOW)
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        mgr.createNotificationChannel(channel)
    }

    private fun parseTimeInput(raw: String): Int {
        val s = raw.trim()
        if (s.isEmpty()) return 0
        if (s.contains(":")) {
            val p = s.split(":")
            if (p.size == 2) return max(0, (p[0].toIntOrNull() ?: 0) * 60 + (p[1].toIntOrNull() ?: 0))
        }
        val num = s.toIntOrNull() ?: return 0
        if (num < 0) return 0
        return if (s.length <= 2) num else (num / 100) * 60 + (num % 100)
    }

    private fun formatMMSS(totalSec: Int): String {
        val s = max(0, totalSec)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }

    private fun detachFirebase() {
        connectedListener?.let { connectedRef?.removeEventListener(it) }
        offsetListener?.let { offsetRef?.removeEventListener(it) }
        waveListener?.let { waveRef?.removeEventListener(it) }
        leadListener?.let { leadRef?.removeEventListener(it) }
        coordListener?.let { coordRef?.removeEventListener(it) }
        bearListener?.let { bearRef?.removeEventListener(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        detachFirebase()
        leadRef?.removeValue()
        try { windowManager.removeView(overlayLayout) } catch (_: Exception) {}
        try { toneGen?.release() } catch (_: Exception) {}
    }
}

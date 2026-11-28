package com.example.rallyoverlay

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.*
import android.view.*
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlayService : Service() {

    companion object {
        const val EXTRA_IMPACT_MS = "impact_ms"
        const val EXTRA_MARCH_SEC = "march_sec"
        const val EXTRA_ALPHA = "alpha"
        const val EXTRA_BEEP = "beep"
        const val EXTRA_SHAPE = "shape"
        const val SHAPE_SQUARE = "square"
        const val SHAPE_RECT = "rect"
        const val ACTION_TOGGLE_LOCK = "com.example.rallyoverlay.TOGGLE_LOCK"
        const val ACTION_STOP = "com.example.rallyoverlay.STOP"
        private const val CHANNEL_ID = "rally_overlay_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private lateinit var params: WindowManager.LayoutParams

    private var impactTimeMs = System.currentTimeMillis() + 60_000L
    private var marchMs = 25_000L
    private var beepEnabled = true
    private var isLocked = false
    private var currentShape = SHAPE_SQUARE
    private var lastBeepSec: Int? = null

    private var toneGen: ToneGenerator? = null
    private val handler = Handler(Looper.getMainLooper())

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateTimerUI()
            handler.postDelayed(this, 100L)
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        try {
            toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
        } catch (_: Exception) {}
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_LOCK -> {
                setClickThrough(!isLocked)
                return START_STICKY
            }
        }

        intent?.let {
            if (it.hasExtra(EXTRA_IMPACT_MS)) {
                impactTimeMs = it.getLongExtra(EXTRA_IMPACT_MS, impactTimeMs)
                lastBeepSec = null
            }
            marchMs = it.getIntExtra(EXTRA_MARCH_SEC, 25) * 1000L
            beepEnabled = it.getBooleanExtra(EXTRA_BEEP, true)
            val alpha = it.getFloatExtra(EXTRA_ALPHA, 0.65f).coerceIn(0.2f, 0.78f)
            val shape = it.getStringExtra(EXTRA_SHAPE) ?: SHAPE_SQUARE

            if (overlayView == null) {
                currentShape = shape
                showOverlay(alpha)
            } else {
                params.alpha = alpha
                if (shape != currentShape) {
                    currentShape = shape
                    applyDefaultDimensions()
                }
                windowManager.updateViewLayout(overlayView, params)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
        return START_STICKY
    }

    private fun applyDefaultDimensions() {
        if (currentShape == SHAPE_SQUARE) {
            params.width = dpToPx(120)
            params.height = dpToPx(120)
        } else {
            params.width = dpToPx(190)
            params.height = dpToPx(95)
        }
    }

    private fun showOverlay(alpha: Float) {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_hud, null)
        overlayView = view

        val initW = if (currentShape == SHAPE_SQUARE) dpToPx(120) else dpToPx(190)
        val initH = if (currentShape == SHAPE_SQUARE) dpToPx(120) else dpToPx(95)

        params = WindowManager.LayoutParams(
            initW,
            initH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 180
            this.alpha = alpha
        }

        // Drag anywhere on the overlay to reposition while unlocked
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        view.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        // Drag bottom-right corner handle to resize
        val resizeHandle = view.findViewById<View>(R.id.resizeHandle)
        var initialW = initW
        var initialH = initH
        var resizeTouchX = 0f
        var resizeTouchY = 0f

        resizeHandle.setOnTouchListener { _, event ->
            if (isLocked) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialW = params.width
                    initialH = params.height
                    resizeTouchX = event.rawX
                    resizeTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - resizeTouchX).toInt()
                    val dy = (event.rawY - resizeTouchY).toInt()
                    if (currentShape == SHAPE_SQUARE) {
                        val delta = (dx + dy) / 2
                        val newSize = (initialW + delta).coerceIn(dpToPx(80), dpToPx(260))
                        params.width = newSize
                        params.height = newSize
                    } else {
                        params.width = (initialW + dx).coerceIn(dpToPx(120), dpToPx(320))
                        params.height = (initialH + dy).coerceIn(dpToPx(68), dpToPx(180))
                    }
                    windowManager.updateViewLayout(view, params)
                    true
                }
                else -> false
            }
        }

        view.findViewById<TextView>(R.id.btnLock).setOnClickListener {
            setClickThrough(true)
        }

        windowManager.addView(view, params)
    }

    private fun setClickThrough(locked: Boolean) {
        isLocked = locked
        val view = overlayView ?: return
        val lockBtn = view.findViewById<View>(R.id.btnLock)
        val resizeHandle = view.findViewById<View>(R.id.resizeHandle)

        if (locked) {
            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            lockBtn.visibility = View.GONE
            resizeHandle.visibility = View.GONE
        } else {
            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            lockBtn.visibility = View.VISIBLE
            resizeHandle.visibility = View.VISIBLE
        }
        windowManager.updateViewLayout(view, params)

        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun updateTimerUI() {
        val view = overlayView ?: return
        val accentBar = view.findViewById<View>(R.id.accentBar)
        val tvLabel = view.findViewById<TextView>(R.id.tvLabel)
        val tvMain = view.findViewById<TextView>(R.id.tvMainTimer)
        val tvSub = view.findViewById<TextView>(R.id.tvSubTimer)

        val now = System.currentTimeMillis()
        val toLaunch = (impactTimeMs - marchMs) - now
        val toImpact = impactTimeMs - now

        var colorHex = "#38BDF8"
        var label = "LAUNCH IN"
        var mainText = formatTime(toLaunch)
        var subText = "IMP ${formatTime(toImpact)}"

        when {
            toLaunch in 1..10_000 -> {
                colorHex = if (toLaunch <= 5_000) "#EF4444" else "#F59E0B"
                val secLeft = ((toLaunch + 999) / 1000).toInt()
                if (secLeft <= 5 && secLeft != lastBeepSec) {
                    lastBeepSec = secLeft
                    playBeep(ToneGenerator.TONE_PROP_BEEP, 80)
                }
            }
            toLaunch in -3_000..0 -> {
                colorHex = "#22C55E"
                label = "SEND MARCH"
                mainText = "LAUNCH!"
                if (lastBeepSec != 0) {
                    lastBeepSec = 0
                    playBeep(ToneGenerator.TONE_PROP_ACK, 220)
                }
            }
            toImpact > 0 -> {
                colorHex = "#A855F7"
                label = "MARCHING"
                mainText = formatTime(toImpact)
                subText = "MARCH SENT"
            }
            else -> {
                colorHex = "#64748B"
                label = "COMPLETE"
                mainText = "00:00.0"
                subText = "WAITING"
            }
        }

        val color = Color.parseColor(colorHex)
        accentBar.setBackgroundColor(color)
        tvLabel.text = label
        tvMain.text = mainText
        tvMain.setTextColor(color)
        tvSub.text = subText
    }

    private fun playBeep(tone: Int, durationMs: Int) {
        if (!beepEnabled) return
        try {
            toneGen?.startTone(tone, durationMs)
        } catch (_: Exception) {}
    }

    private fun formatTime(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = clamped / 1000
        val mins = totalSec / 60
        val secs = totalSec % 60
        val tenths = (clamped % 1000) / 100
        return String.format("%02d:%02d.%d", mins, secs, tenths)
    }

    private fun buildNotification(): Notification {
        val lockIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_TOGGLE_LOCK }
        val lockPending = PendingIntent.getService(
            this, 1, lockIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, OverlayService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val lockLabel = if (isLocked) "Unlock (Move/Resize)" else "Lock (Click-Through)"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Rally Overlay Active")
            .setContentText(if (isLocked) "Click-through ON — taps pass to game" else "Unlocked — drag corner to resize, then Lock")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .addAction(0, lockLabel, lockPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Rally Overlay", NotificationManager.IMPORTANCE_LOW)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tickRunnable)
        overlayView?.let { windowManager.removeView(it) }
        overlayView = null
        toneGen?.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

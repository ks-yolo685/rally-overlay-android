package com.example.rallyoverlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private var selectedTargetSec = 60

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etMarch = findViewById<EditText>(R.id.etMarchSec)
        val seekOpacity = findViewById<SeekBar>(R.id.seekOpacity)
        val tvOpacityLabel = findViewById<TextView>(R.id.tvOpacityLabel)
        val cbBeep = findViewById<CheckBox>(R.id.cbBeep)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 20 + progress
                tvOpacityLabel.text = "Overlay Opacity: $pct% (Max 78% for click-through)"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        findViewById<Button>(R.id.btn45).setOnClickListener {
            selectedTargetSec = 45
            tvStatus.text = "Target set: +45s from launch."
        }
        findViewById<Button>(R.id.btn90).setOnClickListener {
            selectedTargetSec = 90
            tvStatus.text = "Target set: +1m 30s from launch."
        }
        findViewById<Button>(R.id.btn180).setOnClickListener {
            selectedTargetSec = 180
            tvStatus.text = "Target set: +3m from launch."
        }

        fun launchOverlay(shape: String) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' permission", Toast.LENGTH_LONG).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                return
            }

            val marchSec = etMarch.text.toString().toIntOrNull() ?: 25
            val alpha = (20 + seekOpacity.progress) / 100f
            val impactMs = System.currentTimeMillis() + selectedTargetSec * 1000L

            val svcIntent = Intent(this, OverlayService::class.java).apply {
                putExtra(OverlayService.EXTRA_IMPACT_MS, impactMs)
                putExtra(OverlayService.EXTRA_MARCH_SEC, marchSec)
                putExtra(OverlayService.EXTRA_ALPHA, alpha)
                putExtra(OverlayService.EXTRA_BEEP, cbBeep.isChecked)
                putExtra(OverlayService.EXTRA_SHAPE, shape)
            }
            ContextCompat.startForegroundService(this, svcIntent)
            val label = if (shape == OverlayService.SHAPE_SQUARE) "Square" else "Rectangular"
            tvStatus.text = "$label overlay running! Drag into place, then tap LOCK."
        }

        findViewById<Button>(R.id.btnLaunchSquare).setOnClickListener {
            launchOverlay(OverlayService.SHAPE_SQUARE)
        }

        findViewById<Button>(R.id.btnLaunchRect).setOnClickListener {
            launchOverlay(OverlayService.SHAPE_RECT)
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
            tvStatus.text = "Overlay stopped."
        }
    }
}

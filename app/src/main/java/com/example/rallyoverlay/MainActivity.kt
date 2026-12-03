package com.example.rallyoverlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {
    private var previewShown = false

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("ks_rally_prefs", Context.MODE_PRIVATE)

        // Material 3 Dark Tonal Palette
        val colSurface = Color.parseColor("#0E1117")
        val colSurfaceContainer = Color.parseColor("#171C26")
        val colOutline = Color.parseColor("#2B3445")
        val colPrimary = Color.parseColor("#7DD3FC")
        val colOnPrimary = Color.parseColor("#062033")
        val colErrorContainer = Color.parseColor("#3B181C")
        val colOnErrorContainer = Color.parseColor("#FCA5A5")
        val colText = Color.parseColor("#E6EDF7")
        val colMuted = Color.parseColor("#94A3B8")

        val scroll = ScrollView(this).apply {
            setBackgroundColor(colSurface)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(36), dp(20), dp(28))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        scroll.addView(root)

        // Header
        root.addView(TextView(this).apply {
            text = "Kingshot Rally"
            textSize = 26f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(colText)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Live Sync Overlay"
            textSize = 13f
            setTextColor(colMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(24))
        })

        // Helper for Squircle Material 3 Cards
        fun makeCard(): Pair<MaterialCardView, LinearLayout> {
            val card = MaterialCardView(this).apply {
                radius = dp(24).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(colSurfaceContainer)
                strokeWidth = dp(1)
                strokeColor = colOutline
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(16) }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(18), dp(18), dp(18))
            }
            card.addView(inner)
            return card to inner
        }

        // Helper for Rounded Material 3 Outlined Inputs
        fun makeField(
            label: String,
            saved: String,
            inputType: Int,
            maxLen: Int = 24
        ): Pair<TextInputLayout, TextInputEditText> {
            val r = dp(16).toFloat()
            val til = TextInputLayout(this).apply {
                hint = label
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                setBoxCornerRadii(r, r, r, r)
                boxStrokeColor = colPrimary
                defaultHintTextColor = ColorStateList.valueOf(colMuted)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }
            val et = TextInputEditText(til.context).apply {
                setText(saved)
                setTextColor(colText)
                this.inputType = inputType
                filters = arrayOf(InputFilter.LengthFilter(maxLen))
            }
            til.addView(et)
            return til to et
        }

        // Card 1: Room Connection
        val (connCard, connBody) = makeCard()
        val (codeLayout, codeInput) = makeField(
            "Room Code (4–6 chars)",
            prefs.getString("roomCode", "") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
            6
        )
        val (ignLayout, ignInput) = makeField(
            "In-Game Name (IGN)",
            prefs.getString("ign", "") ?: "",
            InputType.TYPE_CLASS_TEXT,
            24
        )
        val (marchLayout, marchInput) = makeField(
            "March Time (optional: 45 or 130)",
            prefs.getString("marchRaw", "") ?: "",
            InputType.TYPE_CLASS_PHONE,
            8
        )
        marchLayout.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        connBody.addView(codeLayout)
        connBody.addView(ignLayout)
        connBody.addView(marchLayout)
        root.addView(connCard)

        // Card 2: Overlay Size & Alerts
        val (prefCard, prefBody) = makeCard()
        val savedScale = prefs.getFloat("overlayScale", 1.0f).coerceIn(0.7f, 1.6f)

        val sizeLabel = TextView(this).apply {
            text = "Overlay Size: ${(savedScale * 100).roundToInt()}%  (or pinch overlay to resize)"
            textSize = 13f
            setTextColor(colMuted)
        }
        val sizeSlider = Slider(this).apply {
            valueFrom = 0.7f
            valueTo = 1.6f
            stepSize = 0.1f
            value = (savedScale * 10f).roundToInt() / 10f
            thumbTintList = ColorStateList.valueOf(colPrimary)
            trackActiveTintList = ColorStateList.valueOf(colPrimary)
            trackInactiveTintList = ColorStateList.valueOf(colOutline)
            addOnChangeListener { _, v, _ ->
    sizeLabel.text = "Overlay Size: ${(v * 100).roundToInt()}%  (or pinch overlay to resize)"
    prefs.edit().putFloat("overlayScale", v).apply()
    if (Settings.canDrawOverlays(this@MainActivity)) {
        previewShown = true
        startService(Intent(this@MainActivity, OverlayService::class.java).apply {
            action = OverlayService.ACTION_UPDATE_SCALE
            putExtra("scale", v)
        })
    }
}
        }
        prefBody.addView(sizeLabel)
        prefBody.addView(sizeSlider)

        val audioSwitch = MaterialSwitch(this).apply {
            text = "Audio Beep (5s countdown & NOW)"
            setTextColor(colText)
            isChecked = prefs.getBoolean("audio", false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val vibeSwitch = MaterialSwitch(this).apply {
            text = "Vibration Alerts"
            setTextColor(colText)
            isChecked = prefs.getBoolean("vibe", false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        prefBody.addView(audioSwitch)
        prefBody.addView(vibeSwitch)
        root.addView(prefCard)

        // Primary Pill Action Button
        val launchBtn = MaterialButton(this).apply {
            text = "Launch Overlay"
            textSize = 15f
            isAllCaps = false
            cornerRadius = dp(24)
            backgroundTintList = ColorStateList.valueOf(colPrimary)
            setTextColor(colOnPrimary)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(12) }
        }
        root.addView(launchBtn)

        // Tonal Stop Button
        val stopBtn = MaterialButton(this).apply {
            text = "Stop Overlay"
            textSize = 14f
            isAllCaps = false
            cornerRadius = dp(24)
            backgroundTintList = ColorStateList.valueOf(colErrorContainer)
            setTextColor(colOnErrorContainer)
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(stopBtn)

        setContentView(scroll)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }

        launchBtn.setOnClickListener {
            val code = codeInput.text.toString().trim().uppercase()
            val ign = ignInput.text.toString().trim()
            val marchRaw = marchInput.text.toString().trim()

            if (code.length !in 4..6) {
                Toast.makeText(this, "Room Code must be 4–6 characters", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (ign.isEmpty()) {
                Toast.makeText(this, "Enter your IGN", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Enable 'Display over other apps' first", Toast.LENGTH_LONG).show()
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }

            prefs.edit()
                .putString("roomCode", code)
                .putString("ign", ign)
                .putString("marchRaw", marchRaw)
                .putBoolean("audio", audioSwitch.isChecked)
                .putBoolean("vibe", vibeSwitch.isChecked)
                .putFloat("overlayScale", sizeSlider.value)
                .apply()

            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra("roomCode", code)
                putExtra("ign", ign)
                putExtra("marchRaw", marchRaw)
                putExtra("audio", audioSwitch.isChecked)
                putExtra("vibe", vibeSwitch.isChecked)
                putExtra("scale", sizeSlider.value)
            }
            previewShown = false
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Overlay started for $code", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        }

        stopBtn.setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
            Toast.makeText(this, "Overlay stopped", Toast.LENGTH_SHORT).show()
        }
    }
    override fun onStop() {
    super.onStop()
    if (previewShown) {
        previewShown = false
        try {
            startService(Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_END_PREVIEW
            })
        } catch (_: Exception) {}
    }
}
}

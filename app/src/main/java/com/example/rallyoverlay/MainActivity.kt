package com.example.rallyoverlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("ks_rally_prefs", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
            setPadding(48, 80, 48, 48)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(this).apply {
            text = "Kingshot Rally Overlay"
            textSize = 22f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 40)
        }
        root.addView(title)

        fun makeInput(hintText: String, saved: String, inputType: Int, maxLen: Int = 24): EditText {
            return EditText(this).apply {
                hint = hintText
                setText(saved)
                setTextColor(Color.parseColor("#E6EDF7"))
                setHintTextColor(Color.parseColor("#64748B"))
                this.inputType = inputType
                filters = arrayOf(InputFilter.LengthFilter(maxLen))
                setPadding(32, 28, 32, 28)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#131A26"))
                    setStroke(2, Color.parseColor("#263248"))
                    cornerRadius = 16f
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 24 }
            }
        }

        val codeInput = makeInput(
            "Room Code (4–6 chars)",
            prefs.getString("roomCode", "") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
            6
        )
        val ignInput = makeInput(
            "In-Game Name (IGN)",
            prefs.getString("ign", "") ?: "",
            InputType.TYPE_CLASS_TEXT,
            24
        )
        val marchInput = makeInput(
            "March Time (optional: 45 or 130)",
            prefs.getString("marchRaw", "") ?: "",
            InputType.TYPE_CLASS_PHONE,
            8
        )

        root.addView(codeInput)
        root.addView(ignInput)
        root.addView(marchInput)

        val checksRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8; bottomMargin = 32 }
        }

        val audioCheck = CheckBox(this).apply {
            text = "Audio Beep"
            setTextColor(Color.parseColor("#E6EDF7"))
            isChecked = prefs.getBoolean("audio", false)
            setPadding(0, 0, 32, 0)
        }
        val vibeCheck = CheckBox(this).apply {
            text = "Vibration"
            setTextColor(Color.parseColor("#E6EDF7"))
            isChecked = prefs.getBoolean("vibe", false)
        }
        checksRow.addView(audioCheck)
        checksRow.addView(vibeCheck)
        root.addView(checksRow)

        val launchBtn = Button(this).apply {
            text = "LAUNCH OVERLAY"
            setTextColor(Color.parseColor("#06101C"))
            textSize = 15f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#38BDF8"))
                cornerRadius = 16f
            }
            setPadding(24, 28, 24, 28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(launchBtn)

        val stopBtn = Button(this).apply {
            text = "STOP OVERLAY"
            setTextColor(Color.parseColor("#FEE2E2"))
            textSize = 14f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7F1D1D"))
                cornerRadius = 16f
            }
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 18 }
        }
        root.addView(stopBtn)

        setContentView(root)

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
                .putBoolean("audio", audioCheck.isChecked)
                .putBoolean("vibe", vibeCheck.isChecked)
                .apply()

            val intent = Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_START
                putExtra("roomCode", code)
                putExtra("ign", ign)
                putExtra("marchRaw", marchRaw)
                putExtra("audio", audioCheck.isChecked)
                putExtra("vibe", vibeCheck.isChecked)
            }
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Overlay started for $code", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        }

        stopBtn.setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
            Toast.makeText(this, "Overlay stopped", Toast.LENGTH_SHORT).show()
        }
    }
}

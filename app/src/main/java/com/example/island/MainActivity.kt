package com.example.island

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        box.addView(Button(this).apply {
            text = "Turn on Dynamic Island"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        slider(box, "Width", "width", 220, 120)
        slider(box, "Height", "height", 60, 32)
        slider(box, "Up / Down", "y", 80, 6)
        slider(box, "Left / Right", "x", 300, 150)
        setContentView(box)
    }

    private fun slider(box: LinearLayout, name: String, key: String, limit: Int, start: Int) {
        val prefs = getSharedPreferences("island", Context.MODE_PRIVATE)
        box.addView(TextView(this).apply { text = name })
        box.addView(SeekBar(this).apply {
            max = limit
            progress = prefs.getInt(key, start)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    prefs.edit().putInt(key, value).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
    }
}
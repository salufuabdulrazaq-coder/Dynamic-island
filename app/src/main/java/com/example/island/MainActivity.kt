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
        val crash = getSharedPreferences("crash", Context.MODE_PRIVATE)
        crash.getString("log", null)?.let { log ->
            crash.edit().clear().apply()
            setContentView(ScrollView(this).apply {
                addView(TextView(this@MainActivity).apply {
                    text = log
                    setTextIsSelectable(true)
                    setPadding(32, 96, 32, 96)
                })
            })
            return
        }
        val prefs = getSharedPreferences("island", Context.MODE_PRIVATE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 96)
        }
        fun open(name: String, action: String) {
            box.addView(Button(this).apply {
                text = name
                setOnClickListener { startActivity(Intent(action)) }
            })
        }
        open("1. Turn on island", Settings.ACTION_ACCESSIBILITY_SETTINGS)
        open("2. Allow music access", Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        box.addView(Switch(this).apply {
            text = "Teardrop mode"
            isChecked = prefs.getBoolean("drop", false)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("drop", on).apply()
            }
        })
        heading(box, "DYNAMIC ISLAND")
        slider(box, "Width", "width", 220, 120)
        slider(box, "Height", "height", 60, 32)
        slider(box, "Up / Down", "y", 80, 6)
        slider(box, "Left / Right", "x", 300, 150)
        heading(box, "TEARDROP (fine adjustment)")
        slider(box, "Drop width", "dropW", 60, 20)
        slider(box, "Drop depth", "dropH", 60, 20)
        slider(box, "Left / Right", "dropX", 100, 50)
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun heading(box: LinearLayout, name: String) {
        box.addView(TextView(this).apply {
            text = name
            textSize = 18f
            setPadding(0, 48, 0, 16)
        })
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
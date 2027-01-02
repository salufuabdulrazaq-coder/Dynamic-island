package com.example.island

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// A black island panel that can take typing: used for replies and the assistant
class Panel(private val s: IslandService) {

    private val themed = ContextThemeWrapper(s, android.R.style.Theme_DeviceDefault)
    private val windows = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val assistant = Assistant(s)
    private var root: LinearLayout? = null
    private var chat: LinearLayout? = null
    private var chatScroll: ScrollView? = null

    val isOpen get() = root != null

    private fun dp(v: Int) = s.dp(v)

    private fun locked() =
        (s.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun words(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(themed).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun button(name: String, fill: Int, ink: Int, act: () -> Unit) =
        words(name, 14f, ink, true).apply {
            gravity = Gravity.CENTER
            background = shape(fill, 22)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { act() }
        }

    // Makes the window with a title and a close button
    private fun frame(title: String): LinearLayout? {
        close()
        val box = object : LinearLayout(themed) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) close()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        box.orientation = LinearLayout.VERTICAL
        box.background = shape(Color.BLACK, 38)
        box.setPadding(dp(18), dp(14), dp(18), dp(16))
        val top = LinearLayout(themed).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(words(title, 16f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("Close", Color.rgb(44, 44, 46), Color.WHITE) { close() })
        box.addView(top)

        val layout = WindowManager.LayoutParams(
            s.resources.displayMetrics.widthPixels - dp(16), -2,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        layout.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layout.y = dp(8)
        if (runCatching { windows.addView(box, layout) }.isFailure) return null
        root = box
        s.panelChanged()
        return box
    }

    fun close() {
        val box = root ?: return
        root = null
        chat = null
        chatScroll = null
        assistant.forget()
        val keyboard = s.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(box.windowToken, 0)
        runCatching { windows.removeView(box) }
        s.panelChanged()
    }

    private fun field(hint: String, send: (EditText) -> Unit): LinearLayout {
        val row = LinearLayout(themed).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val input = EditText(themed)
        input.hint = hint
        input.setHintTextColor(Color.rgb(142, 142, 147))
        input.setTextColor(Color.WHITE)
        input.textSize = 15f
        input.background = shape(Color.rgb(28, 28, 30), 22)
        input.setPadding(dp(16), dp(10), dp(16), dp(10))
        input.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.maxLines = 4
        input.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("Send", Color.rgb(0, 122, 255), Color.WHITE) { send(input) },
            LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
        input.requestFocus()
        input.postDelayed({
            val keyboard =
                s.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 250)
        return row
    }

    // ---------- Reply ----------

    fun reply(note: Note) {
        if (locked()) return
        val box = frame("Reply to ${note.title}") ?: return
        val message = words(note.text, 14f, Color.rgb(199, 199, 204))
        message.maxLines = 4
        message.setPadding(0, dp(10), 0, 0)
        box.addView(message)
        var input: EditText? = null
        val emojis = LinearLayout(themed).apply { setPadding(0, dp(8), 0, 0) }
        s.emojis().forEach { emoji ->
            val key = words(emoji, 24f, Color.WHITE)
            key.gravity = Gravity.CENTER
            // Adds the emoji to what you are typing
            key.setOnClickListener {
                input?.let { it.text.insert(it.selectionStart.coerceAtLeast(0), emoji) }
            }
            emojis.addView(key, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        box.addView(emojis)
        box.addView(field("Message") { typed ->
            val value = typed.text.toString().trim()
            if (value.isNotEmpty()) {
                val sent = s.reply(note, value)
                Toast.makeText(s, if (sent) "Sent" else "Could not send it",
                    Toast.LENGTH_SHORT).show()
                if (sent) close()
            }
        }.also { input = it.getChildAt(0) as EditText })
    }

    // ---------- Assistant ----------

    private fun line(value: String, mine: Boolean) {
        val list = chat ?: return
        val bubble = words(value, 15f, Color.WHITE)
        bubble.background = shape(
            if (mine) Color.rgb(0, 100, 210) else Color.rgb(36, 36, 40), 20)
        bubble.setPadding(dp(14), dp(9), dp(14), dp(9))
        bubble.setTextIsSelectable(!mine)
        list.addView(bubble, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            setMargins(0, dp(8), 0, 0)
        })
        chatScroll?.let { view -> view.post { view.scrollTo(0, list.height) } }
    }

    private val screen = object : Assistant.Screen {
        override fun reply(words: String, openedSomething: Boolean) {
            if (!isOpen) return
            val waiting = chat?.findViewWithTag<TextView>("wait")
            waiting?.let { chat?.removeView(it) }
            if (openedSomething) {
                // Get out of the way of the app that was just opened
                Toast.makeText(s, words, Toast.LENGTH_LONG).show()
                close()
            } else line(words, false)
        }

        override fun confirm(question: String, button: String, act: () -> String) {
            val list = chat ?: return
            line(question, false)
            val row = LinearLayout(themed).apply { setPadding(0, dp(6), 0, 0) }
            row.addView(button(button, Color.rgb(48, 209, 88), Color.BLACK) {
                list.removeView(row)
                line(act(), false)
            })
            row.addView(button("Cancel", Color.rgb(44, 44, 46), Color.WHITE) {
                list.removeView(row)
                line("Cancelled.", false)
            }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
            list.addView(row)
        }
    }

    private fun send(value: String, input: EditText?) {
        if (value.isBlank()) return
        if (chat?.findViewWithTag<TextView>("wait") != null) return
        line(value, true)
        input?.setText("")
        val waiting = words("Thinking...", 13f, Color.rgb(142, 142, 147))
        waiting.tag = "wait"
        waiting.setPadding(0, dp(8), 0, 0)
        chat?.addView(waiting)
        assistant.ask(value, screen)
    }

    fun assistant() {
        if (locked()) return
        val box = frame("Assistant") ?: return
        val list = LinearLayout(themed).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(themed).apply { addView(list) }
        chat = list
        chatScroll = scroll
        // Keep the conversation short enough to leave room for the keyboard
        box.addView(scroll, LinearLayout.LayoutParams(-1, dp(220)))
        if (s.prefs.getString("aiKey", "").isNullOrBlank()) {
            line("To start, add your free Gemini key in the app.", false)
            box.addView(button("Open the app", Color.rgb(0, 122, 255), Color.WHITE) {
                s.startActivity(Intent(s, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                close()
            })
            return
        }
        line("How can I help?", false)
        var input: EditText? = null
        val ideas = LinearLayout(themed).apply { setPadding(0, dp(8), 0, 0) }
        listOf(
            "Summary" to "Summarise my notifications",
            "Alarm" to "Set an alarm for 6 am tomorrow",
            "Flashlight" to "Turn on the flashlight"
        ).forEach { idea ->
            ideas.addView(button(idea.first, Color.rgb(28, 28, 30), Color.WHITE) {
                send(idea.second, input)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        box.addView(ideas)
        box.addView(field("Ask or tell me to do something") { typed ->
            send(typed.text.toString().trim(), typed)
        }.also { input = it.getChildAt(0) as EditText })
    }
}

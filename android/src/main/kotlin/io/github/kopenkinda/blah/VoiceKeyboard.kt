package io.github.kopenkinda.blah

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * The voice keyboard. Tap the microphone to start and again to finish, or hold it and let go.
 * The words appear underlined in the text field as they are heard, and settle when finished.
 */
class VoiceKeyboard : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var mic: ImageView
    private var listening: Listening? = null
    private var pressedAt = 0L

    /** Whether the press on the microphone started the recording, so letting go may end it. */
    private var pressStarted = false

    override fun onCreate() {
        super.onCreate()
        Native.init(filesDir.path)
    }

    override fun onCreateInputView(): View {
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.status))
            textSize = 14f
        }
        mic = ImageView(this).apply {
            setImageResource(R.drawable.mic)
            imageTintList = ColorStateList.valueOf(getColor(R.color.on_mic))
            background = RippleDrawable(ColorStateList.valueOf(getColor(R.color.on_mic) and 0x33FFFFFF), GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(getColor(R.color.mic))
            }, null)
            scaleType = ImageView.ScaleType.CENTER
            setPadding(26.dp, 26.dp, 26.dp, 26.dp)
            contentDescription = "Dictate"
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.isPressed = true
                        pressMic()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.isPressed = false
                        releaseMic()
                    }
                }
                true
            }
            // Screen readers click instead of touching.
            setOnClickListener {
                pressMic()
                pressStarted = false
            }
        }
        val deleting = object : Runnable {
            override fun run() {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                main.postDelayed(this, 50)
            }
        }
        val keys = LinearLayout(this).apply {
            addView(key(R.drawable.keyboard, "Switch keyboard", 1f).apply {
                setOnClickListener { if (!switchToPreviousInputMethod()) showPicker() }
                setOnLongClickListener { showPicker(); true }
            })
            addView(key(0, "Space", 3f).apply { setOnClickListener { currentInputConnection?.commitText(" ", 1) } })
            addView(key(R.drawable.backspace, "Delete", 1f).apply {
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            view.isPressed = true
                            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                            main.postDelayed(deleting, 400)
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            view.isPressed = false
                            main.removeCallbacks(deleting)
                        }
                    }
                    true
                }
                setOnClickListener { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
            })
            addView(key(R.drawable.enter, "Enter", 1f).apply {
                setOnClickListener { if (!sendDefaultEditorAction(true)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) }
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.keyboard))
            // The keyboard reaches under the navigation bar, where Android draws its own buttons.
            setOnApplyWindowInsetsListener { view, insets ->
                view.setPadding(6.dp, 10.dp, 6.dp, 6.dp + insets.getInsets(WindowInsets.Type.navigationBars()).bottom)
                insets
            }
            addView(status, LinearLayout.LayoutParams(-1, 36.dp))
            addView(FrameLayout(this@VoiceKeyboard).apply {
                addView(mic, FrameLayout.LayoutParams(88.dp, 88.dp, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, 140.dp))
            addView(keys, LinearLayout.LayoutParams(-1, 52.dp))
        }
    }

    private fun key(icon: Int, description: String, weight: Float) = ImageView(this).apply {
        if (icon != 0) setImageResource(icon)
        imageTintList = ColorStateList.valueOf(getColor(R.color.key_text))
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = description
        background = RippleDrawable(ColorStateList.valueOf(getColor(R.color.key_pressed)), GradientDrawable().apply {
            cornerRadius = 10.dp.toFloat()
            setColor(getColor(R.color.key))
        }, null)
        layoutParams = LinearLayout.LayoutParams(0, -1, weight).apply { setMargins(3.dp, 3.dp, 3.dp, 3.dp) }
    }

    private fun showPicker() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

    // Android hides soft keyboards while a hardware one is attached, but speaking still helps then.
    override fun onEvaluateInputViewShown() = true

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        showIdle()
        // Load the pack now, so the first word is not kept waiting.
        Choice(this).pack?.let { thread { Native.load(it) } }
    }

    override fun onFinishInputView(finishing: Boolean) {
        // The words heard so far stay in the field they were spoken into.
        cancel()
        currentInputConnection?.finishComposingText()
    }

    /** What stops the microphone from working, or null when it can. */
    private fun blocker() = when {
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> "Tap to allow the microphone in Blah"
        Choice(this).pack == null -> "Tap to download a model in Blah"
        else -> null
    }

    private fun showIdle(message: String? = null) {
        status.text = blocker() ?: message ?: "Tap or hold to speak"
        mic.setImageResource(R.drawable.mic)
        mic.contentDescription = "Dictate"
        mic.animate().scaleX(1f).scaleY(1f).setDuration(150)
    }

    private fun pressMic() {
        val current = listening
        pressStarted = false
        if (current != null) {
            if (!current.stopping) finish(current)
            return
        }
        if (blocker() != null) {
            startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        mic.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        pressStarted = true
        pressedAt = SystemClock.uptimeMillis()
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)
        listening = Listening(if (before.isNullOrEmpty() || before.last().isWhitespace()) "" else " ").also { it.start() }
        status.text = "Listening"
        mic.setImageResource(R.drawable.stop)
        mic.contentDescription = "Finish"
    }

    private fun releaseMic() {
        val current = listening ?: return
        if (!pressStarted || current.stopping) return
        // A long press was held to talk. A short one was a tap, which keeps listening.
        if (SystemClock.uptimeMillis() - pressedAt > 400) finish(current) else status.text = "Listening. Tap to finish."
        pressStarted = false
    }

    private fun finish(current: Listening) {
        current.stopping = true
        status.text = "Finishing"
        mic.animate().scaleX(1f).scaleY(1f).setDuration(150)
    }

    private fun cancel() {
        listening?.stopping = true
        listening = null
    }

    /** One recording, on its own thread. Its results only count while it is still `listening`. */
    private inner class Listening(private val space: String) : Thread("Blah recording") {
        @Volatile var stopping = false

        override fun run() {
            val pack = Choice(this@VoiceKeyboard).pack ?: return
            val record = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, 16_000 * 4 * 2)
            } catch (error: SecurityException) {
                done(null, "The microphone is not allowed")
                return
            }
            // Recording starts before the pack loads, so the first words are kept in the buffer.
            record.startRecording()
            try {
                Native.load(pack)?.let {
                    done(null, it)
                    return
                }
                val languages = Choice(this@VoiceKeyboard).languages
                val recording = Native.start(languages.toTypedArray())
                val block = FloatArray(1_600)
                while (!stopping) {
                    val count = record.read(block, 0, block.size, AudioRecord.READ_BLOCKING)
                    if (count <= 0) break
                    var power = 0f
                    for (index in 0 until count) power += block[index] * block[index]
                    val scale = 1f + (sqrt(power / count) * 6f).coerceAtMost(0.3f)
                    val words = Native.push(recording, block, count)
                    main.post {
                        if (listening !== this || stopping) return@post
                        mic.animate().scaleX(scale).scaleY(scale).setDuration(100)
                        if (words != null) currentInputConnection?.setComposingText(space + words, 1)
                    }
                }
                done(Native.finish(recording), null)
            } finally {
                record.stop()
                record.release()
            }
        }

        private fun done(text: String?, error: String?) = main.post {
            if (listening !== this) return@post
            listening = null
            currentInputConnection?.commitText(if (text.isNullOrEmpty()) "" else space + text, 1)
            showIdle(error)
        }
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()
}

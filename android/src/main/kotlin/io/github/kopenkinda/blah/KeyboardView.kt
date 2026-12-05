package io.github.kopenkinda.blah

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The keyboard's look in one appearance: a status line, the voice button, and a row of keys.
 * VoiceKeyboard gives it behavior, and Settings shows it as a preview.
 */
class KeyboardView(context: Context, val appearance: Appearance, blurred: Boolean) : LinearLayout(context) {
    val skin = Skin(context, appearance, blurred)
    val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(skin.status)
        textSize = 14f
    }
    val voice = VoiceButton(context, skin)
    val switcher = key(R.drawable.keyboard, "Switch keyboard", 1f, Key.Function)
    val space = key(0, "Space", 3f, Key.Letter)
    val delete = key(R.drawable.backspace, "Delete", 1f, Key.Function)
    val enter = key(R.drawable.enter, "Enter", 1f, Key.Action)

    init {
        orientation = VERTICAL
        background = skin.keyboard()
        setPadding(6.dp, 10.dp, 6.dp, 6.dp)
        // The keyboard reaches under the navigation bar, where Android draws its own buttons. With
        // gesture navigation the bar is only the swipe area, but the hide and switch buttons stand
        // taller, in the tappable area, so the keys clear whichever is higher.
        setOnApplyWindowInsetsListener { view, insets ->
            val bottom = maxOf(insets.getInsets(WindowInsets.Type.navigationBars()).bottom, insets.getInsets(WindowInsets.Type.tappableElement()).bottom)
            view.setPadding(6.dp, 10.dp, 6.dp, 6.dp + bottom)
            insets
        }
        addView(status, LayoutParams(-1, 36.dp))
        addView(voice, LayoutParams(-1, 140.dp))
        addView(LinearLayout(context).apply { listOf(switcher, space, delete, enter).forEach(::addView) }, LayoutParams(-1, 52.dp))
    }

    // Android only sends insets when they change, so a keyboard rebuilt for a new appearance or
    // dark mode would otherwise never hear about the navigation bar and sit under its buttons.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
    }

    private fun key(icon: Int, description: String, weight: Float, kind: Key) = ImageView(context).apply {
        if (icon != 0) setImageResource(icon)
        imageTintList = ColorStateList.valueOf(if (kind == Key.Action) skin.actionIcon else skin.icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = description
        background = skin.key(kind)
        layoutParams = LayoutParams(0, -1, weight).apply { setMargins(3.dp, 3.dp, 3.dp, 3.dp) }
    }
}

/**
 * The microphone. While listening it opens into Blah's pill of bars, like the desktop app's
 * Bars indicator: the voice ripples out from the center bar, and a slow wave runs across the
 * bars while the last words are finished.
 */
class VoiceButton(context: Context, private val skin: Skin) : View(context) {
    var listening = false
        set(value) {
            if (field == value) return
            field = value
            opening?.cancel()
            opening = ValueAnimator.ofFloat(open, if (value) 1f else 0f).apply {
                duration = if (value) 460 else 320
                interpolator = if (value) OvershootInterpolator(1.2f) else DecelerateInterpolator()
                addUpdateListener {
                    open = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            if (!value) working = false
            invalidate()
        }

    /** The recording ended, and the last words are being finished. */
    var working = false

    /** The latest voice level, from 0 to 1. */
    var level = 0f

    /** Settings shows a made-up voice, opening and closing in a loop. */
    var pretend = false
        set(value) {
            field = value
            invalidate()
        }

    private var opening: ValueAnimator? = null

    /** 0 while a round button, 1 while a pill. */
    private var open = 0f
    private var age = 0f
    private var last = 0L
    private var voice = 0f
    private var processing = 0f

    /** Voice energy moving outward, from the center bar (0) to the ends. */
    private val wave = FloatArray(24)
    private val shape = RectF()
    private val glass = if (skin.glass) Glass(skin.dark, Float.MAX_VALUE) else null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = skin.mic }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val barColor = if (skin.glass) (if (skin.dark) 0xFFFFFFFF.toInt() else 0xFF141A26.toInt()) else skin.onMic
    private val icon = context.getDrawable(R.drawable.mic)!!.mutate().apply { setTint(skin.onMic) }
    private val round = 80.dp.toFloat()
    private val pillHeight = 64.dp.toFloat()
    private val pillWidth get() = min(248.dp.toFloat(), width - 24.dp.toFloat())

    init {
        contentDescription = "Dictate"
    }

    /** Whether a touch at x, y lands on the button, with a little room around it. */
    fun hit(x: Float, y: Float): Boolean {
        val room = 8.dp
        return x in shape.left - room..shape.right + room && y in shape.top - room..shape.bottom + room
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        animate().scaleX(if (pressed) 0.95f else 1f).scaleY(if (pressed) 0.95f else 1f).setDuration(120)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        advance(if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(0.1f))
        last = now

        val w = round + (pillWidth - round) * open
        val h = round + (pillHeight - round) * open
        shape.set(width / 2f - w / 2, height / 2f - h / 2, width / 2f + w / 2, height / 2f + h / 2)
        if (glass != null) {
            glass.glow = (voice * 3f + processing * 0.48f).coerceIn(0f, 1f) * open.coerceIn(0f, 1f)
            glass.setBounds(shape.left.roundToInt(), shape.top.roundToInt(), shape.right.roundToInt(), shape.bottom.roundToInt())
            glass.draw(canvas)
        } else {
            canvas.drawRoundRect(shape, h / 2, h / 2, fill)
        }

        val iconShown = (1f - open * 2.5f).coerceIn(0f, 1f)
        if (iconShown > 0f) {
            val half = 15.dp
            val (x, y) = width / 2 to height / 2
            icon.setBounds(x - half, y - half, x + half, y + half)
            icon.alpha = (iconShown * 255).toInt()
            icon.draw(canvas)
        }
        val barsShown = ((open - 0.35f) / 0.65f).coerceIn(0f, 1f)
        if (barsShown > 0f) drawBars(canvas, barsShown)

        if (pretend || listening || open > 0f) postInvalidateOnAnimation() else last = 0L
    }

    private fun advance(step: Float) {
        age += step
        if (pretend) {
            // Six seconds of talking, the finish, and a pause, then again.
            val time = age % 7.5f
            listening = time in 0.8f..6.4f
            working = time in 5.2f..6.4f
            level = (0.5f + 0.5f * sin(age * 11f)) * (0.5f + 0.5f * sin(age * 2.3f)).pow(2)
        }
        voice += (level - voice) * (1f - exp(-step / 0.05f))
        processing += ((if (working) 1f else 0f) - processing).coerceIn(-step / 0.3f, step / 0.3f)
        val energy = if (listening && !working) (voice * 3.8f).coerceIn(0f, 1f).pow(0.62f) else 0f
        wave[0] += (energy - wave[0]) * (1f - exp(-step / 0.025f))
        val follow = 1f - exp(-step / 0.032f)
        for (slot in 1 until wave.size) wave[slot] += (wave[slot - 1] - wave[slot]) * follow
    }

    private fun drawBars(canvas: Canvas, shown: Float) {
        val half = shape.height() / 2
        val width = 3.dp.toFloat()
        val inset = (half * 0.9f).coerceIn(16.dp.toFloat(), 26.dp.toFloat())
        // An odd number of bars, about 7 dp apart, fixed by the pill's full width so it does not
        // change while the pill opens.
        var count = (((pillWidth - 2 * inset - width) / 7.dp).roundToInt() + 1).coerceIn(9, 45)
        if (count % 2 == 0) count += 1
        val pitch = (shape.width() - 2 * inset - width) / (count - 1)
        val tallest = max(half - (half * 0.34f).coerceIn(6.dp.toFloat(), 11.dp.toFloat()), width)
        val center = (count - 1) / 2f
        val reach = min((wave.size - 1) / center, 1.15f)
        bar.strokeWidth = width
        for (index in 0 until count) {
            val i = index.toFloat()
            val across = (i - center) / center
            val bell = 0.24f + 0.76f * exp(-(across / 0.56f).pow(2))
            val trail = wave[min((abs(i - center) * reach).toInt(), wave.size - 1)]
            val harmonic = 0.5f + 0.5f * sin(age * (7.2f + sin(i * 1.63f) * 2.4f) + i * 2.1f) * cos(age * (4.1f + cos(i * 0.91f) * 1.6f) + i * 1.2f)
            val spoken = trail * bell * (0.38f + 0.62f * harmonic) * (1f - processing)
            val glide = processing * 0.42f * bell * (0.5f + 0.5f * sin(age * 4.4f - across * 4.2f)).pow(1.4f)
            val idle = if (listening) 0.045f * bell * (0.5f + 0.5f * sin(age * 2.2f + i * 0.45f)) * (1f - processing) else 0f
            val amp = (spoken + glide + idle).coerceIn(0f, 1f)
            val reachY = (tallest - width / 2) * amp
            val x = shape.left + inset + width / 2 + i * pitch
            bar.color = barColor
            bar.alpha = (shown * (0.48f + 0.48f * amp.pow(0.52f)) * 255).toInt()
            canvas.drawLine(x, shape.centerY() - reachY, x, shape.centerY() + reachY, bar)
        }
    }
}

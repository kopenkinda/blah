package io.github.kopenkinda.blah

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import kotlin.math.min

/** How the keyboard looks. Each is a full set of colors and materials for the same layout. */
enum class Appearance(val title: String, val description: String) {
    Android("Android", "Material You, in your wallpaper's colors"),
    OneUi("One UI", "Flat and rounded, like Samsung's keyboard"),
    Glass("Liquid Glass", "Frosted glass over the app behind it"),
}

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density).toInt()

enum class Key { Letter, Function, Action }

/**
 * The colors and materials of one appearance, in the system's light or dark mode. `blurred`
 * says whether the app behind is frosted, so glass can stay clear; otherwise it is tinted more.
 */
class Skin(private val context: Context, val appearance: Appearance, blurred: Boolean) {
    val dark = context.resources.configuration.isNightModeActive
    val glass = appearance == Appearance.Glass

    private fun pick(light: Int, dark: Int) = if (this.dark) dark else light
    private fun system(light: Int, dark: Int) = context.getColor(pick(light, dark))

    private val keyColor: Int
    private val functionColor: Int
    private val actionColor: Int
    val background: Int
    val icon: Int
    val actionIcon: Int
    val status: Int

    /** The voice button's fill, and the microphone and bars drawn on it. */
    val mic: Int
    val onMic: Int
    val radius = 14.dp.toFloat()

    init {
        when (appearance) {
            Appearance.Android -> {
                background = system(android.R.color.system_neutral1_100, android.R.color.system_neutral1_900)
                keyColor = system(android.R.color.system_neutral1_10, android.R.color.system_neutral1_800)
                functionColor = system(android.R.color.system_accent2_100, android.R.color.system_accent2_700)
                actionColor = system(android.R.color.system_accent1_100, android.R.color.system_accent1_700)
                icon = system(android.R.color.system_neutral1_900, android.R.color.system_neutral1_50)
                actionIcon = system(android.R.color.system_accent1_900, android.R.color.system_accent1_100)
                status = system(android.R.color.system_neutral2_700, android.R.color.system_neutral2_200)
                mic = system(android.R.color.system_accent1_600, android.R.color.system_accent1_200)
                onMic = system(android.R.color.system_accent1_0, android.R.color.system_accent1_800)
            }
            Appearance.OneUi -> {
                background = pick(0xFFF0F1F4.toInt(), 0xFF161618.toInt())
                keyColor = pick(0xFFFFFFFF.toInt(), 0xFF2C2C30.toInt())
                functionColor = pick(0xFFDCDEE3.toInt(), 0xFF3C3D42.toInt())
                actionColor = functionColor
                icon = pick(0xFF1B1C1F.toInt(), 0xFFF2F2F4.toInt())
                actionIcon = icon
                status = pick(0xFF73767E.toInt(), 0xFF9B9EA6.toInt())
                mic = pick(0xFF0A7CFF.toInt(), 0xFF3E91FF.toInt())
                onMic = 0xFFFFFFFF.toInt()
            }
            Appearance.Glass -> {
                background = if (blurred) pick(0x66F6F8FC, 0x660C0E13) else pick(0xE6F2F4F8.toInt(), 0xE6101217.toInt())
                keyColor = 0
                functionColor = 0
                actionColor = 0
                icon = pick(0xFF151922.toInt(), 0xFFFFFFFF.toInt())
                actionIcon = icon
                status = pick(0xFF4A505C.toInt(), 0xB3FFFFFF.toInt())
                mic = 0
                onMic = icon
            }
        }
    }

    fun keyboard(): Drawable {
        if (!glass) return ColorDrawable(background)
        // A bright hairline along the top edge, where the glass meets the app.
        return LayerDrawable(arrayOf(ColorDrawable(background), ColorDrawable(pick(0x99FFFFFF.toInt(), 0x33FFFFFF)))).apply {
            setLayerHeight(1, 1.dp.coerceAtLeast(1))
            setLayerGravity(1, Gravity.TOP)
        }
    }

    fun key(kind: Key): Drawable {
        val body = if (glass) {
            Glass(dark, radius)
        } else {
            GradientDrawable().apply {
                cornerRadius = radius
                setColor(
                    when (kind) {
                        Key.Letter -> keyColor
                        Key.Function -> functionColor
                        Key.Action -> actionColor
                    },
                )
            }
        }
        return RippleDrawable(ColorStateList.valueOf(icon and 0x00FFFFFF or 0x29000000), body, null)
    }
}

/**
 * A pane of glass, after the desktop pill's shader: a clear body that is a little thicker at the
 * edge, a soft sheen across the top, a bright rim catching light on the upper left, and a cool
 * glow along the bottom lip that rises with `glow`, the voice.
 */
class Glass(private val dark: Boolean, private val radius: Float) : Drawable() {
    var glow = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val stretch = Matrix()
    private val rim = 1.dp.toFloat().coerceAtLeast(1f)

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        if (rect.isEmpty) return
        val r = min(radius, rect.height() / 2)
        val (edge, middle) = if (dark) 0x24FFFFFF to 0x12FFFFFF else 0x8CFFFFFF.toInt() to 0x59FFFFFF
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(edge, middle, edge), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, r, r, paint)

        canvas.save()
        path.reset()
        path.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.clipPath(path)
        val sheen = if (dark) 0x1FFFFFFF else 0x59FFFFFF
        paint.shader = LinearGradient(0f, rect.top, 0f, rect.top + rect.height() * 0.5f, sheen, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(rect, paint)
        if (glow > 0.01f) {
            // An ellipse of cool light pooled at the bottom, widening as the voice gets louder.
            val strength = (if (dark) 0.44f else 0.30f) * (0.10f + 0.90f * glow)
            val cool = (((strength * 255).toInt().coerceIn(0, 255)) shl 24) or 0x70C2FF
            val wide = rect.width() * (0.30f + 0.22f * glow)
            val tall = rect.height() * 0.55f
            paint.shader = RadialGradient(rect.centerX(), rect.bottom, wide, cool, 0, Shader.TileMode.CLAMP).apply {
                stretch.setScale(1f, tall / wide, rect.centerX(), rect.bottom)
                setLocalMatrix(stretch)
            }
            canvas.drawRect(rect, paint)
        }
        canvas.restore()

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = rim
        // Over light pages, the dimmer middle of the rim is a cool gray, so clear glass stays outlined.
        val rimColors = if (dark) intArrayOf(0x8CFFFFFF.toInt(), 0x14FFFFFF, 0x4DFFFFFF) else intArrayOf(0xF2FFFFFF.toInt(), 0x598594AD, 0x99FFFFFF.toInt())
        paint.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, rimColors, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        rect.inset(rim / 2, rim / 2)
        canvas.drawRoundRect(rect, r - rim / 2, r - rim / 2, paint)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(filter: ColorFilter?) {}

    @Deprecated("Unused by the framework since API 29")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

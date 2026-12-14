package io.github.willzy12h.nocturne.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.annotation.StringRes
import androidx.core.graphics.withSave
import io.github.willzy12h.nocturne.R
import kotlin.math.*

internal enum class LakeScene(
    @StringRes val title: Int, @StringRes val description: Int,
    val still: Float, val duration: Float = 7f,
) {
    MOON(R.string.lake_name, R.string.lake_moon, 5.25f),
    LANTERNS(R.string.lake_lanterns, R.string.lake_lights, 5.05f),
    WHALE(R.string.lake_swimmer, R.string.lake_whale, 5.7f),
    PHOENIX(R.string.lake_gold, R.string.lake_eclipse, 6.2f, 9f);

    companion object {
        // One draw per unlock. Replay, rotation and resuming the app keep the result.
        fun draw(ticket: Int): LakeScene = when (ticket) {
            in 0..2 -> MOON
            in 3..5 -> LANTERNS
            in 6..8 -> WHALE
            9 -> PHOENIX
            else -> error("Invalid scene ticket")
        }
    }
}

/** A local, finite illustration. The scene has its own 390 × 490 drawing space.
 * Cache the paths and shaders shared by all frames. No timers outside the open dialog. */
internal class LakeIllustration(private val scene: LakeScene) {
    private val colours = when (scene) {
        LakeScene.MOON -> intArrayOf(0x080e27, 0x363e7a, 0xef9fa4, 0x6e6593, 0x222c57, 0x101933, 0x080e22, 0xffdfb4)
        LakeScene.LANTERNS -> intArrayOf(0x151034, 0x643a64, 0xffb174, 0xa75a6c, 0x542e56, 0x2c1d3b, 0x100e20, 0xffaf65)
        LakeScene.WHALE -> intArrayOf(0x061329, 0x184d6a, 0xa7e6de, 0x477d91, 0x1b435e, 0x12263e, 0x060e25, 0xbffffa)
        LakeScene.PHOENIX -> intArrayOf(0x09091e, 0x472442, 0xffa349, 0x9e5052, 0x593044, 0x2b1c36, 0x0c0c21, 0xffd179)
    }
    private val glow = colours[7]
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val noise = FloatArray(1200) {
        val r = sin(it * 16.873 + 31.12) * 18457.19
        (r - floor(r)).toFloat()
    }
    private fun ease(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    private fun gradient(y: Float, end: Float, vararg colours: Int) = LinearGradient(
        0f, y, 0f, end, IntArray(colours.size) { colours[it] or Color.BLACK }, null, Shader.TileMode.CLAMP)
    private val sky = gradient(0f, 310f, colours[0], colours[1], colours[2])
    private val water = gradient(310f, 490f, colours[3], colours[4], colours[5], colours[6])
    private val shadows = LinearGradient(0f, 385f, 0f, 490f, 0x00070c18, 0xff070b19.toInt(), Shader.TileMode.CLAMP)
    private val ridges = Array(4) { layer ->
        Path().apply {
            moveTo(0f, 312f)
            for (i in 0..151) {
                val u = i / 150f
                val d = abs(u - .51f)
                val x = u * 390f
                val y = min(311f, 310f * (1f - (.16f - .048f * layer + d * (.31f - .025f * layer)
                    + .05f * sin(layer * 4f + u * 12f) + .036f * cos(i * .14f + 1.6f * layer)
                    + .015f * sin(i * .47f) + noise[i + layer] * .012f)) +
                    if (layer > 1) 24.8f * (1f - d * 2f) else 0f)
                if (layer > 1) {
                    val h = (4f + noise[i + 45] * 25f) * max(0f, d - .08f) * if (layer == 3) 1.9f else 1f
                    lineTo(x - 1.25f, y + 2f)
                    lineTo(x, y - h)
                }
                lineTo(x + 1.25f, y)
            }
            lineTo(390f, 312f)
            close()
        }
    }
    private val shores = Array(2) { side ->
        Path().apply {
            moveTo(0f, 357f); lineTo(47f, 387f); lineTo(121f, 434f)
            lineTo(137f, 490f); lineTo(0f, 490f); close()
            repeat(25) { i ->
                val u = i / 25f
                val x = u * 133f
                val y = 377f + 78f * u
                val h = (1 - u) * 490f * (.08f + noise[i + side * 53] * .38f)
                addRect(x - .9f, y - h, x + .9f, y, Path.Direction.CW)
                repeat(22) { j ->
                    val v = j / 22f
                    val w = (.08f + v) * h * .18f * (.6f + noise[i * 22 + j] * .5f)
                    val top = y - h * (1f - v)
                    moveTo(x, top - h * .08f)
                    lineTo(x + w, top + w * .6f); lineTo(x, top + w * .25f)
                    lineTo(x - w, top + w * .68f); close()
                }
            }
        }
    }
    private val star = Path().apply {
        moveTo(0f, -1.4f); lineTo(.18f, -.22f); lineTo(1f, 0f); lineTo(.18f, .2f)
        lineTo(0f, 1.4f); lineTo(-.18f, .2f); lineTo(-1f, 0f); lineTo(-.18f, -.22f); close()
    }
    private val crescent = Path().apply {
        arcTo(-1f, -1f, 1f, 1f, 10f, 255f, true)
        cubicTo(-.51f, -.02f, .33f, .57f, .984f, .179f)
        close()
    }
    private fun ink(rgb: Int = 0xffffff, opacity: Float = 1f, stroke: Float = 0f, gradient: Shader? = null): Paint {
        paint.color = Color.BLACK or rgb
        paint.alpha = (opacity.coerceIn(0f, 1f) * 255).roundToInt()
        paint.style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
        paint.strokeWidth = stroke
        paint.shader = gradient
        return paint
    }

    private inline fun Canvas.group(x: Float, y: Float, sx: Float = 1f, sy: Float = sx, block: Canvas.() -> Unit) {
        withSave {
            translate(x, y)
            scale(sx, sy)
            block()
        }
    }

    private val lights = mutableMapOf<Int, Shader>()
    private fun Canvas.halo(x: Float, y: Float, r: Float, colour: Int, opacity: Float) {
        if (opacity <= 0f || r <= 0f) return
        val shader = lights.getOrPut(colour) {
            RadialGradient(0f, 0f, 1f, colour or Color.BLACK, colour, Shader.TileMode.CLAMP)
        }
        group(x, y, r) { drawCircle(0f, 0f, 1f, ink(opacity = opacity, gradient = shader)) }
    }

    private fun Canvas.spark(x: Float, y: Float, r: Float, colour: Int, opacity: Float = 1f) {
        if (opacity <= 0f || r <= 0f) return
        halo(x, y, r * 3, colour, .27f * opacity)
        group(x, y, r) { drawPath(star, ink(colour, opacity)) }
    }

    fun paintFrame(canvas: Canvas, width: Float, height: Float, time: Float) {
        canvas.group(0f, 0f, width / 390f, height / 490f) {
            drawRect(0f, 0f, 390f, 490f, ink(gradient = sky))
            halo(199f, 239f, 179f, glow, .24f)
            repeat(186) { i ->
                val x = 390f * noise[i]
                val y = 251f * noise[i + 1001]
                val a = (.6f + .31f * sin(time * 1.4f + i)) * (1f - y / 310f)
                if (i % 19 == 0) spark(x, y, 2.5f + noise[i] * 2f, 0xfff6e6, a)
                else drawCircle(x, y, .25f + noise[i + 2] * .85f, ink(opacity = a))
            }
            val rising = scene == LakeScene.MOON
            val m = if (rising) ease((time - 1.6f) / 3.4f) else 1f
            val cx = if (rising) 199f else 304f
            if (scene == LakeScene.PHOENIX) eclipse(time) else {
                val cy = if (rising) 322f - 195f * m else 74f
                val r = if (rising) 37f else 16f
                halo(cx, cy, r * 3.5f, glow, .4f * m)
                group(cx, cy, r) { rotate(-19f); drawPath(crescent, ink(0xfff0ce, m)) }
            }
            ridges.forEachIndexed { i, ridge -> drawPath(ridge, ink(colours[3 + i])) }
            drawRect(0f, 310f, 390f, 490f, ink(gradient = water))
            repeat(300) { i ->
                val x = noise[i] * 390f + sin(i + time) * 3f
                val y = 310f + noise[i + 14] * 180f
                val w = 1f + noise[i + 100] * 15f
                drawOval(x - w, y, x + w, y + 1f, ink(if (i % 2 == 0) 0xfff4fa else 0x070e24, .09f))
            }
            if (scene != LakeScene.PHOENIX) reflection(cx, 78f, glow, time, m * .94f)
            when (scene) {
                LakeScene.MOON -> wish(time)
                LakeScene.LANTERNS -> fleet(time)
                LakeScene.WHALE -> swimmer(time)
                LakeScene.PHOENIX -> phoenix(time)
            }
            drawPath(shores[0], ink(0x070b19))
            group(390f, 0f, -1f, 1f) { drawPath(shores[1], ink(0x070b19)) }
            drawRect(0f, 385f, 390f, 490f, ink(gradient = shadows))
            repeat(19) { i ->
                halo(noise[i + 18] * 390f + 7f * sin(i + time), 372f + 64f * noise[i + 4] + 5f * sin(i + time),
                    3f, glow, .4f + .3f * sin(time + i))
            }
        }
    }

    private fun Canvas.reflection(x: Float, width: Float, colour: Int, t: Float, intensity: Float) {
        repeat(if (width < 30f) 22 else 85) { i ->
            val f = noise[i + 78]
            val y = 310f + 180f * f
            val cx = x + (noise[i] - .5f) * width * (.2f + f) + 4f * sin(i + t * 2f)
            val d = 1f + width * (.06f + .16f * noise[i + 1])
            drawOval(cx - d, y - .5f, cx + d, y + .5f, ink(colour, (.14f + .48f * noise[i + 123]) * (1f - f) * intensity))
        }
    }

    private fun Canvas.wish(t: Float) {
        val u = ease(t / 1.8f)
        val a = 1f - ease((t - 1.7f) / .4f)
        if (a > 0) {
            repeat(45) { i ->
                val p = max(0f, u - i * .006f)
                drawCircle(31f + 168f * p, 40f + 276f * p * p, 1.6f - i * .029f,
                    ink(0xffecc2, a * (.7f - i * .015f)))
            }
            spark(31f + 168f * u, 40f + 276f * u * u, 5f, 0xfff1c8, a)
        }
        halo(199f, 310f, 90f, glow, .5f * exp(-abs(t - 1.8f) * 4f))
        repeat(4) { i ->
            val p = ((t - 1.6f - i * .45f) / 4.2f).coerceIn(0f, 1f)
            val y = 328f + p * 78f
            val r = 218f * p
            drawOval(199f - r, y - 48f * p, 199f + r, y + 48f * p, ink(glow, (1f - p) * .85f, 1.5f - p))
        }
    }

    private val lantern = Path().apply {
        moveTo(-.55f, .74f); cubicTo(-.87f, -.29f, -.95f, -.7f, -.74f, -1f)
        quadTo(0f, -1.33f, .74f, -1f); cubicTo(.95f, -.7f, .87f, -.29f, .55f, .74f)
        close()
    }
    private val paper = gradient(-1f, .8f, 0xff924f, 0xffd689, 0xffffca)

    private fun Canvas.lantern(x: Float, y: Float, r: Float, t: Float, a: Float) {
        halo(x, y, r * 4f, 0xff914a, .34f * a)
        halo(x, y, r * 2f, 0xffb653, .53f * a)
        group(x, y, r) {
            rotate(5.73f * sin(t + x))
            drawPath(lantern, ink(opacity = a, gradient = paper))
            drawRect(-.32f, -1.1f, .32f, .72f, ink(0xfffbb6, .36f * a))
            drawOval(-.57f, .61f, .57f, .89f, ink(0xed7b36, a))
            drawOval(-.4f, .64f, .4f, .8f, ink(0xfff8c4, a))
            drawLine(0f, .9f, 0f, 1.25f, ink(0xffcb82, a, .04f))
        }
    }

    private fun Canvas.fleet(t: Float) {
        repeat(15) { i ->
            val u = (t - 2.5f * noise[i + 9]) / 8f
            if (u >= 0f) {
                val x = 31f + 328f * noise[i + 6] + 10f * sin(4f * u + i)
                val y = 310f * (1.1f - u * (.56f + noise[i] * .78f))
                val r = 3f + 9f * (i / 15f).pow(3)
                lantern(x, y, r, t, ease(u * 6f))
                reflection(x, r * 2, 0xffad58, t, .44f * ease(u * 6f))
            }
        }
        val x = 191f + 13f * sin(t * .87f)
        val y = 322f - 183f * ease(t / 6f) + sin(t * 2f) * 3f
        lantern(x, y, 19f, t, 1f)
        reflection(x, 55f, 0xffc16c, t, .86f)
        repeat(60) { i ->
            val f = (noise[i] + t * .18f) % 1f
            drawCircle(x + sin(i + f * 2f) * f * 52f, y + 24f + f * 90f, 1f, ink(0xffc57f, .9f - f * .9f))
        }
    }

    private val points = intArrayOf(0,42, 10,26, 29,18, 55,16, 83,20, 108,30, 130,31, 141,23, 145,11,
        162,6, 178,10, 167,22, 151,26, 161,41, 163,54, 150,48, 141,36, 128,42, 104,51, 78,59,
        97,73, 80,72, 62,61, 42,63, 17,57, 0,42, 24,48, 48,45, 62,61, 78,59, 83,20, 48,45, 29,18, 24,48)

    private fun Canvas.swimmer(t: Float) {
        group(222f - 62f * ease(t / 7f), 133f + 6f * sin(t * 1.4f), 1.48f) {
            rotate(-2.86f + 4f * sin(t * .9f)); translate(-90f, -39f)
            val n = (t / 4.8f).coerceAtMost(1f) * points.size / 2
            var px = 0f
            var py = 0f
            repeat(points.size / 2) { i ->
                val x = points[i * 2].toFloat()
                val y = points[i * 2 + 1] + if (x > 118f) sin(t * 1.6f + x / 40f) * 7f else 0f
                if (i > 0 && n > i - 1) {
                    val u = min(1f, n - i + 1)
                    drawLine(px, py, px + u * (x - px), py + u * (y - py), ink(0xaffbff, .83f, .82f))
                }
                if (n >= i) {
                    if (i % 4 == 0) spark(x, y, 2.85f, 0xecffff)
                    else drawCircle(x, y, 1.24f, ink(0xe2ffff))
                }
                px = x; py = y
            }
            if (t > 2.5f) spark(21f, 36f, 3.2f, 0xffdc9f)
        }
        repeat(12) { i ->
            val f = (noise[i] + t * .21f) % 1f
            drawCircle(105f + sin(i.toFloat()) * f * 26f, 99f - 68f * f, 1.3f,
                ink(0xbcfbff, sin(f * PI.toFloat()) * ease(t / 3f)))
        }
    }

    private val disc = gradient(-1f, 1f, 0x1e102a, 0x4e1b34, 0xcc502c)
    private fun Canvas.eclipse(t: Float) {
        val v = ease((t - .65f) / 3.5f)
        if (v == 0f) return
        val y = 273f - 146f * v
        val r = 76f * (.75f + v * .25f)
        group(195f, y) {
            halo(0f, 0f, r * 2.65f, 0xffa82f, .95f * v)
            halo(0f, 0f, r * 1.45f, 0xffeb86, .92f * v)
            repeat(124) { i ->
                val angle = 2f * PI.toFloat() * i / 124 + t * .032f
                val d = r * (1.08f + noise[i] * .49f)
                val x1 = cos(angle)
                val y1 = sin(angle)
                drawLine(r * x1, r * y1, x1 * d, y1 * d,
                    if (i % 4 == 0) ink(0xffe5ae, .6f * v, .85f) else ink(0xffe9af, .27f * v, .44f))
            }
            drawCircle(0f, 0f, r, ink(0xffe990, v))
            group(0f, 0f, r * .967f) { drawCircle(0f, 0f, 1f, ink(opacity = v, gradient = disc)) }
            drawCircle(0f, 0f, r, ink(0xffecb2, v, 1.8f))
            drawCircle(0f, 0f, r * 1.14f, ink(0xffdc8f, .57f * v, .75f))
            val b = 1.24f * r
            drawArc(-b, -b, b, b, -158f, 137f, false, ink(0xffdf89, .4f * v, .6f))
            repeat(7) { i ->
                val a = PI.toFloat() * (1.1f + i * .13f)
                drawCircle(cos(a) * r * 1.14f, sin(a) * r * 1.14f, if (i == 3) 2.2f else 1.2f, ink(0xffeab3, v))
            }
            val a = PI.toFloat() * .95f * (ease((t - 1.8f) / 6f) - 1f)
            spark(cos(a) * r, sin(a) * r, 6f + 3f * sin(2f * t), 0xfff8cf, v)
        }
    }

    private val hot = gradient(-100f, 65f, 0xfff6c5, 0xffc54d, 0xf66520, 0x822333)
    private val jewel = gradient(-60f, 54f, 0xffd873, 0xe96d24, 0x8b2032, 0x380f2b)
    private val sun = gradient(-47f, 36f, 0xfffce1, 0xfff495, 0xffba31, 0xef5e1c)
    private val plume = gradient(0f, 155f, 0xffef9a, 0xf99527, 0xffb546, 0xffd675)

    private fun Canvas.wing(t: Float, side: Float, spread: Float, a: Float) {
        group(0f, 0f, side * (.09f + .91f * spread), .42f + .58f * spread) {
            rotate((1f - spread) * 42f + sin(t * 2.03f) * (8.6f - 6.88f * spread))
            repeat(13) { j ->
                val c = j / 12f
                val x = 181f - 105f * c * c - 23f * c
                val y = -98f + 153f * c + sin(t * 2.3f + j * .37f) * 3f
                val ax = 8f + 62f * (1f - c)
                val ay = -3f - 40f * (1f - c)
                path.rewind()
                path.moveTo(3f, 3f)
                path.cubicTo(ax, ay - 5f, x - 38f, y + 39f - 27f * c, x, y)
                path.cubicTo(x - 18f, y + 42f - 30f * c, ax, ay + 39f, 2f, 13f)
                drawPath(path, ink(opacity = a, gradient = if (j % 2 == 0) hot else jewel))
                drawPath(path, ink(0xffdf88, a, .88f))
                if (j % 3 == 0) spark(x, y, 2.4f + 1.5f * sin(t * 2 + j), 0xfff0ad, a)
            }
            path.rewind()
            path.moveTo(2f, 4f); path.quadTo(28f, -50f, 70f, -46f)
            path.quadTo(105f, -45f, 146f, -78f); path.quadTo(130f, -47f, 94f, -32f)
            path.quadTo(51f, -16f, 13f, 14f)
            drawPath(path, ink(opacity = a, gradient = jewel))
            drawPath(path, ink(0xffdc80, a, .6f))
            repeat(7) { i ->
                val end = 108f - 6f * i
                val h = -46f + i * 12f
                path.rewind()
                path.moveTo(1f, 7f); path.quadTo(33f, h - 5f, end, h)
                path.quadTo(end - 27f, h + 18f, 5f, 14f)
                drawPath(path, ink(opacity = a, gradient = if (i % 2 == 0) hot else jewel))
                drawPath(path, ink(0xffe8a1, a, .66f))
            }
        }
    }

    private val firebird = Path().apply {
        moveTo(-1f, 36f); cubicTo(-5f, 23f, -26f, 8f, -14f, -6f)
        quadTo(-3f, -16f, -5f, -24f); lineTo(-15f, -35f); lineTo(-4f, -31f)
        lineTo(-4f, -42f); lineTo(2f, -32f); quadTo(10f, -33f, 13f, -26f)
        lineTo(22f, -22f); lineTo(10f, -21f); cubicTo(3f, -8f, 24f, 1f, 10f, 18f); close()
    }
    private val breast = Path().apply {
        moveTo(0f, 30f); quadTo(-11f, 11f, -3f, 3f); quadTo(4f, -3f, 4f, -14f)
        quadTo(5f, -6f, 10f, 3f); quadTo(14f, 11f, 0f, 30f); close()
    }

    private fun Canvas.phoenix(t: Float) {
        val flight = ease((t - 1.35f) / 3.8f)
        val y = 327f - 170.5f * flight + sin(t * 1.9f) * 2.2f
        val flame = ease((t - .15f) / 1.5f)
        val a = ease((t - 1.2f) / 1.85f)
        val spread = ease((t - 1.75f) / 3.4f)
        reflection(195f, 35f + 168f * flight, 0xffbd4a, t, .9f * flame)
        reflection(195f, 37f, 0xfff4ae, t, .89f * flame)
        repeat(5) { i ->
            val f = (t * .24f + .2f * i) % 1f
            val w = 9f + f * 160f
            val cy = 318f + f * 83f
            drawOval(195f - w, cy - 27f * f, 195f + w, cy + 27f * f, ink(0xffd376, flame * (1f - f) * .78f, 1.3f - f))
        }
        halo(195f, 315f, 98f, 0xff9128, .74f * flame)
        repeat(112) { i ->
            val h = (noise[i + 42] + t * (.106f + noise[i] * .06f)) % 1f
            val dx = (noise[i + 127] - .5f) * 390f * (.21f + 1.14f * h)
            val x = 195f + dx + 14f * sin(i + 4f * h + t * .86f)
            val op = flame * sin(h * PI.toFloat()) * (.65f + .32f * sin(t * 3f + i))
            if (i % 9 == 0) spark(x, 319f - h * 288f, 2f + noise[i] * 2f, 0xfff7bd, op)
            else drawCircle(x, 319f - h * 288f, .5f + noise[i + 7] * 1.1f, ink(0xffdb77, op))
        }
        halo(195f, y, 74f, 0xffb438, flame)
        spark(195f, y, (6f + flame * 7f + 2f * sin(t * 4f)) * flame, 0xfff9d9)
        if (a > 0f) group(195f, y, .975f) {
            for (k in -4..4) {
                val d = k / 4f
                val len = max(1f, (310f - y) / .975f * (1f - .24f * abs(d)))
                val z = sin(t * 1.55f + k * .24f) * 12f
                path.rewind(); path.moveTo(-4f, 1f)
                path.cubicTo(d * 12f - 10f, len * .32f, d * 68f + z - 8f, len * .55f, d * 24f + z, len)
                path.cubicTo(d * 54f + z + 18f, len * .59f, d * 18f + 3f, len * .29f, 4f, 1f)
                drawPath(path, ink(opacity = .72f * a, gradient = plume))
                drawPath(path, ink(0xffe395, .65f * a, .82f))
            }
            wing(t, -1f, spread, a)
            wing(t, 1f, spread, a)
            drawPath(firebird, ink(opacity = a, gradient = sun))
            drawPath(firebird, ink(0xfff5ae, a, 1f))
            drawPath(breast, ink(0xfff6bf, a))
            drawCircle(8f, -26f, 1.4f, ink(0x6b2928, a))
            spark(0f, -50f, 4f + ease((t - 4f) / 2f) * 2f, 0xfff8c7, a)
        }
        val bloom = ((t - 4.35f) / 3.6f).coerceIn(0f, 1f)
        if (bloom > 0f && bloom < 1f) repeat(55) { i ->
            val angle = noise[409 + i] * 2f * PI.toFloat()
            val d = (.21f + .33f * noise[i + 26]) * 390f * ease(bloom)
            spark(195f + cos(angle) * d, y + sin(angle) * d * .75f, noise[i] * 2.8f + .6f,
                0xffeb9b, sin(bloom * PI.toFloat()) * .88f)
        }
    }
}

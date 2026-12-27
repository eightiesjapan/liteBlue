package org.stocklite.launcher

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

// "Aurora": big soft fields of light on a dark sky. Dark blue most of the time, darker patches, now and then a hint of purple (user's mock-up,
// build/theme-demo/aurora). The whole sky is one tiny picture (64 x 48), painted again 20 times a second and stretched over the screen:
// one layer, whatever moves in front of it. (Four full-screen layers made 44 % of the frames late while moving.)

private const val AW = 64
private const val AH = 48

/** One field: centre and radii (design units), how it drifts: loop (s), reach (units), and where in the colour cycle it starts. */
private class Field(val x: Float, val y: Float, val rx: Float, val ry: Float, val loop: Float, val dx: Float, val dy: Float, val phase: Float, val hue: Float)

private val FIELDS = listOf(
    Field(200f, 170f, 430f, 280f, 16f, 300f, 140f, 0.0f, 0.0f),
    Field(780f, 300f, 400f, 320f, 19f, 280f, 170f, 1.7f, 1.3f),
    Field(480f, 620f, 520f, 240f, 17f, 340f, 120f, 3.1f, 2.6f),
    Field(900f, 60f, 300f, 230f, 22f, 260f, 150f, 4.4f, 3.9f),
)

/** Light the fields go through, added to the sky: dark blue, dark blue, dark, dark blue, a hint of purple. */
private val PALETTE = arrayOf(intArrayOf(5, 26, 92), intArrayOf(4, 22, 82), intArrayOf(2, 7, 30), intArrayOf(5, 24, 88), intArrayOf(26, 12, 72))

/** One clock for every copy (systems and a game list may both be on screen for a moment): never a jump, never double speed. */
private object AuroraClock {
    val ms = mutableLongStateOf(0L)
    private var last = 0L
    fun tick() {
        val now = SystemClock.uptimeMillis()
        if (now - last >= 40L) { if (last != 0L) ms.longValue += minOf(now - last, 90L); last = now }
    }
    fun rested() { last = 0L }
}

private fun colour(t: Float, out: FloatArray) {
    val n = PALETTE.size; val p = ((t % n) + n) % n; val i = floor(p).toInt() % n; val f = p - floor(p)
    val s = f * f * (3f - 2f * f); val a = PALETTE[i]; val b = PALETTE[(i + 1) % n]
    for (k in 0..2) out[k] = a[k] + (b[k] - a[k]) * s
}

/** The sky at [t] seconds into [px]. */
private fun paintSky(px: IntArray, t: Float) {
    val n = FIELDS.size
    val fx = FloatArray(n); val fy = FloatArray(n); val frx = FloatArray(n); val fry = FloatArray(n); val col = Array(n) { FloatArray(3) }
    for ((i, f) in FIELDS.withIndex()) {
        val p = 2f * PI.toFloat() * t / f.loop + f.phase
        val s = 1f + 0.35f * sin(p * 0.7f + 1f)
        fx[i] = f.x + f.dx * sin(p); fy[i] = f.y + f.dy * cos(p * 0.8f); frx[i] = f.rx * s; fry[i] = f.ry * s
        colour(t / 9f + f.hue, col[i])
    }
    val sx = SCREEN_W / AW; val sy = SCREEN_H / AH
    for (y in 0 until AH) for (x in 0 until AW) {
        val ux = (x + 0.5f) * sx; val uy = (y + 0.5f) * sy
        var r = 5f; var g = 8f; var b = 18f
        for (i in 0 until n) {
            val a = (ux - fx[i]) / frx[i]; val c = (uy - fy[i]) / fry[i]
            val q = 1f - (a * a + c * c) / 4f                 // a soft bell, gone at twice the radius
            if (q > 0f) { val v = q * q * q; r += col[i][0] * v; g += col[i][1] * v; b += col[i][2] * v }
        }
        px[y * AW + x] = (0xFF shl 24) or (r.roundToInt().coerceIn(0, 255) shl 16) or (g.roundToInt().coerceIn(0, 255) shl 8) or b.roundToInt().coerceIn(0, 255)
    }
}

@Composable
internal fun Aurora(u: Units) {
    val moving = LocalLook.current.motion != Motion.None
    // Two pictures in turn: one is painted while the other is on screen.
    val pics = remember { Array(2) { Bitmap.createBitmap(AW, AH, Bitmap.Config.ARGB_8888) } }
    val imgs = remember { pics.map { it.asImageBitmap() } }
    val shown = remember { mutableIntStateOf(-1) }
    LaunchedEffect(moving) {
        val px = IntArray(AW * AH); var next = if (shown.intValue == 0) 1 else 0
        suspend fun paint() {
            val t = if (moving) AuroraClock.ms.longValue / 1000f else 0f
            withContext(Dispatchers.Default) { paintSky(px, t) }
            pics[next].setPixels(px, 0, AW, 0, 0, AW, AH); shown.intValue = next; next = 1 - next
        }
        paint()
        if (!moving) return@LaunchedEffect
        // 20 steps a second: smooth for something this soft. Stops after a minute untouched.
        while (true) {
            if (Rest.due()) { AuroraClock.rested(); snapshotFlow { Rest.last.longValue }.first { !Rest.due() } }
            AuroraClock.tick(); delay(50); paint()
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val i = shown.intValue
        if (i >= 0) drawImage(imgs[i], dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
    }
}

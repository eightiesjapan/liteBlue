package org.stocklite.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.text.TextPaint
import android.view.PixelCopy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// The Home computer theme (user's idea and pictures): a desk at night, a PC or an Amiga. The games stand on the shelf above it, the monitor shows the system,
// or the game's video or picture, and lights up the frame around it, the keyboard and the desk. Another system: a car passes outside, its headlights fall
// through the blinds and change the games on their way.
// The room's pictures are not in the app: art/room/<pc|amiga>-*.webp (without them the theme isn't offered).
// All numbers come from the approved mock-up (build/theme-demo/msdos), 1280 x 960 like its pictures.

enum class Room(val label: String, val line: String, internal val set: RoomSet) {
    PC("MS-DOS", "A PC with its big monitor, at night.", RoomSet("pc", 199f, 227f, 220f, 508f, RectF(190f, 272f, 827f, 758f), 108f, 206f, 1.25f)),
    Amiga("Amiga", "An Amiga with its monitor, at night.", RoomSet("amiga", 193f, 221f, 213f, 466f, RectF(216f, 281f, 715f, 663f), 66f, 162f, 1.9f)),
}
/** [base] = top edge of the shelf; the boxes' feet stand at [foot], hidden behind it. [mid] = the chosen box. [glass] = the picture on the monitor; [rx], [ry] = where the light on its frame begins. */
internal class RoomSet(val id: String, val base: Float, val foot: Float, val h: Float, val mid: Float, val glass: RectF, val rx: Float, val ry: Float, val zoom: Float)

/** What the monitor shows of a game. */
enum class Monitor(val label: String, val line: String) {
    Video("Videos", "The monitor plays the game's video. Games without one show their picture."),
    Art("Art", "The monitor shows the game's picture."),
}

private const val ACROSS = 1280f
/** The row of games ends here, so the clock in the corner never covers the chosen one. */
internal const val CLOCK = 984f
/** How far the games that aren't chosen step back. */
private const val BACK = 0.17f
private const val DARK_OTHERS = 0.3f
private const val GAP = 7f
private const val VY = 252f                 // the point (from the top) the boxes step back to
private const val BEAM_MS = 1150f
private const val BEAM_CUT = 520f           // until then another system is taken up by the same headlights
private const val RIM_W = 800f; private const val RIM_H = 620f
private const val WALL = 0x010612; private const val DIM_COLOUR = 0x010716; private const val EDGE = 0x96C8FF

private fun soft(x: Float) = ease(clamp01(x))
private fun argb(a: Float, rgb: Int) = ((a * 255).roundToInt() shl 24) or rgb

// ---------------------------------------------------------------- the room's pictures

/** Everything of one room, read once. */
internal class RoomArt(val set: RoomSet, val wall: Bitmap, val front: Bitmap, val glass: Bitmap, val light: BitmapShader, val rim: BitmapShader, val day: BitmapShader, val disk: Bitmap, val cd: Bitmap?, val k: Float)

internal object DeskArt {
    private var last by mutableStateOf<Map<String, RoomArt>>(emptyMap())
    fun dir(ctx: Context) = ctx.getExternalFilesDir("art")?.let { File(it, "room") }
    fun there(ctx: Context) = dir(ctx)?.let { d -> Room.entries.all { File(d, "${it.set.id}-front.webp").isFile } } == true
    fun of(r: Room, k: Float) = last["${r.name}$k"]

    private fun hard(b: Bitmap) = b.copy(Bitmap.Config.HARDWARE, false) ?: b
    /** A light mask as a shader over the whole desk. */
    private fun shader(b: Bitmap, to: RectF) = BitmapShader(hard(b), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR
        setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), to, Matrix.ScaleToFit.FILL) }) }

    /** [k] = screen dots per unit of the picture. */
    suspend fun load(ctx: Context, r: Room, k: Float): RoomArt? = of(r, k) ?: withContext(Dispatchers.IO) {
        runCatching {
            val s = r.set; val d = dir(ctx)!!
            fun pic(n: String) = BitmapFactory.decodeFile(File(d, "${s.id}-$n").path) ?: error(n)
            fun fit(b: Bitmap) = if (abs(k - 1f) < 0.01f) b else Bitmap.createScaledBitmap(b, (b.width * k).roundToInt(), (b.height * k).roundToInt(), true)
            val all = RectF(0f, 0f, ACROSS, 960f)
            // Scan lines: every third row of the screen's own dots, so they stay even at any size.
            val glass = fit(pic("glass.webp")).copy(Bitmap.Config.ARGB_8888, true).also { g -> val c = android.graphics.Canvas(g); val p = Paint().apply { color = 0x33000000; blendMode = BlendMode.DST_OVER }; for (y in 0 until g.height step 3) c.drawRect(0f, y.toFloat(), g.width.toFloat(), y + 1f, p) }
            RoomArt(s, hard(fit(pic("wall.webp"))), hard(fit(pic("front.webp"))), hard(glass), shader(pic("light.webp"), all), shader(pic("rim.webp"), RectF(s.rx, s.ry, s.rx + RIM_W, s.ry + RIM_H)), shader(pic("day.webp"), all),
                hard(pic("disk.png")), if (r == Room.PC) hard(pic("cd.png")) else null, k)
        }.onFailure { android.util.Log.w("LiteBlue", "room", it) }.getOrNull()
    }?.also { a -> withContext(Dispatchers.Main) { last = mapOf("${r.name}$k" to a) + last.filterValues { it.k == k } } }

    // Headlights through the blinds: on the boxes, and wide over the room.
    private fun slats(w: Int, h: Int, per: Float): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x - w / 2f - (h / 2f - y) * 0.30f) / (w * 0.2f); val p = exp(-u * u * 1.3f); val b = 0.5f + 0.5f * sin((y + x * 0.05f) / per * 2 * PI.toFloat())
            px[y * w + x] = argb(p * (0.42f + 0.58f * soft(b * 1.7f - 0.35f)), 0xFFF0CE)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
    val beam by lazy { hard(slats(450, 120, 15.5f)) }
    val wide by lazy { hard(slats(280, 240, 8.5f)) }
}

// ---------------------------------------------------------------- the monitor's light

/**
 * The light of the monitor: its picture in 5 x 4 colours (no single bright spots), a little slower than the picture, spread wide.
 * On the sloped frame, on the keyboard and the desk; the headlights over the room come with it.
 */
private val LIGHT = """
uniform shader air; uniform shader glow; uniform shader light; uniform shader rim; uniform shader day; uniform shader wide;
uniform float beam; uniform float base;
half4 main(float2 p) {
    half3 c = air.eval(p).rgb * light.eval(p).rgb * 0.30 + glow.eval(p).rgb * rim.eval(p).rgb * 0.62;
    if (beam > 0.0 && p.y > base) c += wide.eval(p).rgb * day.eval(p).rgb * 0.6;
    return half4(c, max(c.r, max(c.g, c.b)));
}"""

/** A small picture of soft light: how much each of the 5 x 4 colours gives to each of its dots. */
private class Spread(val w: Int, val h: Int, val to: RectF, from: RectF, blur: Float) {
    private val wx = weights(w, to.left, to.width(), from.left, from.width(), 5, blur); private val wy = weights(h, to.top, to.height(), from.top, from.height(), 4, blur)
    private fun weights(n: Int, at: Float, long: Float, from: Float, size: Float, dots: Int, blur: Float) = Array(n) { i ->
        val x = at + (i + 0.5f) / n * long; val o = FloatArray(dots); var s = 5f
        while (s < size) {
            val g = exp(-0.5f * ((from + s - x) / blur).pow(2)) / (blur * 2.5066f) * 10f; val d = (s / size * dots - 0.5f).coerceIn(0f, dots - 1f); val a = min(d.toInt(), dots - 2)
            o[a] += g * (1 - (d - a)); o[a + 1] += g * (d - a); s += 10f
        }; o }
    private val px = IntArray(w * h); private val row = FloatArray(4 * 3)
    /** [mix] = how much of the average colour is mixed in, [sat] / [bright] as in the mock-up. */
    fun paint(c: FloatArray, mean: FloatArray, mix: Float, sat: Float, bright: Float): BitmapShader {
        for (x in 0 until w) {
            for (j in 0 until 4) for (q in 0..2) { var v = 0f; for (i in 0 until 5) v += (c[(j * 5 + i) * 3 + q] * (1 - mix) + mean[q] * mix) * wx[x][i]; row[j * 3 + q] = v }
            for (y in 0 until h) {
                var r = 0f; var g = 0f; var b = 0f; for (j in 0 until 4) { val k = wy[y][j]; r += row[j * 3] * k; g += row[j * 3 + 1] * k; b += row[j * 3 + 2] * k }
                val l = r * 0.213f + g * 0.715f + b * 0.072f; fun f(v: Float) = ((l + (v - l) * sat) * bright * 255).roundToInt().coerceIn(0, 255)
                px[y * w + x] = (255 shl 24) or (f(r) shl 16) or (f(g) shl 8) or f(b)
            }
        }
        val m = Matrix().apply { setRectToRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), to, Matrix.ScaleToFit.FILL) }
        return BitmapShader(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR; setLocalMatrix(m) }
    }
}

private class Glow(private val art: RoomArt) {
    private val g = art.set.glass
    private val air = Spread(32, 24, RectF(0f, 0f, ACROSS, 960f), RectF(-180f, -160f, 1460f, 1000f), 60f)
    private val frame = Spread(20, 16, RectF(art.set.rx, art.set.ry, art.set.rx + RIM_W, art.set.ry + RIM_H), RectF(g.left - 120f, g.top - 96f, g.right + 120f, g.bottom + 96f), 52f)
    val shader = RuntimeShader(LIGHT).apply { setInputShader("light", art.light); setInputShader("rim", art.rim); setInputShader("day", art.day); setFloatUniform("base", art.set.base); setFloatUniform("beam", 0f); setInputShader("wide", art.day) }
    private val paint = Paint().apply { blendMode = BlendMode.PLUS }
    private val want = FloatArray(60); private val now = FloatArray(60); private val mean = FloatArray(3)
    /** Goes up with every change: what is drawn again. */
    val step = mutableIntStateOf(0)
    private val asked = mutableIntStateOf(0)
    init { spread() }

    /** The monitor's picture, small (20 x 15). */
    fun take(b: Bitmap, at: Boolean) {
        val px = IntArray(300); b.getPixels(px, 0, 20, 0, 0, 20, 15); want.fill(0f); val n = IntArray(20)
        for (y in 0 until 15) for (x in 0 until 20) { val i = min(3, y * 4 / 15) * 5 + x / 4; val p = px[y * 20 + x]; want[i * 3] += (p shr 16 and 255) / 255f; want[i * 3 + 1] += (p shr 8 and 255) / 255f; want[i * 3 + 2] += (p and 255) / 255f; n[i]++ }
        for (i in 0 until 60) want[i] /= n[i / 3].toFloat()
        if (at) { want.copyInto(now); spread() }
        asked.intValue++
    }
    private fun spread() {
        mean.fill(0f); for (i in 0 until 60) mean[i % 3] += now[i] / 20f
        shader.setInputShader("air", air.paint(now, mean, 0.6f, 1.45f, 1.5f)); shader.setInputShader("glow", frame.paint(now, mean, 0.45f, 1.15f, 1.75f)); step.intValue++
    }
    /** Follows the picture, 30 steps a second, and stops once it is there. */
    suspend fun run() {
        var seen = -1
        while (true) {
            snapshotFlow { asked.intValue }.first { it != seen }; var last = 0L
            while (true) {
                val t = withFrameNanos { it }; if (last != 0L && t - last < 30_000_000L) continue
                val dt = if (last == 0L) 0.033f else ((t - last) / 1e9f).coerceAtMost(0.1f); last = t; val a = 1f - exp(-dt * 7.7f); var far = 0f
                for (i in 0 until 60) { val d = want[i] - now[i]; now[i] += d * a; far = max(far, abs(d)) }
                spread(); if (far < 0.006f) { seen = asked.intValue; break }
            }
        }
    }
    fun draw(c: android.graphics.Canvas, beamX: Float?, left: Boolean) {
        if (beamX != null) {
            val w = DeskArt.wide; val m = Matrix().apply { setRectToRect(RectF(0f, 0f, w.width.toFloat(), w.height.toFloat()), RectF(beamX - 588f, 0f, beamX + 532f, 960f), Matrix.ScaleToFit.FILL); if (left) postScale(-1f, 1f, ACROSS / 2, 0f) }
            shader.setInputShader("wide", BitmapShader(w, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR; setLocalMatrix(m) }); shader.setFloatUniform("beam", 1f)
        } else shader.setFloatUniform("beam", 0f)
        paint.shader = shader; c.drawRect(0f, art.set.ry.coerceAtMost(art.set.base), ACROSS, 960f, paint)
    }
}

// ---------------------------------------------------------------- the shelf

/** The games of a system (or of Recent, Faves) as boxes: all equally high, as wide as their covers are. */
internal class Shelf(val key: String, /** Without the pictures' version. */ val id: String, val games: List<Game>, val entryOf: (Int) -> SystemEntry, private val root: File?) {
    private val shape = FloatArray(games.size) { 0.72f }
    private val version = mutableIntStateOf(0)
    private val found = ConcurrentHashMap<Int, GameFiles>()
    fun files(i: Int) = found.getOrPut(i) { filesOf(root, entryOf(i), games[i]) }
    fun wide(i: Int): Float { version.intValue; return shape[i] }
    @Volatile private var begun = false
    /** The covers' shapes, the ones around [from] first. */
    suspend fun read(from: Int) {
        if (begun || games.isEmpty()) return
        begun = true
        withContext(Dispatchers.IO) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            for ((done, i) in games.indices.sortedBy { abs(it - from) }.withIndex()) {
                val f = files(i).cover
                if (f != null) shape[i] = shapes.getOrPut(f.path) { BitmapFactory.decodeFile(f.path, o); if (o.outWidth > 0) (o.outWidth.toFloat() / o.outHeight).coerceIn(0.45f, 1.7f) else 0.72f }
                if (done == 24) version.intValue++
            }
            version.intValue++
        }
    }
    companion object {
        private val shapes = ConcurrentHashMap<String, Float>()
        private val kept = LinkedHashMap<String, Shelf>()
        fun of(key: String, games: List<Game>, root: File?, entryOf: (Int) -> SystemEntry): Shelf {
            val k = "$key|${Pics.version}"; kept[k]?.let { if (it.games === games) return it }
            while (kept.size > 11) kept.remove(kept.keys.first())
            return Shelf(k, key, games, entryOf, root).also { kept.remove(k); kept[k] = it }
        }
    }

    /** The middle of the chosen box (between two while moving). */
    fun middle(p: Float, set: RoomSet): Float { val i = floor(p).toInt(); var a = set.mid; var b = Float.NaN; places(p, set) { q, x, w -> if (q == i) a = x + w / 2; if (q == i + 1) b = x + w / 2 }; return if (b.isNaN()) a else a + (b - a) * (p - i) }
    /** Half the chosen box and the gap beside it: the others keep clear of it. */
    fun half(p: Float, set: RoomSet): Float { val i = floor(p).toInt().coerceIn(0, games.size - 1); val w = wide(i); return (w + (wide(min(i + 1, games.size - 1)) - w) * (p - i)) * set.h / 2 + GAP }
    /** Where the boxes stand with [p] in front: number, left edge, width. */
    inline fun places(p: Float, set: RoomSet, use: (Int, Float, Float) -> Unit) {
        val n = games.size; if (n == 0) return
        val i0 = floor(p).toInt().coerceIn(0, n - 1); val fr = p - i0; val h = set.h
        val c = (wide(i0) * h) / 2 + fr * ((wide(i0) * h) / 2 + GAP + (wide(min(i0 + 1, n - 1)) * h) / 2)
        var r = (wide(i0) * h); var j = i0; while (j < n - 1 && r < 1800f) { j++; r += GAP + (wide(j) * h) }
        var l = 0f; var i = i0; while (i > 0 && l > -1800f) { i--; l -= GAP + (wide(i) * h) }
        val off = if (i == 0 && j == n - 1 && r - l < CLOCK - 24f) min(ACROSS / 2, CLOCK - (r - l) / 2) - (l + r) / 2
            else { var o = set.mid - c; if (j == n - 1) o = max(o, CLOCK - r); if (i == 0) o = min(o, 24f - l); o }
        var x = off + l
        for (q in i..j) { val b = (wide(q) * h); if (x < ACROSS + 140f && x + b > -140f) use(q, x, b); x += b + GAP }
    }
}

/** Paints boxes. Their own shading is in their pictures ([paintBox]); here comes the night: the lamp's blue, darker ones further back. */
private class ShelfPainter(private val set: RoomSet) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val flat = Paint()
    private val dusk = Bitmap.createBitmap(IntArray(32) { val y = it / 31f; argb(if (y < 0.5f) blend(0.28f, 0.13f, y * 2) else blend(0.13f, 0.30f, y * 2 - 1), DIM_COLOUR) }, 1, 32, Bitmap.Config.ARGB_8888)
    private val lip = Paint().apply { shader = LinearGradient(0f, set.base - 16f, 0f, set.base, 0, 0x80000000.toInt(), Shader.TileMode.CLAMP) }
    private val to = RectF(); private val mask = Paint().apply { blendMode = BlendMode.DST_IN }
    private val layer = Paint(); private val bright = Paint().apply { blendMode = BlendMode.PLUS; colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(1.6f, 1.6f, 1.6f, 1f) }) }
    private val keep = intArrayOf(0, -0x1000000); private val cut = intArrayOf(-0x1000000, 0)
    private val m = Matrix(); private val edgeKeep = LinearGradient(-75f, 0f, 75f, 0f, keep, null, Shader.TileMode.CLAMP); private val edgeCut = LinearGradient(-75f, 0f, 75f, 0f, cut, null, Shader.TileMode.CLAMP)

    private fun mixed(a: Int, b: Int, t: Float) = a + (b - a) * t
    /** The room's light on a box at [x] (0..1); [own] = how much it shows its own colours. */
    private fun tone(x: Float, own: Float, dark: Float): LightingColorFilter {
        val left = x < 0.5f; val k = if (left) x * 2 else x * 2 - 1
        fun c(l: Int, m: Int, r: Int, shift: Int): Int { val v = if (left) mixed(l, m, k) else mixed(m, r, k); return (((v * (1 - own) + (222f + (v - 170f) * 0.25f) * own) * (1 - dark)).roundToInt().coerceIn(0, 255)) shl shift }
        val o = { v: Int -> (v * dark).roundToInt() }
        return LightingColorFilter(c(168, 112, 82, 16) or c(203, 150, 114, 8) or c(255, 222, 196, 0), (o(DIM_COLOUR shr 16) shl 16) or (o(DIM_COLOUR shr 8 and 255) shl 8) or o(DIM_COLOUR and 255))
    }

    /** [foc] 0 = the systems (all alike), 1 = one of the games is chosen. [full] = in the headlights. */
    fun row(c: android.graphics.Canvas, s: Shelf, p0: Float, foc: Float, full: Boolean, cover: (Int) -> Bitmap?) {
        c.save(); c.clipRect(0f, 0f, ACROSS, set.base + 2f)
        // The others step back around the chosen one, wherever it stands (at the ends of a list it isn't in the middle).
        val mid = s.middle(p0, set); val half = s.half(p0, set)
        for (pass in 0..1) s.places(p0, set) { i, x0, w0 ->
            val near = soft(1f - abs(i - p0)); if ((near > 0f) == (pass == 1)) {
                val k = if (full) 1f else 1f / (1f + (1f - near) * BACK * foc); val x = mid + (x0 - mid) * k + (if (i > p0) half else -half) * (1f - k); val y = VY + (set.foot - set.h - VY) * k; val w = w0 * k; val h = set.h * k
                if (x < ACROSS && x + w > 0f) {
                    to.set(x, y, x + w, y + h); val b = cover(i); val dark = if (full) 0f else DARK_OTHERS * (1f - near) * foc
                    p.colorFilter = tone(clamp01((x + w / 2) / ACROSS), if (full) 1f else blend(0.55f, near, foc), dark); p.alpha = 255
                    if (b != null) c.drawBitmap(b, null, to, p) else { flat.color = 0xFF0B1430.toInt(); c.drawRect(to, flat) }
                    val lit = if (full) 1f else near * foc
                    if (lit < 1f) { p.colorFilter = null; p.alpha = ((1f - lit) * 255).roundToInt(); c.drawBitmap(dusk, null, to, p) }
                    if (lit > 0.02f && !full) { flat.color = argb(0.55f * lit, EDGE); c.drawRect(x, y, x + w, y + 1.4f, flat); c.drawRect(x, y, x + 1.4f, y + h, flat); flat.color = argb(0.22f * lit, EDGE); c.drawRect(x + w - 1.2f, y, x + w, y + h, flat) }
                }
            }
        }
        c.restore()
    }
    fun lip(c: android.graphics.Canvas) = c.drawRect(0f, set.base - 16f, ACROSS, set.base + 2f, lip)

    /** The headlights at [q] 0..1: the old games before them, the new ones behind, both in full light where they shine. */
    fun beam(c: android.graphics.Canvas, q: Float, left: Boolean, old: (android.graphics.Canvas, Boolean) -> Unit, now: (android.graphics.Canvas, Boolean) -> Unit) {
        val bx = beamAt(q); val night = sin(PI.toFloat() * clamp01(q * 1.02f)) * 0.62f; val b = DeskArt.beam; val h = 240f
        fun turned(f: () -> Unit) { c.save(); if (left) c.scale(-1f, 1f, ACROSS / 2, 0f); f(); c.restore() }
        fun part(keepOld: Boolean) = turned { m.setSkew(-0.30f, 0f); m.postTranslate(bx + 36f, 0f); mask.shader = if (keepOld) edgeKeep else edgeCut; mask.shader.setLocalMatrix(m); c.drawRect(-10f, 0f, ACROSS + 10f, h, mask) }
        p.colorFilter = null; p.alpha = 61; turned { to.set(bx - 450f, 0f, bx + 450f, h); c.save(); c.clipRect(0f, 0f, ACROSS, set.base); c.drawBitmap(b, null, to, p); c.restore() }
        flat.blendMode = BlendMode.SRC_ATOP
        for (o in 0..1) { c.saveLayer(0f, 0f, ACROSS, h, layer); flat.blendMode = BlendMode.SRC_OVER; if (o == 0) old(c, false) else now(c, false); part(o == 0); flat.blendMode = BlendMode.SRC_ATOP; flat.color = argb(night, WALL); c.drawRect(0f, 0f, ACROSS, h, flat); c.restore() }
        flat.blendMode = BlendMode.SRC_OVER
        val l = if (left) ACROSS - bx - 450f else bx - 450f
        c.saveLayer(max(0f, l + 3f), 0f, min(ACROSS, l + 897f), h, bright)
        for (o in 0..1) { c.saveLayer(0f, 0f, ACROSS, h, layer); if (o == 0) old(c, true) else now(c, true); part(o == 0); c.restore() }
        turned { to.set(bx - 450f, 0f, bx + 450f, h); mask.shader = null; c.drawBitmap(b, null, to, mask) }
        c.restore()
    }
    companion object { fun beamAt(q: Float) = -330f + 2040f * (q * 0.55f + soft(q) * 0.45f) }
}

private fun boxId(s: Shelf, i: Int, k: Float) = "deskbox|$k|${s.files(i).cover?.path ?: ("|" + s.games[i].name)}"
/** A cover as a box on the shelf: a fine light edge on the left, darker to the right. */
private fun paintBox(s: Shelf, i: Int, h: Float, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val f = s.files(i).cover; val hh = (h * k).roundToInt(); val src = f?.let { read(it, hh / 3, hh) }
    val shape = if (src != null) (src.width.toFloat() / src.height).coerceIn(0.45f, 1.7f) else 0.72f; val w = (hh * shape).roundToInt()
    val b = src ?: nameCard(s.games[i].name, w, hh, k * 1.1f)
    return Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888).also { o ->
        val c = android.graphics.Canvas(o); c.drawBitmap(b, null, RectF(0f, 0f, w.toFloat(), hh.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        val e = min(0.03f, 3 * k / w)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(argb(0.28f, EDGE), 0x1A000000, 0x29000008, 0x80000000.toInt()), floatArrayOf(0f, e, 0.9f, 1f), Shader.TileMode.CLAMP) })
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, hh.toFloat(), intArrayOf(argb(0.02f, DIM_COLOUR), argb(0.01f, DIM_COLOUR), argb(0.10f, DIM_COLOUR)), null, Shader.TileMode.CLAMP) })
    }
}

@Composable
private fun rememberCovers(s: Shelf, mid: Int, h: Float, k: Float): Map<Int, State<ImageBitmap?>> {
    val m = HashMap<Int, State<ImageBitmap?>>()
    for (i in max(0, mid - 11)..min(s.games.size - 1, mid + 12)) key(s.key, i) { m[i] = rememberMade(boxId(s, i, k)) { read -> paintBox(s, i, h, k, read) } }
    return m
}

// ---------------------------------------------------------------- what the monitor shows

/** One thing on the monitor: a system, or a game. */
private class Show(val id: String, val e: SystemEntry, val g: Game?, val f: GameFiles?, val clip: File?)

private fun screenId(s: Show, room: Room, k: Float) = "deskscreen|$k|${room.name}|${s.id}|${Bios.without.contains(s.e.def.id)}"
private fun paintScreen(ctx: Context, s: Show, room: Room, k: Float, artDir: File?, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val g = room.set.glass; val w = (g.width() * k).roundToInt(); val h = (g.height() * k).roundToInt(); val o = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(o); val p = Paint(Paint.FILTER_BITMAP_FLAG)
    c.drawColor(0xFF050508.toInt()); val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
    if (s.g == null) {
        val file = Art.system(artDir, s.e.def.id); val fr = framing(s.e.def.id, file?.path?.contains("/mine/") == true)
        file?.let { read(it, (w * fr.first).toInt(), (h * fr.first).toInt()) }?.let { c.drawBitmap(it, Scene.window(it, w, h, fr), all, p) }
        c.drawRect(0f, h * 0.52f, w.toFloat(), h.toFloat(), Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, h * 0.52f, 0f, h.toFloat(), 0, 0xBF000000.toInt(), Shader.TileMode.CLAMP) })
        // 640 across, like the mock-up's monitor.
        val z = w / 640f; c.save(); c.scale(z, z); val hh = h / z
        val logo = Pics.find(artDir?.parentFile?.let { File(it, "logos") }, s.e.def.id)?.let { read(it, (660 * z).toInt(), (192 * z).toInt()) }
        if (logo == null || !drawLogo(c, logo, 320f, hh - 80f, 30000f, 280f, 76f, z, 10f)) {
            val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; typeface = selawik(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER; textSize = 54f; setShadowLayer(12f, 0f, 4f, 0xD9000000.toInt()) }
            while (t.textSize > 20f && t.measureText(s.e.def.name) > 560f) t.textSize -= 2f
            c.drawText(s.e.def.name, 320f, hh - 66f, t)
        }
        if (s.e.def.id in Bios.without) c.drawText("BIOS missing", 320f, hh - 14f, TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC4D2EE.toInt(); typeface = selawik(ctx, R.font.selawik_semibold); textAlign = Paint.Align.CENTER; textSize = 20f })
        c.restore()
        return o
    }
    val art = s.f?.back?.let { read(it, w, h) }
    if (art != null) c.drawBitmap(art, Scene.window(art, w, h, 1f to 0.5f), all, p)
    else {
        val b = s.f?.cover?.let { read(it, (h * 0.5f).toInt(), (h * 0.9f).toInt()) } ?: nameCard(s.g.name, (h * 0.65f).toInt(), (h * 0.9f).toInt(), k * 1.7f)
        val z = min(h * 0.9f / b.height, w * 0.9f / b.width); val bw = b.width * z; val bh = b.height * z; c.drawBitmap(b, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), p)
    }
    return o
}

/** The monitor: the new thing fades in over the last one. A game with a video never shows its picture first: dark until the video is there. */
@Composable
private fun MonitorPicture(u: Units, s: Show, room: Room, k: Float, artDir: File?, sound: Boolean, playing: (Boolean) -> Unit) {
    val look = LocalLook.current; val ctx = LocalContext.current; val still = look.motion == Motion.None; val scale = 0.75f
    val shown = remember { mutableStateListOf(s) }
    if (shown.last().id != s.id) { shown.removeAll { it.id == s.id }; shown.add(s); while (shown.size > 3) shown.removeAt(0) }
    for (x in shown.toList()) key(x.id) {
        val a = remember { Animatable(if (shown.size == 1) 1f else 0f) }; val top = x.id == s.id
        val pic = if (x.clip == null) rememberMade(screenId(x, room, k)) { read -> paintScreen(ctx, x, room, k, artDir, read) } else null
        if (x.g == null && top && u.k == 1f && !Startup.reported && pic?.value != null) { val act = ctx as? android.app.Activity; LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) } }
        LaunchedEffect(x.id) {
            if (a.value < 1f) { if (pic != null) kotlinx.coroutines.withTimeoutOrNull(500) { snapshotFlow { pic.value }.first { it != null } }; if (still) a.snapTo(1f) else a.animateTo(1f, tween(if (x.clip != null) 320 else if (x.g == null) 480 else 360, easing = LinearEasing)) }
            val i = shown.indexOfFirst { it.id == x.id }; if (i > 0) shown.removeRange(0, i)
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = ease(a.value) }.background(Color(0xFF050508)), contentAlignment = Alignment.Center) {
            if (pic != null) Canvas(Modifier.fillMaxSize()) { pic.value?.let { drawContext.canvas.nativeCanvas.drawBitmap(it.asAndroidBitmap(), null, RectF(0f, 0f, size.width, size.height), FILTER) } }
            else if (x.clip != null) {
                var go by remember { mutableStateOf(false) }
                LaunchedEffect(top) { if (top && !go) { delay(if (still) 300 else 220); go = true } }
                val g = room.set.glass
                if (go) Clip(u, x.clip, g.width() * scale, g.height() * scale, { playing(true) }, fill = true, sound = sound && top, cut = 1.2f..1.72f)
            }
        }
    }
}
private val FILTER = Paint(Paint.FILTER_BITMAP_FLAG)

// ---- X: the game's details, as a text file in an old editor

private const val COLS = 54
private const val LINES = 13
private fun wrapped(t: String): List<String> {
    val o = ArrayList<String>()
    for (par in t.split('\n')) { var l = ""; for (w in par.split(' ').filter { it.isNotEmpty() }) { val n = if (l.isEmpty()) w else "$l $w"; if (n.length > COLS) { if (l.isNotEmpty()) o += l; l = w } else l = n }; o += l }
    return o
}
@Composable
private fun EditorPage(s: Show, root: File?) {
    val g = s.g ?: return
    val info by produceState<GameInfo?>(null, s.id) { value = withContext(Dispatchers.IO) { infoOf(root, s.e, g) } }
    val lines = remember(info) { wrapped(info?.description ?: "No details yet. Press Start to find them.") }
    val at = remember(s.id) { mutableIntStateOf(0) }
    LaunchedEffect(lines) { while (true) { snapshotFlow { Nav.scrollHeld }.first { it != 0 }; var wait = 260L; while (Nav.scrollHeld != 0) { at.intValue = (at.intValue + Nav.scrollHeld).coerceIn(0, (lines.size - LINES).coerceAtLeast(0)); delay(wait); wait = 70L } } }
    val file = remember(g.name) { g.name.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(8).ifEmpty { "GAME" } + ".TXT" }
    val p = remember { TextPaint().apply { typeface = android.graphics.Typeface.MONOSPACE; textSize = 17f; textScaleX = 1f; textScaleX = 10f / measureText("M"); isAntiAlias = true } }; val box = remember { Paint() }
    Canvas(Modifier.fillMaxSize()) {
        val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(size.width / 640f, size.height / 480f)
        fun rect(x: Float, y: Float, w: Float, h: Float, col: Int) { box.style = Paint.Style.FILL; box.color = col; c.drawRect(x, y, x + w, y + h, box) }
        fun text(t: String, x: Float, y: Float, col: Int) { p.color = col; c.drawText(t, x, y + 16f, p) }
        val grey = 0xFFA8A8A8.toInt(); val blue = 0xFF0000A8.toInt(); val black = 0xFF000000.toInt()
        rect(0f, 0f, 640f, 480f, blue); rect(0f, 20f, 640f, 22f, grey); text("File  Edit  Search  Help", 44f, 20f, black)
        box.style = Paint.Style.STROKE; box.strokeWidth = 2f; box.color = grey; c.drawRect(27f, 58f, 613f, 426f, box)
        rect(310f - file.length * 5, 48f, file.length * 10f + 20f, 20f, grey); text(file, 320f - file.length * 5, 47f, blue)
        text(g.name.take(COLS), 44f, 75f, 0xFFFFFF54.toInt())
        text(listOfNotNull(info?.year, info?.genre, info?.developer).joinToString("  ").take(COLS), 44f, 98f, 0xFF54FFFF.toInt())
        for (n in 0 until LINES) lines.getOrNull(at.intValue + n)?.let { text(it, 44f, 131f + n * 21, -1) }
        rect(0f, 436f, 640f, 22f, grey); rect(0f, 458f, 640f, 22f, black); text(if (lines.size > LINES) "Up/Down Scroll" else "", 34f, 436f, black); text("X Close", 536f, 436f, black)
        c.restore()
    }
}

// ---------------------------------------------------------------- the whole desk

/** A starts a game: straight into the monitor, then the game. Nothing else is taken meanwhile. */
internal object Desk {
    var pending by mutableStateOf<(() -> Unit)?>(null); private set
    internal var scenes = 0
    /** 0..1: how far into the monitor. */
    val dive = mutableFloatStateOf(0f)
    /** The shelf in front: what a finger touches. */
    internal var front: Triple<Shelf, Glider, Room>? = null
    fun start(run: () -> Unit) { if (pending != null) return; if (scenes > 0 && Themes.look().let { it.theme == Theme.Desk && it.full }) pending = run else run() }
    fun done() { pending = null }
}

/** The last change of systems: [from] stood on the shelf at [p]. */
private class Change(val from: Shelf, val p: Float, val left: Boolean)

/**
 * The desk. It stays where it is while a system is opened: [inGames] only changes what the monitor shows and lights up one of the boxes.
 * [shelf], [v] = the games and the one in front; [e] = its system.
 */
@Composable
private fun DeskScene(u: Units, shelf: Shelf, v: Int, e: SystemEntry, inGames: Boolean, artDir: File?, next: List<Pair<Shelf, Int>>, leftward: () -> Boolean) {
    val look = LocalLook.current; val ctx = LocalContext.current; val room = look.room; val set = room.set; val real = u.k == 1f
    val k = u.pxPerUnit * 0.75f; val kp = k / u.fine; val mk = if (real) k else 1f.coerceAtMost(k / u.fine)
    val root = remember { ctx.getExternalFilesDir("media") }
    val art by produceState(DeskArt.of(room, mk), room, mk) { value = DeskArt.of(room, mk) ?: DeskArt.load(ctx, room, mk) }
    LaunchedEffect(room) { withContext(Dispatchers.Default) { DeskArt.beam; DeskArt.wide } }
    val a = art?.takeIf { it.set === set }

    val n = shelf.games.size
    val g = rememberGlider(shelf, n.coerceAtLeast(1), v.coerceIn(0, max(0, n - 1)), false, look, 0.17f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    LaunchedEffect(shelf) { shelf.read(v) }
    LaunchedEffect(shelf) { delay(350); for ((s, at) in next) { s.read(at); withContext(Dispatchers.IO) { for (i in max(0, at - 6)..min(s.games.size - 1, at + 7)) Pics.make(boxId(s, i, kp)) { read -> paintBox(s, i, set.h, kp, read) } } } }

    // Another system: headlights (or a fade). Pressed again before they have reached the middle: the same ones bring the next one.
    val u0 = remember { mutableFloatStateOf(BEAM_MS) }; var change by remember { mutableStateOf<Change?>(null) }; val was = remember { arrayOf<Any>(shelf, g) }
    val before = was[0] as Shelf
    if (before !== shelf) {
        if (before.id != shelf.id && look.motion != Motion.None && !(change != null && u0.floatValue < BEAM_CUT)) { change = Change(before, (was[1] as Glider).at(), leftward()); u0.floatValue = 0f }
        was[0] = shelf
    }
    was[1] = g
    LaunchedEffect(change) {
        if (change == null) return@LaunchedEffect
        val long = if (look.full) BEAM_MS else 420f; val t0 = withFrameNanos { it }
        while (true) { val t = withFrameNanos { (it - t0) / 1e6f }; u0.floatValue = if (look.full) t else t / long * BEAM_MS; if (t >= long) break }
        change = null
    }
    val old = change?.let { c -> rememberCovers(c.from, c.p.roundToInt(), set.h, kp) }
    val covers = rememberCovers(shelf, base, set.h, kp)
    val now = rememberUpdatedState(covers); val then = rememberUpdatedState(old)
    val foc by animateFloatAsState(if (inGames && change == null) 1f else 0f, tween(if (look.motion == Motion.None) 0 else 900, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.6f, 0.3f, 1f)), label = "foc")

    // On the monitor.
    val game = if (inGames && n > 0) shelf.games[v.coerceIn(0, n - 1)] else null
    val show = remember(e, game, look.monitor, Pics.version) {
        if (game == null) Show("s|${e.def.id}|${Themes.sega}|${Pics.version}", e, null, null, null)
        else shelf.files(v.coerceIn(0, n - 1)).let { f -> val clip = f.video.takeIf { look.monitor == Monitor.Video && u.k > 0.4f }; Show("g|${game.path}|${clip != null}|${Pics.version}", e, game, f, clip) }
    }
    var playing by remember(show) { mutableStateOf(false) }
    val glow = remember(a) { a?.let { Glow(it) } }
    LaunchedEffect(glow) { glow?.run() }
    // What it shows, 20 x 15 dots, read back from the screen: a few times after a change, all the time while a video plays.
    val where = remember { Rect() }
    LaunchedEffect(glow, show, playing, Nav.details) {
        val w = (ctx as? android.app.Activity)?.window ?: return@LaunchedEffect; val gl = glow ?: return@LaunchedEffect; val b = Bitmap.createBitmap(20, 15, Bitmap.Config.ARGB_8888); var i = 0
        while (playing || i < 9) {
            delay(if (playing && i >= 9) 130 else 90); i++
            if (Rest.due() || Desk.pending != null || where.isEmpty) { if (Rest.due()) snapshotFlow { Rest.last.longValue }.first { !Rest.due() }; continue }
            val ok = suspendCancellableCoroutine { c -> runCatching { PixelCopy.request(w, where, b, { r -> if (c.isActive) c.resumeWith(Result.success(r == PixelCopy.SUCCESS)) }, android.os.Handler(android.os.Looper.getMainLooper())) }.onFailure { if (c.isActive) c.resumeWith(Result.success(false)) } }
            if (Dev.on("desklog")) android.util.Log.i("LiteBlueDesk", "$ok $where ${Integer.toHexString(b.getPixel(3, 7))} ${Integer.toHexString(b.getPixel(10, 3))} ${Integer.toHexString(b.getPixel(16, 7))}")
            if (ok) gl.take(b, look.motion == Motion.None)
        }
    }

    // A game starts: into the monitor.
    val dive = if (real) Desk.dive else remember { mutableFloatStateOf(0f) }
    if (real) {
        DisposableEffect(Unit) { Desk.scenes++; onDispose { Desk.scenes--; Desk.done() } }
        Desk.front = Triple(shelf, g, room)
        val run = Desk.pending
        LaunchedEffect(run) {
            if (run == null) return@LaunchedEffect
            try {
                val t0 = withFrameNanos { it }; var gone = false
                while (true) { val t = withFrameNanos { (it - t0) / 1e6f }; dive.floatValue = clamp01(t / 760f); if (!gone && t > 560f) { gone = true; run() }; if (t > 760f) break }
                // The game is on its way; if it isn't (no BIOS, no emulator), back to the desk.
                kotlinx.coroutines.withTimeoutOrNull(1500) { snapshotFlow { Rest.last.longValue to (Nav.message != null || BiosAsk.miss != null || CorePick.def != null) }.first { Rest.due() || it.second } }
                if (Rest.due()) { snapshotFlow { Rest.last.longValue }.first { !Rest.due() } }
                else { val t1 = withFrameNanos { it }; while (dive.floatValue > 0f) { val t = withFrameNanos { (it - t1) / 1e6f }; dive.floatValue = 1f - clamp01(t / 320f) } }
            } finally { dive.floatValue = 0f; Desk.done() }
        }
    }

    val lamps = remember { mutableFloatStateOf(0f) }; val cd = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(show, change, Desk.pending) { // The disk works for a moment whenever something is loaded.
        if (!real || look.motion == Motion.None) return@LaunchedEffect
        try { val t0 = android.os.SystemClock.uptimeMillis(); while (true) { val t = (android.os.SystemClock.uptimeMillis() - t0).toFloat(); if (t > 850f && Desk.pending == null) break; lamps.floatValue = if (sin(t / 23f) + sin(t / 61f) > 0.1f) 1f else if (room == Room.Amiga) 0.15f else 0f; delay(34) } } finally { lamps.floatValue = 0f }
    }
    LaunchedEffect(playing) { if (!playing || !real || look.motion == Motion.None) { cd.floatValue = 0f; return@LaunchedEffect }
        var on = false; while (true) { if (Rest.due()) snapshotFlow { Rest.last.longValue }.first { !Rest.due() }; on = !on; if (room == Room.PC) cd.floatValue = if (on) 0.9f else 0f else lamps.floatValue = if (on) 1f else 0f; delay(if (room == Room.PC) 283 else if (on) 160 else 1900) } }

    Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
        if (a == null) return@Box
        Box(Modifier.fillMaxSize().graphicsLayer {
            val q = dive.floatValue; if (q > 0f) { val t = ease(q); val cx = set.glass.centerX() / ACROSS; val cy = set.glass.centerY() / 960f; val z = 1f + t * set.zoom; transformOrigin = TransformOrigin(cx, cy); scaleX = z; scaleY = z; translationX = (0.5f - cx) * size.width * t; translationY = (0.5f - cy) * size.height * t }
        }) {
            // The wall and the shelf with its games.
            val painter = remember(set) { ShelfPainter(set) }
            Canvas(Modifier.fillMaxSize()) { drawContext.canvas.nativeCanvas.drawBitmap(a.wall, null, RectF(0f, 0f, size.width, 240f * k), FILTER) }
            Canvas(Modifier.size(u.dp(SCREEN_W), u.dp(180f))) {
                val c = drawContext.canvas.nativeCanvas; val ch = change; c.save(); c.scale(k, k)
                val pick = { i: Int -> now.value[i]?.value?.asAndroidBitmap() }
                if (ch == null) painter.row(c, shelf, g.at(), foc, false, pick)
                else {
                    val q = clamp01(u0.floatValue / BEAM_MS); val from = { i: Int -> then.value?.get(i)?.value?.asAndroidBitmap() }
                    if (look.full) painter.beam(c, q, ch.left, { x, full -> painter.row(x, ch.from, ch.p, 0f, full, from) }, { x, full -> painter.row(x, shelf, g.at(), 0f, full, pick) })
                    else {
                        val o = soft(q); c.saveLayerAlpha(0f, 0f, ACROSS, 240f, ((1f - o) * 255).roundToInt()); painter.row(c, ch.from, ch.p, 0f, false, from); c.restore()
                        c.saveLayerAlpha(0f, 0f, ACROSS, 240f, (o * 255).roundToInt()); painter.row(c, shelf, g.at(), 0f, false, pick); c.restore()
                    }
                }
                painter.lip(c); c.restore()
            }
            // The monitor behind its glass.
            val gl = set.glass
            Box(Modifier.offset(u.dp(gl.left * 0.75f), u.dp(gl.top * 0.75f)).size(u.dp(gl.width() * 0.75f), u.dp(gl.height() * 0.75f)).clipToBounds().background(Color(0xFF050508))
                .onGloballyPositioned { val o = it.positionInWindow(); if (Desk.pending == null) where.set(o.x.roundToInt(), o.y.roundToInt(), (o.x + it.size.width).roundToInt(), (o.y + it.size.height).roundToInt()) }) {
                MonitorPicture(u, show, room, kp, artDir, sound = real) { playing = it }
                val text by animateFloatAsState(if (Nav.details && real && inGames) 1f else 0f, tween(130), label = "editor")
                if (text > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = text }) { EditorPage(show, root) }
            }
            Canvas(Modifier.fillMaxSize()) {
                val c = drawContext.canvas.nativeCanvas; c.drawBitmap(a.glass, null, RectF(gl.left * k, gl.top * k, gl.right * k, gl.bottom * k), FILTER)
                c.drawBitmap(a.front, null, RectF(0f, 0f, size.width, size.height), FILTER)
            }
            Canvas(Modifier.fillMaxSize()) {
                val m = glow ?: return@Canvas; m.step.intValue; val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(k, k)
                val ch = change; m.draw(c, if (ch != null && look.full) ShelfPainter.beamAt(clamp01(u0.floatValue / BEAM_MS)) else null, ch?.left == true); c.restore()
            }
            if (real) {
                Lamp(u, a.disk, if (room == Room.PC) 941f else 905f, if (room == Room.PC) 444f else 900f) { lamps.floatValue }
                a.cd?.let { Lamp(u, it, 956f, 341f) { cd.floatValue } }
            }
        }
        Canvas(Modifier.fillMaxSize()) { val b = clamp01((dive.floatValue - 0.75f) * 4f); if (b > 0f) drawRect(Color.Black, alpha = b) }
    }
}

@Composable
private fun Lamp(u: Units, b: Bitmap, x: Float, y: Float, on: () -> Float) {
    Canvas(Modifier.offset(u.dp(x * 0.75f), u.dp(y * 0.75f)).size(u.dp(b.width * 0.75f), u.dp(b.height * 0.75f)).graphicsLayer { alpha = on() }) { drawContext.canvas.nativeCanvas.drawBitmap(b, null, RectF(0f, 0f, size.width, size.height), FILTER) }
}

/** The systems screen, and a system's games: the same desk for both. */
@Composable
internal fun DeskStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, go: (Int) -> Unit) {
    val ctx = LocalContext.current; val root = remember { ctx.getExternalFilesDir("media") }; val n = systems.size; val real = u.k == 1f
    val e = systems[v]; val inGames = if (real) Nav.screen == Screen.Games else Nav.sampleOpen && e.games.isNotEmpty()
    fun shelf(x: SystemEntry) = Shelf.of(x.def.id + x.def.folder, x.games, root) { x }
    fun at(x: SystemEntry) = (Nav.startOf(x) ?: 0).coerceIn(0, max(0, x.games.size - 1))
    // Which way the headlights come from: the way through the systems, the short way round.
    val last = remember { intArrayOf(v, 1) }
    if (last[0] != v) { val d = Math.floorMod(v - last[0], n); last[1] = if (d <= n / 2) 1 else -1; last[0] = v }
    val s = shelf(e); val next = remember(e, Pics.version) { listOf(1, -1, 2).map { systems[Math.floorMod(v + it, n)] }.distinct().filter { it !== e }.map { shelf(it) to at(it) } }
    val now = rememberUpdatedState(v)
    Box(Modifier.fillMaxSize().then(if (!touch) Modifier else Modifier.pointerInput(n) {
        var far = 0f; val step = u.px(150f)
        detectHorizontalDragGestures(onDragStart = { far = 0f }) { _, dx -> far -= dx; while (abs(far) > step) { val d = if (far > 0) 1 else -1; far -= d * step; go(Math.floorMod(now.value + d, n)) } }
    }.pointerInput(n) {
        detectTapGestures(onLongPress = { systems.getOrNull(now.value)?.let { CorePick.open(it.def) } }) { o ->
            val x = o.x / u.pxPerUnit; val y = o.y / u.pxPerUnit; val g = Desk.front?.third?.set?.glass
            if (y < 175f || g != null && x in g.left * 0.75f - 40f..g.right * 0.75f + 40f) Nav.open(now.value) else go(Math.floorMod(now.value + if (x > SCREEN_W / 2) 1 else -1, n))
        }
    })) {
        DeskScene(u, s, if (inGames) (if (real) Nav.game else Nav.sampleGame) else if (real && Nav.screen == Screen.Systems) at(e) else 0, e, inGames, artDir, next) { last[1] < 0 }
    }
}

/** A list of games over the desk. A system's own: the desk below shows them already, here are only the fingers and the corner. Recent, Faves: a desk of its own. */
@Composable
internal fun GameDesk(u: Units, games: List<Game>, entryOf: (Int) -> SystemEntry, focus: () -> Int, many: Boolean, fade: () -> Float) {
    val ctx = LocalContext.current; val root = remember { ctx.getExternalFilesDir("media") }; val n = games.size; if (n == 0) return
    val f = focus().coerceIn(0, n - 1); val real = u.k == 1f
    if (many) {
        val artDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "systems") } }
        DeskScene(u, Shelf.of("tab|${Nav.tab}", games, root, entryOf), f, entryOf(f), true, artDir, emptyList()) { false }
    }
    if (real) {
        fun go(i: Int) { if (many) Nav.tabAt = i else Nav.game = i }
        fun hit(x: Float, y: Float): Int? { val (s, g, r) = Desk.front ?: return null; var i: Int? = null; if (y * 4 / 3 < r.set.base) { val t = x * 4 / 3; val m = s.middle(g.at(), r.set); val o = (1f + BACK) * abs(t - m) - BACK * s.half(g.at(), r.set); val far = if (t > m) m + o else m - o; var own = false; s.places(g.at(), r.set) { q, l, w -> if (q == g.target.intValue && t in l..l + w) { i = q; own = true } else if (!own && far in l..l + w) i = q } }; return i }
        fun glass(x: Float, y: Float) = Desk.front?.third?.set?.glass?.contains(x * 4 / 3, y * 4 / 3) == true
        fun play() { if (fade() > 0.9f) Nav.onKey(ctx, android.view.KeyEvent.KEYCODE_BUTTON_A, 0) }
        val g = Desk.front?.second
        Box(Modifier.fillMaxSize().then(if (g == null || Nav.details) Modifier.pointerInput(Nav.details) { detectTapGestures { Nav.details = false } } else Modifier.glide(g, u, 130f, ::go,
            tap = { x, y -> val i = hit(x, y); if (glass(x, y) || i != null && i == g.target.intValue) play() else if (i != null) go(i) },
            hold = { x, y -> if (glass(x, y) || hit(x, y) == g.target.intValue) { Nav.scrollHeld = 0; Nav.details = true } })))
        JumpLetter(u, LocalLook.current.room.set.mid * 0.75f)
    }
    if (!many && !(Nav.details && real)) Corner(u, top = false, alpha = { fade() * (1f - clamp01(Desk.dive.floatValue * 4f)) }) { color, weight -> CornerText(u, "${entryOf(f).def.name}   ${f + 1} / $n", color, weight) }
}

/** Start-up: the room and the first system, ready before the screen is. */
internal suspend fun preloadDesk(ctx: Context, e: SystemEntry, artDir: File?, u: Units) {
    val room = Themes.look().room; val k = u.pxPerUnit * 0.75f; DeskArt.load(ctx, room, k)
    val s = Show("s|${e.def.id}|${Themes.sega}|${Pics.version}", e, null, null, null)
    Pics.make(screenId(s, room, k)) { read -> paintScreen(ctx, s, room, k, artDir, read) }
}

package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

// The 3D Boxes theme and game list: real cases (front, spine, back) standing on a floor of glass. Each face is painted once;
// a move only works out where its four corners go and draws it there, all on one canvas.

private const val EYE_X = 480f              // the point everything runs towards
private const val EYE_Y = 272f
private const val EYE = 1300f               // how far away the eye is
private const val FLOOR = 492f              // the cases stand here
private const val CASE_H = 330f             // a case is never higher or wider than this
private const val CASE_W = 350f
private const val SHARP = 1.12f             // faces are painted a little bigger: the one in front comes closer than 1:1
private const val BACK_ZOOM = 1.5f          // how much closer a case comes when it shows its back
private const val NEXT = 80f                // from one case at the side to the next

/** How thick the cases of a system are. */
private fun thick(id: String) = when (id) {
    "dos", "amiga", "ast", "atari800" -> 46f; "c64" -> 40f; "snes", "n64" -> 36f; "nes", "2600", "5200", "7800", "coleco", "vectrex" -> 34f
    "gb", "gbc", "gba", "model2", "mame", "fbneo" -> 30f; "pce" -> 22f; "pccd", "ps1", "dc", "gc", "wii" -> 20f; "mcd", "sat", "ngpc", "3do" -> 26f; "ds" -> 24f
    else -> 28f
}

/** One case: its faces (null = not painted yet) and its size in design units. [blank] = a plain back, under the written one while that fades in ([shown] 0..1). */
private class Case(val front: State<ImageBitmap?>, val side: State<ImageBitmap?>, val back: State<ImageBitmap?>?, val thick: Float, val k: Float, val blank: State<ImageBitmap?>? = null, val shown: State<Float>? = null) {
    val w get() = front.value?.let { it.width / k } ?: 240f
    val h get() = front.value?.let { it.height / k } ?: CASE_H
}

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Draws cases. One per canvas: nothing is made anew while it runs. */
private class CasePainter {
    private val m = Matrix()
    private val from = FloatArray(8); private val to = FloatArray(8)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shades = arrayOfNulls<LightingColorFilter>(65)
    private val floor = Paint().apply { shader = LinearGradient(0f, HORIZON, 0f, SCREEN_H, intArrayOf(0x14080C15, 0x8C080C15.toInt(), GLASS_FLOOR, GLASS_FLOOR), floatArrayOf(0f, 0.42f, 0.74f, 1f), Shader.TileMode.CLAMP) }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun light(b: Float): LightingColorFilter? {
        val i = (b.coerceIn(0f, 1f) * 64).roundToInt()
        if (i == 64) return null
        return shades[i] ?: LightingColorFilter((i * 255 / 64).let { (it shl 16) or (it shl 8) or it }, 0).also { shades[i] = it }
    }

    /** The glass over the reflections: clear at the back, solid towards you. */
    fun glass(c: android.graphics.Canvas) = c.drawRect(0f, HORIZON, SCREEN_W, SCREEN_H, floor)

    fun draw(c: android.graphics.Canvas, a: Case, x: Float, y: Float, z: Float, turn: Float, light: Float, sideLight: Float, mirror: Boolean) {
        val r = Math.toRadians(turn.toDouble()); val cos = cos(r).toFloat(); val sin = sin(r).toFloat()
        val w = a.w / 2; val t = a.thick / 2; val h = a.h
        // Corners from the top left, clockwise, seen from outside: (x, z) of the left and the right edge.
        face(c, a.front.value, x, y, z, cos, sin, -w, t, w, t, h, light, mirror)
        face(c, a.side.value, x, y, z, cos, sin, -w, -t, -w, t, h, sideLight, mirror)
        face(c, a.side.value, x, y, z, cos, sin, w, t, w, -t, h, sideLight, mirror)
        val written = a.back?.value; val shown = if (written == null) 0f else a.shown?.value ?: 1f
        if (shown < 1f) face(c, a.blank?.value ?: a.side.value, x, y, z, cos, sin, w, -t, -w, -t, h, light, mirror)
        face(c, written, x, y, z, cos, sin, w, -t, -w, -t, h, light, mirror, shown)
    }

    private fun face(c: android.graphics.Canvas, b: ImageBitmap?, x: Float, y: Float, z: Float, cos: Float, sin: Float, lx: Float, lz: Float, rx: Float, rz: Float, h: Float, light: Float, mirror: Boolean, alpha: Float = 1f) {
        if (b == null || alpha <= 0f) return
        val x1 = x + lx * cos + lz * sin; val k1 = EYE / (EYE - (z - lx * sin + lz * cos))
        val x2 = x + rx * cos + rz * sin; val k2 = EYE / (EYE - (z - rx * sin + rz * cos))
        val sx1 = EYE_X + x1 * k1; val sx2 = EYE_X + x2 * k2
        if (sx2 - sx1 < 0.3f || sx2 < -20f || sx1 > SCREEN_W + 20f) return          // turned away, or beside the screen
        val top = (if (mirror) y + h else y - h) - EYE_Y; val low = y - EYE_Y
        to[0] = sx1; to[1] = EYE_Y + top * k1; to[2] = sx2; to[3] = EYE_Y + top * k2
        to[4] = sx2; to[5] = EYE_Y + low * k2; to[6] = sx1; to[7] = EYE_Y + low * k1
        val bw = b.width.toFloat(); val bh = b.height.toFloat()
        from[2] = bw; from[4] = bw; from[5] = bh; from[7] = bh
        if (!m.setPolyToPoly(from, 0, to, 0, 4)) return
        paint.colorFilter = light(light); paint.alpha = (alpha * 255).roundToInt()
        c.save(); c.concat(m); c.drawBitmap(b.asAndroidBitmap(), 0f, 0f, paint); c.restore()
    }

    /** On backgrounds without glass: a soft dark spot where the case stands. */
    fun shadow(c: android.graphics.Canvas, a: Case, x: Float, z: Float) {
        val k = EYE / (EYE - z); val cx = EYE_X + x * k; val cy = EYE_Y + (FLOOR - EYE_Y) * k; val w = a.w * 0.62f * k
        c.save(); c.translate(cx, cy + 4f); c.scale(w, 20f)
        shadow.shader = spot; c.drawCircle(0f, 0f, 1f, shadow); c.restore()
    }
    private val spot = android.graphics.RadialGradient(0f, 0f, 1f, intArrayOf(0xB005070B.toInt(), 0x7005070B, 0x0005070B), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
}

internal const val HORIZON = 442f                               // where the glass floor begins
internal const val GLASS_FLOOR = 0xFF080C15.toInt()             // the floor close to you

/** The case in front, turned by hand (up / down held, or a finger), and turned round to its back. */
private class Turning(start: Int) {
    val spin = Animatable(0f, 0.05f); val spun = mutableIntStateOf(start)
    /** The cases that show their back, or are on the way there or back: each turns by itself (with one turn for all, a quick X on the next game made both jump). */
    val flips = mutableStateMapOf<Int, Animatable<Float, AnimationVector1D>>()
    fun flip(i: Int) = if (flips.isEmpty()) 0f else flips[i]?.value ?: 0f
    /** How much room the turned ones take together. */
    fun all(): Float { if (flips.isEmpty()) return 0f; var left = 1f; for (a in flips.values) left *= 1f - a.value; return 1f - left }
}

@Composable
private fun CaseRow(u: Units, g: Glider, touch: Boolean, details: Boolean, into: () -> Float, open: () -> Float, go: (Int) -> Unit,
                    tap: (Float, Float) -> Boolean, choose: () -> Unit, hold: () -> Unit, case: @Composable (Int) -> Case) {
    val look = LocalLook.current
    val scope = rememberCoroutineScope()
    val t = g.target.intValue
    val turning = remember(g) { Turning(t) }
    val moving = if (look.motion == Motion.None) snap<Float>() else spring(dampingRatio = 0.86f, stiffness = 90f)
    LaunchedEffect(g, details, t) { if (details && t !in turning.flips) turning.flips[t] = Animatable(0f, 0.0005f) }
    for (i in turning.flips.keys.toList()) key(i) {
        val round = details && i == t
        LaunchedEffect(g, round) { turning.flips[i]?.animateTo(if (round) 1f else 0f, moving); if (!round) turning.flips.remove(i) }
    }
    // Up / down held: it turns; let go: it swings back to where it was.
    val held = if (touch) Nav.scrollHeld else 0
    LaunchedEffect(g, held, t) {
        if (held == 0) { if (turning.spin.value != 0f) back(turning); return@LaunchedEffect }
        if (turning.spun.intValue != t) { turning.spin.snapTo(0f); turning.spun.intValue = t }
        var last = withFrameNanos { it }; var speed = 0f
        while (true) withFrameNanos { it }.let { now ->
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            speed = minOf(speed + 700f * dt, 190f)
            turning.spin.snapTo(turning.spin.value + held * speed * dt)
        }
    }
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val low = minOf(base, t) - 5; val high = maxOf(base + 1, t) + 5
    val cases = HashMap<Int, Case>()
    for (i in low.coerceAtLeast(base - 6)..high.coerceAtMost(base + 7)) if (g.real(i)) key(i) { cases[i] = case(i) }
    val now = rememberUpdatedState(cases as Map<Int, Case>)
    val glass = look.back == Back.Glass
    val showing = rememberUpdatedState(details)

    /** Where case [i] stands when the row is at [p]: x, z, turn, light. */
    fun place(i: Int, p: Float, out: FloatArray) {
        val all = now.value; val a = all[i] ?: return
        val f0 = floor(p).toInt(); val cw = mix(all[f0]?.w ?: 240f, all[f0 + 1]?.w ?: all[f0]?.w ?: 240f, p - f0)
        val d = i - p; val ad = abs(d); val s = sign(d); val e = ease(ad.coerceAtMost(1f)); val c = 1f - e
        val flip = turning.all(); val mine = turning.flip(i)
        val turn = if (turning.spun.intValue == i) turning.spin.value else 0f; val o = into()
        out[0] = s * (e * (cw / 2 + a.w * 0.25f + 56f) + (ad - 1f).coerceAtLeast(0f) * NEXT) * mix(0.55f, 1f, open()) + s * e * (flip * 120f + o * 160f)
        out[1] = c * (60f + o * 330f) * (1f - mine) + mine * (EYE - EYE / BACK_ZOOM) - e * 70f - flip * e * 60f
        out[2] = -s * e * 60f + c * 27f + turn + mine * 171f
        out[3] = 1f - (e * 0.2f + (ad - 1f).coerceAtLeast(0f) * 0.1f).coerceAtMost(0.62f) - (flip - mine) * 0.3f
        out[4] = mine
    }

    @Composable
    fun Cases(at: () -> Float) {
        val painter = remember { CasePainter() }
        val order = remember { ArrayList<Int>() }; val o = remember { FloatArray(5) }
        Canvas(Modifier.fillMaxSize()) {
            val p = at(); val all = now.value
            order.clear(); for (i in all.keys) if (abs(i - p) < 5.6f) order.add(i)
            order.sortByDescending { abs(it - p) }
            val c = drawContext.canvas.nativeCanvas
            c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
            if (glass) {
                for (i in order) { place(i, p, o); if (o[4] < 0.98f) { val l = 0.42f * (1f - o[4]); painter.draw(c, all.getValue(i), o[0], FLOOR + 2f, o[1] * (1f - o[4]), o[2], o[3] * l, (o[3] * 0.3f + 0.7f) * l, true) } }
                painter.glass(c)
            } else for (i in order) { place(i, p, o); if (o[4] < 0.5f) painter.shadow(c, all.getValue(i), o[0], o[1]) }
            for (i in order) {
                val a = all.getValue(i); place(i, p, o)
                painter.draw(c, a, o[0], mix(FLOOR, 306f + a.h / 2, o[4]), o[1], o[2], o[3], o[3] * 0.7f + 0.3f, false)
            }
            c.restore()
        }
    }

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier.glide(g, u, 150f, go,
        tap = { x, y ->
            if (!showing.value && tap(x, y)) return@glide
            val out = FloatArray(5); val p = g.at(); val v = g.target.intValue
            if (showing.value) { Nav.details = false; return@glide }
            // The one in front is tried first, then outwards.
            for (i in now.value.keys.sortedBy { abs(it - p) }) {
                place(i, p, out); val a = now.value.getValue(i); val k = EYE / (EYE - out[1])
                val half = if (i == v) a.w / 2 + 12f else a.w * 0.25f + a.thick * 0.5f
                if (abs(x - EYE_X - out[0] * k) < half * k && y < 517f && y > EYE_Y + (FLOOR - a.h - EYE_Y) * k - 8f) { if (i == v) choose() else go(g.wrap(i)); return@glide }
            }
        },
        hold = { x, y -> if (!showing.value && abs(x - EYE_X) < 170f && y in 142f..517f) hold() },
        canTurn = { x, y -> (abs(x - EYE_X) < 140f && y in 142f..517f || showing.value).also { if (it) { val v = g.target.intValue; scope.launch { if (turning.spun.intValue != v) turning.spin.snapTo(0f); turning.spun.intValue = v } } } },
        turn = { dx -> scope.launch { if (dx != null) turning.spin.snapTo(turning.spin.value + dx * 0.7f) else back(turning) } },
    ))) {
        if (look.motion == Motion.Fade) {
            val ahead = if (g.dir.intValue > 0) base + 1 else base
            for (p in 0..1) key(p) {
                val c = remember(g) { derivedStateOf { floor(g.at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
                Box(Modifier.fillMaxSize().zIndex(if (c.value == ahead) 0.2f else 0.1f).graphicsLayer { alpha = crossfade(c.value - g.at(), g.dir.intValue) * (1f - into()) }) { Cases { c.value.toFloat() } }
            }
        } else Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - ease(into().coerceIn(0f, 1f)) }) { Cases(g.at) }
    }
}

/** Back to the nearest side it can show at rest, the short way. */
private suspend fun back(t: Turning) {
    val full = (t.spin.value / 360f).roundToInt() * 360f
    t.spin.animateTo(full, spring(dampingRatio = 0.62f, stiffness = 70f))
    t.spin.snapTo(0f)
}

// ---------------------------------------------------------------- the systems

@Composable
internal fun BoxesStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val n = systems.size
    val g = rememberGlider(n, n, v, n > 10, look, 0.2f)
    val into: () -> Float = { if (look.full) zoom() else 0f }
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val spread = remember { Animatable(if (look.full) 0f else 1f) }
    LaunchedEffect(Unit) { spread.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 60f)) }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Backs(u, systems, g.target.intValue, base, artDir, false, { g.dir.intValue }, g.at)
        CaseRow(u, g, touch, false, into, { spread.value }, go, tap = { x, y ->
            val side = if (y < 520f) 0 else if (x < 290f) -1 else if (x > 670f) 1 else 0
            if (side != 0 && look.arrows == Arrows.On) { go(if (g.loop) g.wrap(g.target.intValue + side) else (g.target.intValue + side).coerceIn(0, n - 1)); true } else false
        }, choose = { Nav.open(g.wrap(g.target.intValue)) }, hold = { CorePick.open(systems[g.wrap(g.target.intValue)].def) }) { i ->
            systemCase(u, systems[g.wrap(i)], artDir, i == g.target.intValue)
        }
        Titles(u, systems, base, artDir, look.full, into, g.at, y = 528f, count = false)
    }
}

@Composable
private fun systemCase(u: Units, e: SystemEntry, artDir: File?, front: Boolean): Case {
    val ctx = LocalContext.current
    val k = u.pxPerUnit / u.fine * SHARP
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val pic = rememberMade(systemId(e, file, k)) { read -> paintSystem(e, file, k, read) }
    val side = rememberMade("sside|$k|${e.def.id}|${file?.path}") { read -> paintSide(ctx, file?.let { read(it, 64, 64) }, "", e.def.name, 40f, CASE_H, k) }
    val back = rememberMade("sback|$k|${e.def.id}|${file?.path}") { read ->
        val machine = Pics.find(artDir?.parentFile?.let { File(it, "hardware") }, e.def.id)
        paintBack(ctx, file?.let { read(it, 64, 64) }, machine?.let { read(it, (200 * k).toInt(), (150 * k).toInt()) }, true, e.def.name, e.def.year.toString(), 0, "", 252f, CASE_H, k)
    }
    if (front && !Startup.reported && pic.value != null) {
        val act = ctx as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    return remember(pic, side, back, k) { Case(pic, side, back, 40f, k) }
}

private fun systemId(e: SystemEntry, file: File?, k: Float) = "sbox|$k|${e.def.id}|${file?.path}"

/** Start-up: the first case, ready before the screen is. */
internal suspend fun preloadBox(e: SystemEntry, file: File?, u: Units) { val k = u.pxPerUnit * SHARP; Pics.make(systemId(e, file, k)) { read -> paintSystem(e, file, k, read) } }

/** The upright part of a system's picture that holds its subject (ours stand in the left three quarters). */
private fun paintSystem(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val own = file?.path?.contains("/mine/") == true; val frame = framing(e.def.id, own)
    val src = file?.let { read(it, (CASE_H * 4 / 3 * k * frame.first).toInt(), (CASE_H * k * frame.first).toInt()) }
    val part = src?.let {
        val whole = Scene.window(it, 400, 300, frame); val w = (whole.height() * 252f / CASE_H).roundToInt()
        val x = (whole.left + whole.width() * (PicSpot.of(file)?.x ?: 0.40f) - w / 2f).roundToInt().coerceIn(whole.left, whole.right - w)
        Rect(x, whole.top, x + w, whole.bottom)
    }
    return paintFront(src, part, e.def.name, 252f, CASE_H, k)
}

// ---------------------------------------------------------------- the games

@Composable
internal fun GameBoxes(u: Units, games: List<Game>, entryOf: (Int) -> SystemEntry, f: Int, touch: Boolean, faves: Boolean, root: File?, files: (Int) -> GameFiles, open: () -> Float) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val n = games.size
    val g = rememberGlider(games, n, f, n > 10, look, 0.2f)
    CaseRow(u, g, touch, touch && Nav.details, { 0f }, open, { if (faves) Nav.tabAt = it else Nav.game = it }, tap = { _, _ -> false },
        choose = { if (open() > 0.9f) Nav.onKey(ctx, KeyEvent.KEYCODE_BUTTON_A, 0) }, hold = { Nav.scrollHeld = 0; Nav.details = true }) { i ->
        val at = g.wrap(i)
        gameCase(u, games[at], entryOf(at), files(at), root, abs(i - g.target.intValue))
    }
}

@Composable
private fun gameCase(u: Units, g: Game, e: SystemEntry, f: GameFiles, root: File?, /** 0 = the one in front */ away: Int): Case {
    val ctx = LocalContext.current
    val k = u.pxPerUnit / u.fine * SHARP
    val t = thick(e.def.id)
    val size = remember(f.cover?.path, Pics.version) { arrayOf(caseSize(f.cover)) }[0]
    val front = rememberMade("gbox|$k|${f.cover?.path ?: g.name}") { read ->
        val src = f.cover?.let { read(it, (size.first * k).roundToInt(), (size.second * k).roundToInt()) }
        paintFront(src, null, g.name, size.first, size.second, k)
    }
    val side = rememberMade("gside|$k|$t|${f.cover?.path ?: ""}|${g.name}") { read -> paintSide(ctx, f.cover?.let { read(it, (size.first * k).roundToInt(), (size.second * k).roundToInt()) }, e.def.short, g.name, t, size.second, k) }
    // The back is only painted for the game you stop at (bigger: it comes closer) and then for the ones beside it, and kept while the case
    // is near. If you are quicker than that the back shows its colour first and the writing fades in (it used to pop in all at once).
    val rested = remember { mutableStateOf(false) }
    LaunchedEffect(away, Nav.details) { if (away == 0) { if (!Nav.details) delay(350); rested.value = true } else if (away == 1) { delay(700); rested.value = true } }
    val bk = k * BACK_ZOOM / SHARP
    val blank = rememberMade("gblank|${f.cover?.path ?: g.name}") { read -> paintBlank(f.cover?.let { read(it, 64, 64) }) }
    val id = "gback3d|$bk|${g.path}|${g.name}"
    val written = produceState(Pics.made(id), rested.value, id, Pics.version) {
        value = if (!rested.value) Pics.made(id) else Pics.make(id) { read ->
            val i = infoOf(root, e, g)
            paintBack(ctx, f.cover?.let { read(it, (size.first * k).roundToInt(), (size.second * k).roundToInt()) }, f.back?.let { read(it, (size.first * bk).toInt(), (120 * bk).toInt()) }, false, g.name,
                facts(i, null).ifEmpty { e.def.name }, ((i?.rating ?: 0f) / 4f).roundToInt(), i?.description?.replace(Regex("\\s+"), " ") ?: "", size.first, size.second, bk)
        }
    }
    val shown = animateFloatAsState(if (written.value != null) 1f else 0f, tween(260), label = "back")
    return remember(front, side, written, blank, shown, t, k) { Case(front, side, written, t, k, blank, shown) }
}

/** A back with only its colour: shown until the written one is painted. */
private fun paintBlank(src: Bitmap?): Bitmap {
    val col = mainColour(src); val calm = minOf(1f, 105f / (col[0] * 0.3f + col[1] * 0.59f + col[2] * 0.11f).coerceAtLeast(1f))
    val out = Bitmap.createBitmap(24, 32, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 24f * 0.4f, 32f, shade(col, 0.72f * calm), shade(col, 0.36f * calm), Shader.TileMode.CLAMP) })
    return out
}

/** Width and height of a game's case: as big as fits, in the shape of its cover. */
private fun caseSize(cover: File?): Pair<Float, Float> {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; cover?.let { BitmapFactory.decodeFile(it.path, o) }
    if (o.outWidth <= 0 || o.outHeight <= 0) return 240f to CASE_H
    val s = minOf(CASE_H / o.outHeight, CASE_W / o.outWidth)
    return o.outWidth * s to o.outHeight * s
}

// ---------------------------------------------------------------- painting the faces

private fun font(ctx: android.content.Context, id: Int): Typeface = runCatching { ctx.resources.getFont(id) }.getOrDefault(Typeface.DEFAULT_BOLD)

/** The colour a picture is remembered by: colourful spots count most. */
private fun mainColour(src: Bitmap?): FloatArray {
    if (src == null) return floatArrayOf(52f, 74f, 112f)
    val s = Bitmap.createScaledBitmap(src, 16, 16, true); val px = IntArray(256); s.getPixels(px, 0, 16, 0, 0, 16, 16)
    val sum = FloatArray(3); var all = 0f
    for (p in px) {
        val r = (p shr 16 and 255).toFloat(); val g = (p shr 8 and 255).toFloat(); val b = (p and 255).toFloat()
        val hi = maxOf(r, g, b); val lo = minOf(r, g, b); val w = ((hi - lo) / 255f).let { it * it } + 0.002f
        sum[0] += r * w; sum[1] += g * w; sum[2] += b * w; all += w
    }
    return FloatArray(3) { sum[it] / all }
}
private fun shade(c: FloatArray, k: Float) = (255 shl 24) or ((c[0] * k).toInt().coerceIn(0, 255) shl 16) or ((c[1] * k).toInt().coerceIn(0, 255) shl 8) or (c[2] * k).toInt().coerceIn(0, 255)

private fun gloss(c: android.graphics.Canvas, w: Float, h: Float, k: Float) {
    c.drawRect(0f, 0f, w, h, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, w, w * 0.27f, intArrayOf(0x42FFFFFF, 0x0AFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x17FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.22f, 0.40f, 0.70f, 0.84f, 1f), Shader.TileMode.CLAMP) })
    c.drawRect(k / 2, k / 2, w - k / 2, h - k / 2, Paint().apply { style = Paint.Style.STROKE; strokeWidth = k; color = 0x30FFFFFF })
}

private fun paintFront(src: Bitmap?, part: Rect?, name: String, w: Float, h: Float, k: Float): Bitmap {
    val out = Bitmap.createBitmap((w * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    val all = RectF(0f, 0f, out.width.toFloat(), out.height.toFloat())
    if (src != null) { c.drawColor(0xFF10141C.toInt()); c.drawBitmap(src, part, all, Paint(Paint.FILTER_BITMAP_FLAG)) }
    else {
        c.drawRect(all, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, all.bottom, 0xFF263650.toInt(), 0xFF141B28.toInt(), Shader.TileMode.CLAMP) })
        val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); textSize = minOf(w, h) * 0.12f * k; typeface = Typeface.DEFAULT_BOLD }
        val l = StaticLayout.Builder.obtain(name, 0, name.length, t, (all.right * 0.84f).toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build()
        c.save(); c.translate(all.right * 0.08f, (all.bottom - l.height) / 2f); l.draw(c); c.restore()
    }
    gloss(c, all.right, all.bottom, k)
    return out
}

/** The spine: the cover's colour, the system on top, the title running down. */
private fun paintSide(ctx: android.content.Context, src: Bitmap?, system: String, name: String, t: Float, h: Float, k: Float): Bitmap {
    val out = Bitmap.createBitmap((t * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    val w = out.width.toFloat(); val hh = out.height.toFloat(); val col = mainColour(src)
    c.drawRect(0f, 0f, w, hh, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(shade(col, 0.42f), shade(col, 0.66f), shade(col, 0.42f)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP) })
    val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); typeface = font(ctx, R.font.selawik_bold); textAlign = Paint.Align.CENTER }
    var top = 14f * k
    if (system.isNotEmpty()) {
        c.drawRect(0f, 0f, w, 26f * k, Paint().apply { color = 0x78000000 })
        p.textSize = 11f * k; val tw = p.measureText(system); if (tw > w * 0.88f) p.textSize *= w * 0.88f / tw
        c.drawText(system, w / 2, 13f * k + p.textSize * 0.35f, p); top = 38f * k
    }
    p.typeface = font(ctx, R.font.selawik_semibold); p.textAlign = Paint.Align.LEFT; p.textSize = minOf(t * 0.60f, 21f) * k
    val room = hh - top - 12f * k
    while (p.measureText(name) > room && p.textSize > 12f * k) p.textSize -= 0.5f * k
    val s = TextUtils.ellipsize(name, p, room, TextUtils.TruncateAt.END).toString()
    c.save(); c.translate(w / 2 - p.textSize * 0.34f, top); c.rotate(90f); c.drawText(s, 0f, 0f, p); c.restore()
    c.drawRect(k / 2, k / 2, w - k / 2, hh - k / 2, Paint().apply { style = Paint.Style.STROKE; strokeWidth = k; color = 0x24FFFFFF })
    return out
}

/** The back: name, facts, a picture and the story, on the cover's colour. [whole] = show all of the picture (a machine), don't crop it. */
private fun paintBack(ctx: android.content.Context, src: Bitmap?, pic: Bitmap?, whole: Boolean, name: String, facts: String, stars: Int, story: String, w: Float, h: Float, k: Float): Bitmap {
    val out = Bitmap.createBitmap((w * k).roundToInt().coerceAtLeast(1), (h * k).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    val pw = out.width.toFloat(); val ph = out.height.toFloat(); val col = mainColour(src); val m = 15f * k; val room = (pw - 2 * m).toInt()
    // Never so light that white writing gets hard to read.
    val calm = minOf(1f, 105f / (col[0] * 0.3f + col[1] * 0.59f + col[2] * 0.11f).coerceAtLeast(1f))
    c.drawRect(0f, 0f, pw, ph, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, pw * 0.4f, ph, shade(col, 0.72f * calm), shade(col, 0.36f * calm), Shader.TileMode.CLAMP) })
    fun text(s: String, size: Float, id: Int, colour: Int, lines: Int, gap: Float = 1f): StaticLayout {
        val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = colour; textSize = size * k; typeface = font(ctx, id) }
        return StaticLayout.Builder.obtain(s, 0, s.length, t, room).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0f, gap).setIncludePad(false).build()
    }
    var y = m
    fun put(l: StaticLayout, after: Float) { c.save(); c.translate(m, y); l.draw(c); c.restore(); y += l.height + after * k }
    put(text(name, if (name.length > 34) 15f else 18f, R.font.selawik_bold, 0xFFFFFFFF.toInt(), 2), 4f)
    put(text(facts, 11.5f, R.font.selawik_semibold, 0xFFD9E3F2.toInt(), 1), 3f)
    if (stars > 0) {
        val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f * k; color = 0xFFFFFFFF.toInt() }
        c.drawText("★".repeat(stars.coerceAtMost(5)), m, y + 11f * k, t); val x = m + t.measureText("★".repeat(stars.coerceAtMost(5)))
        t.color = 0x55FFFFFF; c.drawText("★".repeat((5 - stars).coerceAtLeast(0)), x, y + 11f * k, t); y += 17f * k
    }
    y += 4f * k
    if (pic != null) {
        val box = RectF(m, y, pw - m, y + (if (whole) h * 0.52f else if (w > 300f) 92f else 78f) * k)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (whole) { val s = minOf(box.width() / pic.width, box.height() / pic.height); val bw = pic.width * s / 2; val bh = pic.height * s / 2; c.drawBitmap(pic, null, RectF(box.centerX() - bw, box.centerY() - bh, box.centerX() + bw, box.centerY() + bh), p) }
        else {
            val s = maxOf(box.width() / pic.width, box.height() / pic.height); val cw = box.width() / s; val ch = box.height() / s
            p.shader = android.graphics.BitmapShader(pic, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(RectF((pic.width - cw) / 2, (pic.height - ch) * 0.4f, (pic.width + cw) / 2, (pic.height - ch) * 0.4f + ch), box, Matrix.ScaleToFit.FILL) }) }
            c.drawRoundRect(box, 4f * k, 4f * k, p)
        }
        y = box.bottom + 9f * k
    }
    if (story.isNotEmpty()) {
        val line = 13.2f * 1.32f * k; val lines = ((ph - m * 0.8f - y) / line).toInt()
        if (lines > 0) put(text(story, 13.2f, R.font.selawik_regular, 0xFFF1F5FB.toInt(), lines, 1.02f), 0f)
    }
    c.drawRect(k / 2, k / 2, pw - k / 2, ph - k / 2, Paint().apply { style = Paint.Style.STROKE; strokeWidth = k; color = 0x30FFFFFF })
    return out
}

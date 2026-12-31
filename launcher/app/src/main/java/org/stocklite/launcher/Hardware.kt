package org.stocklite.launcher

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

// The Hardware theme: the systems' names on the left, the machine itself on the right. And the moving Blue ribbon background.

/** Hardware: how the names on the left are lined up. */
enum class Side(val label: String, val line: String) {
    Curved("Curved", "The names follow a round line, like the numbers on a clock. The chosen one comes closest to its machine."),
    Straight("Straight", "The names stand straight under each other."),
}

private const val CY = 345f                // the chosen system, left and right
private const val MACHINE_X = 705f         // middle of the machine
private const val MACHINE_W = 470f         // a machine is never wider or higher than this
private const val MACHINE_H = 480f
private const val PAD = 44f                // room around a machine for its shadow
private const val ROW_BIG = 40f            // text size of the chosen name
private const val ROW_SMALL = 0.64f        // the others, compared with it
private const val ROW_DRAG = 62f           // finger: this far = one system

private fun around(x: Float, n: Int): Float { val h = n / 2f; return x - n * floor((x + h) / n) }
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Middle of the name [d] rows from the chosen one. */
private fun rowY(d: Float): Float { val a = abs(d); return CY + sign(d) * (if (a < 1f) 80f * a else 80f + (a - 1f) * 55f) }
private fun rowX(d: Float, curved: Boolean) = if (curved) 106f - 10.5f * minOf(d * d, 16f) else 62f

@Composable
internal fun HardwareStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val n = systems.size
    val round = n > 2        // two names: a list with ends, else the other one could be above and below at once
    val curved = look.side == Side.Curved
    val scope = rememberCoroutineScope()
    // Virtual position, as in Orbit and Rail: the list has no end.
    val target = remember(n) { mutableIntStateOf(v) }
    val dir = remember { mutableIntStateOf(1) }
    val pos = remember(n) { Animatable(v.toFloat(), 0.0005f) }
    val drag = remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    if (Math.floorMod(target.intValue, n) != v) {
        val dl = if (round) around((v - Math.floorMod(target.intValue, n)).toFloat(), n).roundToInt() else v - Math.floorMod(target.intValue, n)
        dir.intValue = if (dl > 0) 1 else -1
        target.intValue += dl
    }
    val t = target.intValue
    LaunchedEffect(n, t) { if (!dragging) pos.animateTo(t.toFloat(), look.systemMove) }
    val still = look.motion == Motion.None
    val at: () -> Float = remember(still, pos) { { (pos.value + drag.floatValue).let { if (still) it.roundToInt().toFloat() else it } } }
    val base by remember(at) { derivedStateOf { floor(at()).toInt() } }
    val into: () -> Float = { if (look.full) zoom() else 0f }
    val now = rememberUpdatedState(t)
    val move = look.systemMove

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier
        .pointerInput(n, look) {
            if (n == 1) return@pointerInput
            val vt = VelocityTracker(); val step = u.px(ROW_DRAG)
            fun place(i: Int) = if (round) i else i.coerceIn(0, n - 1)
            fun settle(to: Int) { val end = place(to); scope.launch { pos.snapTo(pos.value + drag.floatValue); drag.floatValue = 0f; dragging = false; go(Math.floorMod(end, n)); pos.animateTo(end.toFloat(), move) } }
            detectVerticalDragGestures(
                onDragStart = { vt.resetTracking(); dragging = true; scope.launch { pos.stop() } },
                onVerticalDrag = { change, dy ->
                    vt.addPosition(change.uptimeMillis, change.position)
                    if (dy != 0f) dir.intValue = if (dy < 0f) 1 else -1
                    val y = pos.value + drag.floatValue
                    drag.floatValue -= dy / step * (if (!round && (y < 0f || y > n - 1f)) 0.3f else 1f)
                    go(Math.floorMod(place(at().roundToInt()), n))
                },
                onDragEnd = { settle((pos.value + drag.floatValue - vt.calculateVelocity().y / step * 0.12f).roundToInt()) },
                onDragCancel = { settle(now.value) },
            )
        }
        .pointerInput(n, look) {
            // Tap: the chosen name or the machine opens it, another name comes to the middle.
            detectTapGestures(onLongPress = { systems.getOrNull(Math.floorMod(now.value, n))?.let { CorePick.open(it.def) } }) { o ->
                val x = o.x / u.pxPerUnit; val y = o.y / u.pxPerUnit
                val k = if (x > 460f) 0 else (-4..4).minByOrNull { abs(rowY(it.toFloat()) - y) } ?: 0
                if (k == 0) Nav.open(Math.floorMod(now.value, n)) else if (round || now.value + k in 0 until n) go(Math.floorMod(now.value + k, n))
            }
        })) {
        Backs(u, systems, t, base, artDir, false, { dir.intValue }, at)
        // A soft light behind the machine: black ones stay clear of a dark background. The left side gets calmer for the names.
        Box(Modifier.fillMaxSize().background(remember(u) { Brush.radialGradient(0f to Color(0x6694B4DC), 0.45f to Color(0x335E7FAE), 1f to Color(0x00405A80), center = Offset(u.px(MACHINE_X), u.px(CY + 10f)), radius = u.px(370f)) }))
        if (look.back == Back.Sharp || look.back == Back.Blur) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0x99111419), 0.32f to Color(0x59111419), 0.55f to Color(0x00111419))))

        // The machines: they swing past behind the names like on a big wheel.
        val ahead = if (dir.intValue > 0) base + 1 else base
        for (i in listOf(base - 1, base, base + 1, base + 2, t - 1, t, t + 1).distinct()) key(i) {
            Machine(u, systems[Math.floorMod(i, n)], artDir, i == t, i == ahead, look.full, into) { i - at() }
        }
        val logoDir = remember(artDir) { artDir?.parentFile?.let { File(it, "logos") } }
        val gone: () -> Float = { (1f - 1.8f * into()).coerceIn(0f, 1f) }
        RowBox(u, curved, gone)
        if (look.motion == Motion.Fade) {
            for (p in 0..1) key(p) {
                val c = remember(at) { derivedStateOf { floor(at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
                Box(Modifier.fillMaxSize().graphicsLayer { val a = (1f - abs(c.value - at())).coerceIn(0f, 1f); alpha = ease(a) }) { Rows(u, systems, logoDir, curved, { 0f }) { c.value.toFloat() } }
            }
        } else Rows(u, systems, logoDir, curved, into, at)
    }
}

// ---------------------------------------------------------------- the names

/** Fill and edge of the corner design in use (see Corner). */
internal fun fillOf(c: Corners) = when (c) { Corners.Clear -> Color(0x2BFFFFFF); Corners.Light -> Color(0xE0F3F6FA); Corners.Dark -> Color(0xA6101217); Corners.Tab -> C.bar; Corners.Dots -> Color(0xB3101217); Corners.NoBox -> null }
internal fun edgeOf(c: Corners) = when (c) { Corners.Clear -> Color(0x40FFFFFF); Corners.Dark -> Color(0x1FFFFFFF); else -> null }

/** The place the chosen name glides into. It never moves. */
@Composable
private fun RowBox(u: Units, curved: Boolean, gone: () -> Float) {
    val c = LocalLook.current.corners
    val shape = RoundedCornerShape(u.dp(24f))
    val fill = fillOf(c) ?: return
    Box(Modifier.offset(u.dp(rowX(0f, curved) - 26f), u.dp(CY - 50f)).size(u.dp(374f), u.dp(100f)).graphicsLayer { alpha = gone() }
        .background(fill, shape).then(edgeOf(c)?.let { Modifier.border(u.dp(1f), it, shape) } ?: Modifier))
}

@Composable
private fun Rows(u: Units, systems: List<SystemEntry>, logoDir: File?, curved: Boolean, into: () -> Float, at: () -> Float) {
    val n = systems.size
    Box(Modifier.fillMaxSize()) {
        // Every name is there all the time and only moves: nothing has to be built while the list runs.
        for (i in 0 until n) key(systems[i].def.folder) { Row(u, systems[i], if (n > 2) n else 99, logoDir, curved, into) { if (n > 2) around(i - at(), n) else i - at() } }
    }
}

@Composable
private fun Row(u: Units, e: SystemEntry, n: Int, logoDir: File?, curved: Boolean, into: () -> Float, d: () -> Float) {
    val look = LocalLook.current
    val light = look.corners == Corners.Light
    val file = if (look.names == Names.Logo) remember(e.def.id, Pics.version) { Pics.find(logoDir, e.def.id) } else null
    val near by remember(d) { derivedStateOf { abs(d()) < 5.5f } }
    val logo = if (file != null && near) rememberLogo(u, file, left = true).value else null
    val logoSize = file != null
    val size = if (logoSize) ROW_BIG else if (e.def.name.length <= 15) ROW_BIG else (ROW_BIG * 15 / e.def.name.length).coerceAtLeast(27f)
    Box(Modifier.offset(y = u.dp(-50f)).size(u.dp(350f), u.dp(100f)).graphicsLayer {
        val dd = d(); val a = abs(dd)
        if (a > 3.9f) { alpha = 0f; return@graphicsLayer }
        val c = ease((1f - a).coerceAtLeast(0f)); val s = mix(ROW_SMALL * ROW_BIG / size, 1f, c); val o = into()
        transformOrigin = TransformOrigin(0f, 0.5f)
        scaleX = s; scaleY = s
        translationX = u.px(rowX(dd, curved) - 190f * o); translationY = u.px(rowY(dd))
        if (curved) rotationZ = dd * 3.2f
        val fade = if (a < 1f) mix(0.74f, 1f, 1f - a) else (0.74f - 0.2f * (a - 1f)) * ((3.9f - a) / 0.9f).coerceIn(0f, 1f)
        alpha = fade * ((n / 2f - a) * 2f).coerceIn(0f, 1f) * (1f - 1.6f * o).coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        // Over a light box the chosen name turns dark; everywhere else names are white.
        for (dark in if (light) listOf(false, true) else listOf(false)) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                val c = ((1f - abs(d())) * 2f - 0.6f).coerceIn(0f, 1f)
                translationY = -u.px(14f) * ease((1f - abs(d())).coerceAtLeast(0f))
                alpha = if (!light) 1f else if (dark) c else 1f - c
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }, contentAlignment = Alignment.CenterStart) {
                val ink = if (dark) C.bar else Color.White
                if (file != null) logo?.let { Image(it, null, Modifier.size(u.dp(NAME_W * 0.92f), u.dp(NAME_H * 0.74f)), alignment = Alignment.CenterStart, contentScale = ContentScale.Fit, colorFilter = if (dark) ColorFilter.tint(ink) else null) }
                else BasicText(e.def.name, style = style(u, size, FontWeight.SemiBold, ink, shadow = look.corners == Corners.NoBox).copy(letterSpacing = (-0.02f).em), maxLines = 1, softWrap = false)
            }
        }
        val count = e.count + if (e.def.id in Bios.without) "  •  BIOS missing" else ""
        BasicText(count, Modifier.align(Alignment.BottomStart).offset(x = u.dp(2f), y = u.dp(-13f)).graphicsLayer { alpha = ((0.5f - abs(d())) * 2f).coerceIn(0f, 1f) },
            style = style(u, 18f, color = if (light) Color(0xFF3A4454) else Color(0xFFDCE5F1), shadow = look.corners == Corners.NoBox), maxLines = 1, softWrap = false)
    }
}

// ---------------------------------------------------------------- the machines

private fun hardwareFile(artDir: File?, id: String) = Pics.find(artDir?.parentFile?.let { File(it, "hardware") }, id)

@Composable
private fun Machine(u: Units, e: SystemEntry, artDir: File?, front: Boolean, ahead: Boolean, full: Boolean, into: () -> Float, d: () -> Float) {
    val file = remember(e.def.id, Pics.version) { hardwareFile(artDir, e.def.id) }
    val card = remember(e.def.id, Pics.version) { if (file == null) Art.system(artDir, e.def.id) else null }
    val k = u.pxPerUnit / u.fine
    val pic by rememberMade(machineId(e, file ?: card, k)) { read -> paintMachine(e, file, card, k, read) }
    if (front && !Startup.reported && pic != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    val b = pic ?: return
    val w = b.width / k; val h = b.height / k
    Box(Modifier.zIndex(if (ahead) 0.2f else 0.1f).offset(u.dp(MACHINE_X - w / 2), u.dp(CY - h / 2)).size(u.dp(w), u.dp(h)).graphicsLayer {
        val dd = d(); val a = abs(dd); val o = into()
        if (a >= 1f) { alpha = 0f; return@graphicsLayer }
        if (full) {
            val s = (1f - 0.20f * ease(a)) * (1f + 0.75f * o); scaleX = s; scaleY = s
            translationY = dd * u.px(330f); translationX = -dd * dd * u.px(70f) - o * u.px(225f)
            rotationZ = dd * 13f
        }
        // Soft at both ends: the two machines pass each other without covering one another.
        alpha = ease(((0.82f - a) / 0.62f).coerceIn(0f, 1f)) * (1f - o)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) { Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
}

private fun machineId(e: SystemEntry, file: File?, k: Float) = "machine|${e.def.id}|$k|${file?.path}"

/** A machine with its shadow, painted once. Without a photo: the system's picture as a card. */
private fun paintMachine(e: SystemEntry, file: File?, card: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap? {
    val shape: Float
    val src: Bitmap?
    if (file != null) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        shape = o.outWidth.toFloat() / o.outHeight; src = null
    } else { shape = 4f / 3f; src = card?.let { read(it, (430 * k).toInt(), (323 * k).toInt()) } }
    val hh = minOf(sqrt(150000f / shape), MACHINE_H, MACHINE_W / shape) * if (file != null) 1f else 0.9f
    val w = (hh * shape * k).roundToInt(); val h = (hh * k).roundToInt()
    val machine = if (file != null) read(file, w, h) ?: return null else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = android.graphics.Canvas(it); val r = 14f * k; val all = RectF(0f, 0f, w.toFloat(), h.toFloat()); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawRoundRect(all, r, r, p.apply { color = 0xFF1B2030.toInt() })
        if (src != null) { p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP); c.drawBitmap(src, Scene.window(src, w, h, framing(e.def.id, card?.path?.contains("/mine/") == true)), all, p) }
    }
    val pad = (PAD * k).roundToInt()
    val out = Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    val off = IntArray(2)
    val shadow = machine.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(15f * k, BlurMaskFilter.Blur.NORMAL) }, off)
    c.drawBitmap(shadow, (pad + off[0]).toFloat(), pad + off[1] + 11f * k, Paint().apply { color = 0x9905070B.toInt() })
    c.drawBitmap(machine, Rect(0, 0, machine.width, machine.height), RectF(pad.toFloat(), pad.toFloat(), (pad + w).toFloat(), (pad + h).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    return out
}

/** Start-up: the first machine, ready before the screen is. */
internal suspend fun preloadMachine(e: SystemEntry, artDir: File?, u: Units) {
    val file = hardwareFile(artDir, e.def.id); val card = if (file == null) Art.system(artDir, e.def.id) else null
    Pics.make(machineId(e, file ?: card, u.pxPerUnit)) { read -> paintMachine(e, file, card, u.pxPerUnit, read) }
}

// ---------------------------------------------------------------- Blue ribbon

private const val RIBBON_TOP = 0.265f      // of the screen's height
private const val RIBBON_H = 0.65f
private const val RIBBON_LOOP = 26_000_000_000L     // one wave from left to right
private const val RIBBON_MID = 0.37f       // it swells around its bright lines

/**
 * The moving ribbon: one finished picture (two waves side by side) that only slides and swells. Its place comes from the
 * clock, so it goes on without a jump from the systems to a game list. Stands still with "No animation".
 */
@Composable
internal fun Ribbon(u: Units) {
    val ctx = LocalContext.current
    val moving = LocalLook.current.motion != Motion.None
    val pic by rememberMade("ribbon") { _ -> paintRibbon(BitmapFactory.decodeResource(ctx.resources, R.drawable.blue_ribbon, BitmapFactory.Options().apply { inScaled = false; inMutable = true })) }
    val clock = rememberDrift(moving, fine = false)
    val b = pic ?: return
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.offset(y = u.dp(SCREEN_H * RIBBON_TOP)).size(u.dp(SCREEN_W), u.dp(SCREEN_H * RIBBON_H)).graphicsLayer {
            val p = if (moving) (clock.longValue % RIBBON_LOOP).toFloat() / RIBBON_LOOP else 0.35f
            translationX = (p - 1f) * u.px(SCREEN_W)
            scaleY = 1f - 0.08f * cos(2f * PI.toFloat() * p)
            transformOrigin = TransformOrigin(0f, RIBBON_MID)
        }) {
            drawImage(b, dstSize = androidx.compose.ui.unit.IntSize((size.width * 2f).roundToInt(), size.height.roundToInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
        }
    }
}

/**
 * Whether the drifting backgrounds rest: only while frontBlue is not in front (screen off / asleep, a game or another app on top).
 * They used to stop after a minute untouched; the user wants them to run until the handheld sleeps (2026-12-21).
 * [last] changes on every switch, so waiting code can watch it.
 */
internal object Rest {
    @Volatile private var front = true
    val last = androidx.compose.runtime.mutableLongStateOf(0L)
    fun setFront(f: Boolean) { if (f != front) { front = f; last.longValue++ } }
    fun touched() = Beat.wake()
    fun due() = !front
}

/**
 * The clock for everything that drifts slowly: ONE for the whole app. (Every page and background used to have its own; on a 120 Hz screen two of
 * them could take turns, and the screen was drawn twice as often as needed.) 60 steps a second while something is being pressed, 30 once
 * everything stands still ([Beat.calm]): the bubbles' page then moves less than one dot per step. Only the soft ribbon moving: 20, like the Aurora.
 * Not in front (see [Rest]) it slows down, stops and costs nothing.
 */
internal object Drift {
    val clock = mutableLongStateOf(System.nanoTime())
    private val turn = kotlinx.coroutines.sync.Mutex()
    /** How many things on the screen need the finer steps at rest (the bubbles' page). */
    @Volatile var fine = 0
    /** Whoever comes first keeps the time for all; when it goes, the next one takes over. */
    suspend fun run() = turn.withLock {
        var pace = 1f
        while (true) {
            var before = withFrameNanos { it }
            while (pace > 0f || !Rest.due()) {
                val soft = fine == 0 && Beat.calm()
                if (Beat.calm()) kotlinx.coroutines.delay(if (soft) 43L else Beat.NAP)
                withFrameNanos { now ->
                    val dt = now - before
                    if (dt > (if (soft && Beat.calm()) 46_000_000L else Beat.step())) {
                        before = now
                        val s = minOf(dt, 50_000_000L)
                        pace = (if (Rest.due()) pace - s / 4e9f else pace + s / 0.8e9f).coerceIn(0f, 1f)      // 4 s to come to rest, 0.8 s to get going
                        clock.longValue += (s * (pace * pace * (3f - 2f * pace))).toLong()
                    }
                }
            }
            androidx.compose.runtime.snapshotFlow { Rest.last.longValue }.first { !Rest.due() }
        }
    }
}

@Composable
internal fun rememberDrift(moving: Boolean, fine: Boolean = true): androidx.compose.runtime.LongState {
    if (moving && fine) androidx.compose.runtime.DisposableEffect(Unit) { Drift.fine++; onDispose { Drift.fine-- } }
    LaunchedEffect(moving) { if (moving) Drift.run() }
    return Drift.clock
}

/** Puts the page's darker top and bottom into the ribbon itself: the screen then blends one picture instead of two. */
private fun paintRibbon(src: Bitmap?): Bitmap? {
    if (src == null) return null
    val w = src.width; val h = src.height; val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    for (y in 0 until h) {
        val at = RIBBON_TOP + RIBBON_H * y / h
        val low = at > 0.5f
        val o = if (at < 0.32f) 0.333f * (1f - at / 0.32f) else if (at > 0.58f) 0.529f * ((at - 0.58f) / 0.42f) else 0f
        val r0 = 8f; val g0 = if (low) 14f else 15f; val b0 = if (low) 28f else 29f
        for (i in y * w until (y + 1) * w) {
            val c = px[i]; val a = ((c ushr 24) * 0.84f).roundToInt()
            px[i] = (a shl 24) or (mix((c shr 16 and 255).toFloat(), r0, o).roundToInt() shl 16) or (mix((c shr 8 and 255).toFloat(), g0, o).roundToInt() shl 8) or mix((c and 255).toFloat(), b0, o).roundToInt()
        }
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

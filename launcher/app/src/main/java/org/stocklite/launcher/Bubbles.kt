package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

// The Bubbles theme: six systems on a page, each one a glass bubble with its picture inside. The whole page hangs in space as
// one piece and slowly turns (see Space); the pages go up and down. Bubbles lean into a page turn and wobble when chosen or let go.

internal const val BUBBLE_COLS = 3
internal const val BUBBLE_PAGE = 6
private const val R = 82f                  // radius of a bubble
internal const val BIG = 1.13f              // the chosen one
private const val BUBBLE_PAD = 26f         // room around a bubble for its shadow
private const val LABEL_W = 232f
private const val LABEL_H = 60f
private const val TILT = 17f               // the most a finger can tilt a bubble (degrees)

/** The page dots stand under each other at the left edge, as the pages do. */
private fun dotsX(c: Corners) = if (c == Corners.Tab) 27f else 34f
/** With their names the bubbles fill the middle of the screen; this is also the point the page turns around. */
private const val MIDDLE_Y = SCREEN_H / 2

/**
 * How a page of bubbles hangs in space: all of them on one plane that leans round in one slow circle (left, up, right, down), so
 * one side comes nearer while the other goes back. It turns around its own middle, which stays where it is (the user: no swaying across the screen). No bubble moves by itself. [midY] = the height it turns around.
 */
internal class Space(private val clock: LongState, private val on: Boolean, private val midY: Float) {
    private val turn get() = (clock.longValue % LOOP).toFloat() / LOOP * 2f * PI.toFloat()
    /** Degrees, as rotationY (more = the right side goes back) and rotationX (more = the top goes back). */
    val yaw get() = if (on) -11.7f * cos(turn) else 0f
    val pitch get() = if (on) 9.1f * sin(turn) else 0f
    /**
     * The board itself: everything inside is drawn flat and only the board turns, so no distance on it can ever change
     * (moving and tilting every bubble by itself made the gaps breathe: the user saw it).
     */
    fun board(u: Units) = Modifier.fillMaxSize().graphicsLayer {
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, midY / SCREEN_H)
        rotationX = pitch; rotationY = yaw; cameraDistance = u.px(FAR) / 72f
    }
    /** For fingers: the size of something at this place on the board (1 = in the middle). */
    private fun size(x: Float, y: Float): Float = if (!on) 1f else FAR / (FAR + (x - SCREEN_W / 2) * sin(yaw * RAD) - (y - midY) * sin(pitch * RAD))
    /** Where that place is seen on the screen. */
    fun x(x: Float, y: Float) = if (!on) x else SCREEN_W / 2 + (x - SCREEN_W / 2) * cos(yaw * RAD) * size(x, y)
    fun y(x: Float, y: Float) = if (!on) y else midY + (y - midY) * cos(pitch * RAD) * size(x, y)
    private companion object { const val LOOP = 14_000_000_000L; const val FAR = 1100f; const val RAD = (PI / 180).toFloat() }
}

/** The place of a bubble on its page. Fewer than a page of them (n = all systems): every row is centred, a single row stands in the middle. */
private fun slotX(slot: Int, n: Int): Float {
    val inRow = if (n >= BUBBLE_PAGE) BUBBLE_COLS else if (slot < BUBBLE_COLS) minOf(n, BUBBLE_COLS) else n - BUBBLE_COLS
    return SCREEN_W / 2 + (slot % BUBBLE_COLS - (inRow - 1) / 2f) * 252f
}
private fun slotY(slot: Int, n: Int) = if (n <= BUBBLE_COLS) 335f else if (slot < BUBBLE_COLS) 207f else 463f

/** Up / down: the same column one row on, across the pages (the last row may be shorter). */
internal fun bubbleRow(at: Int, by: Int, n: Int): Int {
    val rows = (n + BUBBLE_COLS - 1) / BUBBLE_COLS
    return (Math.floorMod(at / BUBBLE_COLS + by, rows) * BUBBLE_COLS + at % BUBBLE_COLS).coerceAtMost(n - 1)
}
/** L2 / R2 and swipes: the same place on the next page. */
internal fun bubblePage(at: Int, by: Int, n: Int): Int {
    val pages = (n + BUBBLE_PAGE - 1) / BUBBLE_PAGE
    return (Math.floorMod(at / BUBBLE_PAGE + by, pages) * BUBBLE_PAGE + at % BUBBLE_PAGE).coerceAtMost(n - 1)
}

/** How a bubble is tilted right now (degrees). It always swings back by itself. */
internal class Wobble {
    val x = Animatable(0f); val y = Animatable(0f)
    /** A push: it leans that way and wobbles out, like a coin. (Softer and stretchy like jelly was tried: the user didn't like it.) */
    fun push(scope: CoroutineScope, vx: Float, vy: Float) { scope.launch { x.animateTo(0f, SWAY, vx) }; scope.launch { y.animateTo(0f, SWAY, vy) } }
    fun set(scope: CoroutineScope, tx: Float, ty: Float) { scope.launch { x.snapTo(tx) }; scope.launch { y.snapTo(ty) } }
    private companion object { val SWAY = spring(dampingRatio = 0.30f, stiffness = 400f, visibilityThreshold = 0.02f) }
}

/**
 * What a page turn does to the bubbles: when the page stops they drift a tiny bit past their place and come back once, and
 * they wiggle up and down, the way the page goes (the other way round when it goes back). It has to go on for about 0.3 seconds AFTER the page stands (stiffer springs were over before that: nobody saw them). Two kinds of wiggle (quick
 * and light, or wide and calm), dealt out anew for every page turn, each with its own speed and strength. It only runs while something moves.
 */
internal class Sway(private val count: Int) {
    private val tick = mutableLongStateOf(0L)
    private val off = FloatArray(count); private val offV = FloatArray(count)
    private val tilt = FloatArray(count); private val tiltV = FloatArray(count)
    /** How far the bubble in this place is from where it belongs (units, down). */
    fun of(slot: Int): Float { tick.longValue; return 11f * tanh(off[slot] / 11f) }
    /** Pages a second, by button or finger. */
    private var pace = 0f
    fun pace(): Float { tick.longValue; return pace }
    /** Dev aid: setprop log.tag.LiteBlueMove DEBUG writes every frame of a move to the log. */
    private val log = android.util.Log.isLoggable("LiteBlueMove", android.util.Log.DEBUG)
    private val stiff = FloatArray(count); private val damp = FloatArray(count); private val power = FloatArray(count)
    /** How far it is tipped up or down (degrees). */
    fun turn(slot: Int): Float { tick.longValue; return -20f * tanh(tilt[slot] / 20f) }
    /** Only at rest, so nothing jumps: three of each kind, in any order. */
    private fun deal() {
        val r = kotlin.random.Random; val kinds = (0 until count).shuffled(r)
        for (s in 0 until count) {
            val quick = kinds[s] % 2 == 0; val k = (if (quick) 960f else 640f) * (0.85f + 0.3f * r.nextFloat())
            stiff[s] = k; damp[s] = 2f * (if (quick) 0.23f else 0.28f) * sqrt(k); power[s] = (if (quick) 125f else 120f) * (0.8f + 0.35f * r.nextFloat())
        }
    }
    suspend fun run(finger: () -> Boolean, at: () -> Float) {
        var pos = at()
        while (true) {
            snapshotFlow { at() }.first { it != pos }
            deal()
            var before = withFrameNanos { pos = at(); it }; var speed = 0f; var quiet = 0; var landed = false
            while (quiet < 12) withFrameNanos { now ->
                val dt = ((now - before) / 1e9f).coerceIn(0.004f, 0.034f); before = now
                val p = at(); val raw = (p - pos) / dt
                // A finger never moves evenly: its little tremors must not shake the bubbles.
                val v = if (finger()) speed + (raw - speed) * (1f - kotlin.math.exp(-dt / 0.045f)) else raw
                val kick = v - speed
                val moving = p != pos; pos = p; speed = v; pace = v
                // The page lands: from here every bubble wobbles out equally clearly, after a button, a quick or a slow finger.
                val rest = abs(p - p.roundToInt())
                if (finger() || rest > 0.3f) landed = false
                else if (!landed && moving && rest < 0.10f) {
                    landed = true
                    for (s in off.indices) { val swing = power[s] / 7f; val more = swing * swing - tilt[s] * tilt[s]; if (more > 0f) { val go = sqrt(more * stiff[s]); if (abs(tiltV[s]) < go || tiltV[s] * v > 0f) tiltV[s] = -sign(v) * go } }
                }
                var most = 0f
                for (s in off.indices) {
                    offV[s] += 110f * kick; tiltV[s] += power[s] * kick
                    repeat(4) {
                        offV[s] += (-620f * off[s] - 2f * 0.6f * 24.9f * offV[s]) * dt / 4; off[s] += offV[s] * dt / 4
                        tiltV[s] += (-stiff[s] * tilt[s] - damp[s] * tiltV[s]) * dt / 4; tilt[s] += tiltV[s] * dt / 4
                    }
                    most = maxOf(most, maxOf(abs(off[s]), abs(offV[s]) * 0.1f), maxOf(abs(tilt[s]), abs(tiltV[s]) * 0.08f))
                }
                if (!moving && most < 0.12f) { off.fill(0f); offV.fill(0f); tilt.fill(0f); tiltV.fill(0f); pace = 0f; speed = 0f; quiet++ } else quiet = 0
                tick.longValue = now
                if (log) android.util.Log.d("LiteBlueMove", "%.0f %.4f %.2f %.1f %.1f %s".format(java.util.Locale.ROOT, dt * 1000, p, v, off[1], tilt[1], if (finger()) "finger" else ""))
            }
        }
    }
}

/**
 * Moves the pages (the theme's own animation). One loop for buttons and finger, so the page never stands still in between:
 * let go, it keeps the finger's speed and glides on in the very next frame. (Compose's own animations start two frames later.)
 */
private class Pager(start: Int) {
    private val page = mutableFloatStateOf(start.toFloat()); private val drag = mutableFloatStateOf(0f); private val goal = mutableFloatStateOf(start.toFloat())
    var finger by mutableStateOf(false); private set
    private var speed = 0f; private var soft = false
    fun at() = page.floatValue + drag.floatValue
    fun to(p: Int) { if (goal.floatValue != p.toFloat()) { goal.floatValue = p.toFloat(); soft = false } }
    fun grab() { finger = true; speed = 0f }
    fun pull(by: Float) { drag.floatValue = by }
    fun release(p: Int, v: Float) { page.floatValue += drag.floatValue; drag.floatValue = 0f; goal.floatValue = p.toFloat(); speed = v; soft = true; finger = false }
    fun jump(p: Int) { page.floatValue = p.toFloat(); speed = 0f }
    suspend fun run() {
        while (true) {
            snapshotFlow { finger || goal.floatValue != page.floatValue }.first { it }
            var before = withFrameNanos { it } - 16_000_000L
            while (finger || goal.floatValue != page.floatValue) withFrameNanos { now ->
                val dt = ((now - before) / 1e9f).coerceIn(0.002f, 0.034f); before = now
                if (finger) return@withFrameNanos
                val k = if (soft) 300f else 420f; val c = 2f * 0.90f * sqrt(k); var p = page.floatValue; val g = goal.floatValue
                repeat(4) { speed += (k * (g - p) - c * speed) * dt / 4; p += speed * dt / 4 }
                if (abs(g - p) < 0.0005f && abs(speed) < 0.01f) { p = g; speed = 0f }
                page.floatValue = p
            }
        }
    }
}

/** Turns pages for buttons and fingers in the theme's own animation ([Pager]), Fade or No animation. */
internal class Turner(private val look: Look, start: Int, private val move: AnimationSpec<Float>, private val scope: CoroutineScope) {
    private val pager = Pager(start); private val pos = Animatable(start.toFloat(), 0.0005f); private val drag = mutableFloatStateOf(0f); private var dragging = false
    val finger get() = pager.finger
    /** Where the pages are right now (1.5 = halfway between the pages 1 and 2). */
    val at: () -> Float = if (look.full) pager::at else if (look.motion == Motion.None) ({ (pos.value + drag.floatValue).roundToInt().toFloat() }) else ({ pos.value + drag.floatValue })
    suspend fun run() { if (look.full) pager.run() }
    suspend fun to(p: Int) { if (look.full) pager.to(p) else if (!dragging) pos.animateTo(p.toFloat(), move) }
    suspend fun jump(p: Int) { if (look.full) pager.jump(p) else pos.snapTo(p.toFloat()) }
    fun grab() { if (look.full) pager.grab() else { dragging = true; scope.launch { pos.stop() } } }
    fun pull(by: Float) { if (look.full) pager.pull(by) else drag.floatValue = by }
    fun release(p: Int, speed: Float) {
        if (look.full) pager.release(p, speed)
        else scope.launch { pos.snapTo(pos.value + drag.floatValue); drag.floatValue = 0f; dragging = false; pos.animateTo(p.toFloat(), move) }
    }
}

/**
 * Fingers on a page of bubbles: swipe up / down = next page, tap = [tap], hold = [hold], and a bubble in the hand tilts (it never grows).
 * [hit] = the bubble at this place (units), -1 = none; [miss] = a tap beside them.
 */
internal suspend fun PointerInputScope.bubbleTouch(u: Units, radius: Float, full: Boolean, pages: Int, turner: Turner, page: () -> Int, hit: (Float, Float) -> Int, wobble: (Int) -> Wobble, scope: CoroutineScope,
                                                   turn: (Int) -> Unit, tap: (Int) -> Unit, hold: (Int) -> Unit, miss: (Float, Float) -> Unit) {
    val vt = VelocityTracker()
    awaitEachGesture {
        val down = awaitFirstDown()
        val px = down.position.x / u.pxPerUnit; val py = down.position.y / u.pxPerUnit
        val i = hit(px, py)
        var mode = 0        // 0 = not clear yet, 1 = page, 2 = a bubble in the hand, 3 = done
        vt.resetTracking(); vt.addPosition(down.uptimeMillis, down.position)
        var fromY = 0f; var moved = 0f; var ended = false; var dragged = false; var time = 0L
        while (true) {
            val event = try {
                // Held without moving: the bubble is in the hand, a little later its menu opens.
                if (mode == 0 && i >= 0) withTimeout(170) { awaitPointerEvent() } else if (mode == 2 && wobble(i).x.targetValue == 0f && wobble(i).y.targetValue == 0f) withTimeout(430) { awaitPointerEvent() } else awaitPointerEvent()
            } catch (e: PointerEventTimeoutCancellationException) {
                if (mode == 0) mode = 2 else { mode = 3; hold(i) }
                continue
            }
            val c = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!c.pressed) { ended = true; time = c.uptimeMillis - down.uptimeMillis; break }
            vt.addPosition(c.uptimeMillis, c.position)
            val dx = c.position.x - down.position.x; val dy = c.position.y - down.position.y
            if (hypot(dx, dy) > viewConfiguration.touchSlop) dragged = true
            if (mode == 0 && dragged) {
                if (pages > 1 && (i < 0 || abs(dy) > abs(dx))) { mode = 1; fromY = c.position.y; turner.grab() } else mode = if (i >= 0) 2 else 3
            }
            if (mode == 1) { moved = -(c.position.y - fromY) / u.px(SCREEN_H * 0.8f); turner.pull(moved) }
            if (mode == 2 && full && hypot(dx, dy) > u.px(5f)) { val k = 19f / u.px(radius); wobble(i).set(scope, (-dy * k).coerceIn(-TILT, TILT), (dx * k).coerceIn(-TILT, TILT)) }
            if (mode != 0) c.consume()
        }
        // One tap opens or plays, so it only counts on a page that (nearly) stands still. A slow tap is still a tap; dragged or held longer = just playing with the bubble.
        val tapped = ended && i >= 0 && !dragged && time < 350 && abs(turner.at() - page()) < 0.25f
        when (mode) {
            0 -> if (tapped) tap(i) else if (ended && i < 0) miss(px, py)
            1 -> {
                // The page keeps the speed of the finger: no stop in between.
                val speed = if (ended) (-vt.calculateVelocity().y / u.px(SCREEN_H * 0.8f)).coerceIn(-7f, 7f) else 0f
                val by = if (ended) (moved * 1.4f + speed * 0.18f).roundToInt().coerceIn(-1, 1) else 0
                turner.release(page() + by, speed)
                if (by != 0) turn(by)
            }
            2 -> if (tapped) { wobble(i).push(scope, 0f, 0f); tap(i) } else if (full) { val w = wobble(i); if (w.x.value == 0f && w.y.value == 0f) w.push(scope, -130f, 170f) else w.push(scope, 0f, 0f) }
        }
    }
}

/** A tap on the small arrows above and below the page dots: -1 / 1, 0 = not on one of them. */
internal fun arrowAt(look: Look, x: Float, y: Float, mid: Float = MIDDLE_Y): Int { val side = y - mid; return if (look.arrows == Arrows.On && x < 88f && abs(side) in 20f..230f) (if (side < 0) -1 else 1) else 0 }

@Composable
internal fun BubbleStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val n = systems.size
    val pages = (n + BUBBLE_PAGE - 1) / BUBBLE_PAGE
    val scope = rememberCoroutineScope()
    // Virtual page: the pages go round without an end, like the ring and the rail.
    val target = remember(n) { mutableIntStateOf(v / BUBBLE_PAGE) }
    val last = remember(n) { mutableIntStateOf(v) }
    val wobbles = remember(n) { Array(n) { Wobble() } }
    val was = last.intValue
    if (was != v) {
        val d = Math.floorMod(v / BUBBLE_PAGE - target.intValue, pages)
        // The short way round; halfway: the way the choice moved.
        val back = d * 2 > pages || (d * 2 == pages && Math.floorMod(v - was, n) * 2 > n)
        target.intValue += if (back) d - pages else d
        last.intValue = v
    }
    val t = target.intValue
    val turner = remember(n, look) { Turner(look, t, look.systemMove, scope) }
    LaunchedEffect(turner) { turner.run() }
    LaunchedEffect(turner, t) { turner.to(t) }
    val seen = remember(n) { intArrayOf(v, t) }
    LaunchedEffect(n, v) {
        val (from, page) = seen; seen[0] = v; seen[1] = t
        if (from == v || !look.full) return@LaunchedEffect
        val a = from % BUBBLE_PAGE; val b = v % BUBBLE_PAGE
        if (page != t) return@LaunchedEffect      // the page turn itself moves them (Sway)
        val dx = (b % BUBBLE_COLS - a % BUBBLE_COLS).sign
        val dy = (b / BUBBLE_COLS - a / BUBBLE_COLS).sign
        wobbles[v].push(scope, -dy * 270f, dx * 270f)
    }
    val at = turner.at
    val into: () -> Float = { if (look.full) zoom() else 0f }
    val sway = remember(n) { Sway(BUBBLE_PAGE) }
    val lean: () -> Float = { if (look.full) (sway.pace() * 3.2f).coerceIn(-24f, 24f) else 0f }
    val clock = rememberDrift(look.full)
    val space = remember(clock, look) { Space(clock, look.full, MIDDLE_Y) }
    LaunchedEffect(sway, turner) { if (look.full) sway.run({ turner.finger }, at) }
    val now = rememberUpdatedState(v)

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier.pointerInput(n, look) {
        bubbleTouch(u, R, look.full, pages, turner, { target.intValue }, { x, y ->
            val page = Math.floorMod(target.intValue, pages)
            (0 until BUBBLE_PAGE).firstOrNull { page * BUBBLE_PAGE + it < n && abs(x - space.x(slotX(it, n), slotY(it, n))) < LABEL_W / 2 && y - space.y(slotX(it, n), slotY(it, n)) in -R - 12f..R + LABEL_H + 12f }?.let { page * BUBBLE_PAGE + it } ?: -1
        }, { wobbles[it] }, scope,
            turn = { go(bubblePage(now.value, it, n)) }, tap = { Nav.open(it) }, hold = { CorePick.open(systems[it].def) },
            miss = { x, y -> val by = arrowAt(look, x, y); if (by != 0 && pages > 1) go(bubblePage(now.value, by, n)) })
    })) {
        Backs(u, systems, v, v, artDir, false, { 1 }) { v.toFloat() }
        val logoDir = remember(artDir) { artDir?.parentFile?.let { File(it, "logos") } }
        // Every page is there before it is needed (the far ones follow after the start): turning a page only moves things.
        var ready by remember(pages) { mutableIntStateOf(1) }
        LaunchedEffect(pages) { while (ready * 2 + 1 < pages) { kotlinx.coroutines.delay(900); ready++ } }
        Box(space.board(u)) { for (p in 0 until pages) if (abs(Math.floorMod(p - t + pages / 2, pages) - pages / 2) <= ready) key(p) {
            val first = p * BUBBLE_PAGE
            val d: () -> Float = { val a = p - at(); a - pages * floor((a + pages / 2f) / pages) }
            for (slot in 0 until BUBBLE_PAGE) if (first + slot < n) key(slot) {
                val i = first + slot
                Bubble(u, systems[i], slot, n, i == v, artDir, logoDir, wobbles[i], sway, space, { v % BUBBLE_PAGE }, lean, into, d)
            }
        } }
        if (pages > 1) PageDots(u, pages, { (1f - 2.2f * into()).coerceIn(0f, 1f) }, at)
    }
}

/** Where a bubble is while its page is [d] pages away (below or above): all of them the same. */
private fun shift(u: Units, look: Look, d: Float): Float = if (look.full) d * u.px(SCREEN_H) else 0f

@Composable
private fun Bubble(u: Units, e: SystemEntry, slot: Int, n: Int, chosen: Boolean, artDir: File?, logoDir: File?, w: Wobble, sway: Sway, space: Space, from: () -> Int, lean: () -> Float, into: () -> Float, d: () -> Float) {
    val look = LocalLook.current
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val k = u.pxPerUnit / u.fine
    val pic by rememberMade(bubbleId(e, file, k)) { read -> paintBubble(e, file, k, read) }
    val glint by rememberMade("glint|$k") { _ -> paintGlint(k) }
    val on: State<Float> = animateFloatAsState(if (chosen) 1f else 0f, when (look.motion) { Motion.None -> snap(); Motion.Fade -> tween(220); Motion.Full -> spring(dampingRatio = 0.5f, stiffness = 330f) }, label = "bubble")
    val ring: State<Float> = animateFloatAsState(if (chosen) 1f else 0f, if (look.motion == Motion.None) snap() else tween(200), label = "ring")
    if (chosen && !Startup.reported && pic != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    val cx = slotX(slot, n); val cy = slotY(slot, n)
    val shown: () -> Float = { val a = abs(d()); if (look.full) ease(((1f - a) * 1.7f).coerceIn(0f, 1f)) else ease((1f - a).coerceIn(0f, 1f)) }
    // Its own tilt on the board: a push or the page turn, nothing at rest.
    val tipX: () -> Float = { w.x.value + lean() - (if (look.full) sway.turn(slot) else 0f) }
    val tipY: () -> Float = { w.y.value }
    val half = R + BUBBLE_PAD
    Box(Modifier.zIndex(if (chosen) 0.2f else 0.1f).offset(u.dp(cx - half), u.dp(cy - half)).size(u.dp(2 * half)).graphicsLayer {
        val o = into(); val dd = d()
        alpha = shown() * (if (chosen) 1f - ease(o) else (1f - 1.8f * o).coerceIn(0f, 1f))
        if (alpha == 0f) return@graphicsLayer
        val s = (1f + (BIG - 1f) * on.value) * (if (chosen) 1f + 2.4f * o else 1f + 0.2f * o)
        scaleX = s; scaleY = s
        // Opening a system: its bubble comes at you, the others make way.
        val ox = if (chosen) (SCREEN_W / 2 - cx) * 0.7f * o else (cx - slotX(from(), n)) * 0.7f * o
        val oy = if (chosen) (SCREEN_H / 2 - cy) * 0.7f * o else (cy - slotY(from(), n)) * 0.7f * o
        val sw = if (look.full) sway.of(slot) else 0f
        translationX = u.px(ox); translationY = shift(u, look, dd) + u.px(oy + sw)
        rotationX = tipX(); rotationY = tipY()
        cameraDistance = u.px(440f) / 72f
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        // The light on the glass stays where the lamp is: it slides against the tilt.
        glint?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer {
            if (abs(d()) >= 1f) return@graphicsLayer
            translationX = u.px(slide(tipY() + space.yaw)); translationY = u.px(-0.7f * slide(tipX() + space.pitch)); compositingStrategy = CompositingStrategy.ModulateAlpha }, contentScale = ContentScale.FillBounds) }
        if (chosen || ring.value > 0f) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = ring.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
            drawCircle(C.blue.copy(alpha = 0.30f), u.px(R + 4f), style = Stroke(u.px(8f)))
            drawCircle(C.blue, u.px(R + 2.2f), style = Stroke(u.px(3.4f)))
            drawCircle(Color(0xE6EAF4FF), u.px(R), style = Stroke(u.px(1.6f)))
        }
    }
    // The name: plain under the others, in the design of the corners under the chosen one.
    val c = look.corners; val light = c == Corners.Light; val none = c == Corners.NoBox
    val logo = if (look.names == Names.Logo) remember(e.def.id, Pics.version) { Pics.find(logoDir, e.def.id) } else null
    // Only the name (the user: the number of games takes too much room); a second line just for a missing BIOS.
    val bios = e.def.id in Bios.without
    Box(Modifier.zIndex(0.3f).offset(u.dp(cx - LABEL_W / 2), u.dp(cy + R + 17f)).size(u.dp(LABEL_W), u.dp(if (bios) LABEL_H else 40f)).graphicsLayer {
        alpha = shown() * (1f - 2.2f * into()).coerceIn(0f, 1f)
        if (alpha == 0f) return@graphicsLayer
        translationY = shift(u, look, d()) + (if (look.full) u.px(sway.of(slot)) else 0f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        val shape = RoundedCornerShape(u.dp(20f))
        fillOf(c)?.let { f -> Box(Modifier.fillMaxSize().graphicsLayer { alpha = ring.value; val s = 0.9f + 0.1f * ring.value; scaleX = s; scaleY = s }.background(f, shape).then(edgeOf(c)?.let { Modifier.border(u.dp(1f), it, shape) } ?: Modifier)) }
        val image = if (logo != null) rememberLogo(u, logo).value else null
        for (dark in if (light) listOf(false, true) else listOf(false)) {
            Box(Modifier.offset(y = u.dp(3f)).size(u.dp(LABEL_W), u.dp(34f)).graphicsLayer {
                alpha = (if (!light) 1f else if (dark) ring.value else 1f - ring.value) * (if (dark) 1f else 0.82f + 0.18f * ring.value)
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }, contentAlignment = Alignment.Center) {
                val ink = if (dark) C.bar else Color.White
                if (logo != null) image?.let { Image(it, null, Modifier.size(u.dp(152f), u.dp(33f)), contentScale = ContentScale.Fit, colorFilter = if (dark) ColorFilter.tint(ink) else null) }
                else {
                    val name = e.def.name
                    BasicText(name, style = style(u, if (name.length <= 16) 24f else (24f * 18 / name.length).coerceIn(14.5f, 21.5f), FontWeight.SemiBold, ink, shadow = !dark).copy(letterSpacing = (-0.01f).em), maxLines = 1, softWrap = false)
                }
            }
        }
        if (bios)
        BasicText("BIOS missing", Modifier.align(Alignment.BottomCenter).offset(y = u.dp(-5f)).graphicsLayer { alpha = ring.value },
            style = style(u, 16f, color = if (light) Color(0xFF3A4454) else Color(0xFFDCE5F1), shadow = none), maxLines = 1, softWrap = false)
    }
}

/** Which page this is: the long blue dot glides from one to the next, down the left edge. In the design of the corners; No box shows none (the user). */
@Composable
internal fun PageDots(u: Units, pages: Int, gone: () -> Float, at: () -> Float, mid: Float = MIDDLE_Y) {
    val c = LocalLook.current.corners; val fill = fillOf(c); val edge = edgeOf(c)
    val many = pages > 12          // a long list: one dot gliding along a line
    val step = if (many) 200f / (pages - 1) else 24f; val x = dotsX(c); val y0 = mid - (pages - 1) * step / 2
    val half = (pages - 1) * step / 2 + 30f
    val idle = when (c) { Corners.Light -> Color(0x59101217); else -> Color(0x73FFFFFF) }
    if (c != Corners.NoBox) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = gone() }) {
        if (fill != null && c == Corners.Tab) {
            // Grows out of the edge of the screen, like the corner tabs; the part beside the screen is cut off.
            drawRoundRect(fill, Offset(u.px(-20f), u.px(mid - half)), Size(u.px(54f + 20f), u.px(2 * half)), CornerRadius(u.px(20f)))
        } else if (fill != null) {
            val o0 = Offset(u.px(x - 21f), u.px(mid - half))
            drawRoundRect(fill, o0, Size(u.px(42f), u.px(2 * half)), CornerRadius(u.px(21f)))
            edge?.let { drawRoundRect(it, o0 + Offset(u.px(0.5f), u.px(0.5f)), Size(u.px(41f), u.px(2 * half - 1f)), CornerRadius(u.px(20.5f)), style = Stroke(u.px(1f))) }
        }
        val w = u.px(8f)
        if (many) {
            val p = at() - pages * floor((at() + 0.5f) / pages); val y = u.px(y0 + step * p.coerceIn(0f, pages - 1f))
            drawRoundRect(idle.copy(alpha = idle.alpha * 0.45f), Offset(u.px(x - 2f), u.px(y0 - 12f)), Size(u.px(4f), u.px((pages - 1) * step + 24f)), CornerRadius(u.px(2f)))
            drawRoundRect(C.blue, Offset(u.px(x) - w / 2, y - u.px(12f)), Size(w, u.px(24f)), CornerRadius(w / 2))
        } else for (i in 0 until pages) {
            val a = i - at(); val d = abs(a - pages * floor((a + pages / 2f) / pages)); val s = (1f - d).coerceIn(0f, 1f)
            val h = u.px(8f + 16f * s); val o = Offset(u.px(x) - w / 2, u.px(y0 + i * step) - h / 2)
            drawRoundRect(androidx.compose.ui.graphics.lerp(idle, C.blue, s), o, Size(w, h), CornerRadius(w / 2))
        }
    }
    if (LocalLook.current.arrows == Arrows.On) SideArrows(u, mid, half + 35f, gone, x, upright = true)
}

// ---------------------------------------------------------------- painted once

private fun bubbleId(e: SystemEntry, file: File?, k: Float) = "bubble|${e.def.id}|$k|${file?.path}"

/** The part of our picture that goes into the bubble: its middle (shares of width and height) and its size (share of the height). */
private val FOCUS = mapOf(
    "2600" to floatArrayOf(0.46f, 0.42f, 0.84f), "5200" to floatArrayOf(0.38f, 0.46f, 0.92f), "7800" to floatArrayOf(0.34f, 0.42f, 0.84f), "coleco" to floatArrayOf(0.5f, 0.5f, 1f), "vectrex" to floatArrayOf(0.56f, 0.46f, 0.92f), "32x" to floatArrayOf(0.45f, 0.5f, 1f), "3do" to floatArrayOf(0.53f, 0.475f, 0.95f), "amiga" to floatArrayOf(0.48f, 0.46f, 0.86f),
    "ast" to floatArrayOf(0.42f, 0.5f, 0.96f), "atari800" to floatArrayOf(0.54f, 0.42f, 0.84f), "c64" to floatArrayOf(0.385f, 0.5f, 1f), "dc" to floatArrayOf(0.43f, 0.48f, 0.95f),
    "dos" to floatArrayOf(0.45f, 0.45f, 0.9f), "ds" to floatArrayOf(0.38f, 0.4f, 0.8f), "fbneo" to floatArrayOf(0.46f, 0.49f, 0.84f), "gba" to floatArrayOf(0.4f, 0.5f, 1f),
    "gc" to floatArrayOf(0.43f, 0.42f, 0.84f), "wii" to floatArrayOf(0.53f, 0.49f, 0.98f), "android" to floatArrayOf(0.47f, 0.48f, 0.84f),
    "gg" to floatArrayOf(0.42f, 0.5f, 1f), "mame" to floatArrayOf(0.43f, 0.5f, 1f), "mcd" to floatArrayOf(0.385f, 0.5f, 1f), "md" to floatArrayOf(0.47f, 0.5f, 1f),
    "model2" to floatArrayOf(0.46f, 0.42f, 0.84f), "n64" to floatArrayOf(0.7f, 0.38f, 0.74f), "nes" to floatArrayOf(0.47f, 0.5f, 1f), "ngpc" to floatArrayOf(0.52f, 0.5f, 1f),
    "pccd" to floatArrayOf(0.62f, 0.52f, 0.94f), "pce" to floatArrayOf(0.62f, 0.5f, 0.98f), "ps1" to floatArrayOf(0.42f, 0.46f, 0.92f), "ps2" to floatArrayOf(0.58f, 0.48f, 0.9f),
    "psp" to floatArrayOf(0.56f, 0.47f, 0.92f), "sat" to floatArrayOf(0.5f, 0.48f, 0.92f), "snes" to floatArrayOf(0.54f, 0.5f, 1f))
private val MIDDLE = floatArrayOf(0.5f, 0.5f, 1f)

private fun paintBubble(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val (fx, fy, part) = PicSpot.of(file)?.let { floatArrayOf(it.x, it.y, 1f) } ?: FOCUS[e.def.id] ?: MIDDLE
    val px = 2 * R * BIG * k / part
    return paintGlass(k, file?.let { read(it, (px * 4f / 3f).toInt(), px.toInt()) }, fx, fy, part, e.def.name)
}

/**
 * One bubble at its biggest: shadow, round picture, the light from above, the shade below and the bright rim of the glass.
 * [fx], [fy] = the middle of the part that is shown, [part] = its size (share of the picture's shorter side); no picture = its name.
 */
internal fun paintGlass(k0: Float, src: Bitmap?, fx: Float, fy: Float, part: Float, name: String): Bitmap {
    val k = k0 * BIG
    val r = R * k; val m = (R + BUBBLE_PAD) * k; val size = (2 * m).roundToInt()
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    c.drawCircle(m, m + 7f * k, r * 0.98f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB803070D.toInt(); maskFilter = BlurMaskFilter(11f * k, BlurMaskFilter.Blur.NORMAL) })
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.color = 0xFF151F37.toInt(); c.drawCircle(m, m, r, p)
    val all = RectF(m - r, m - r, m + r, m + r)
    if (src != null) {
        val side = minOf(src.width, src.height) * part
        val x = (src.width * fx - side / 2).coerceIn(0f, src.width - side); val y = (src.height * fy - side / 2).coerceIn(0f, src.height - side)
        val flat = Bitmap.createBitmap((2 * r).roundToInt(), (2 * r).roundToInt(), Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).drawBitmap(src, Matrix().apply { setRectToRect(RectF(x, y, x + side, y + side), RectF(0f, 0f, flat.width.toFloat(), flat.height.toFloat()), Matrix.ScaleToFit.FILL) }, Paint(Paint.FILTER_BITMAP_FLAG))
        // The picture goes round the ball: a little bigger in the middle, squeezed towards the rim.
        val ball = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val net = 28; val v = FloatArray((net + 1) * (net + 1) * 2); var at = 0
        for (iy in 0..net) for (ix in 0..net) {
            val dx = 2f * ix / net - 1f; val dy = 2f * iy / net - 1f; val d = hypot(dx, dy)
            val s = if (d < 0.001f || d >= 1f) 1f else sin(d * BULGE) / (d * sin(BULGE))
            v[at++] = m + dx * s * r; v[at++] = m + dy * s * r
        }
        android.graphics.Canvas(ball).drawBitmapMesh(flat, net, net, v, 0, null, 0, Paint(Paint.FILTER_BITMAP_FLAG))
        p.shader = BitmapShader(ball, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        c.drawCircle(m, m, r, p)
        flat.recycle()
    } else {
        val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = r * 0.32f }
        val long = name.split(' ').maxOf { t.measureText(it) }; if (long > r * 1.5f) t.textSize *= r * 1.5f / long
        val l = StaticLayout.Builder.obtain(name, 0, name.length, t, (r * 1.55f).toInt()).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).build()
        c.save(); c.translate(m - l.width / 2f, m - l.height / 2f); l.draw(c); c.restore()
    }
    fun over(s: Shader) = c.drawCircle(m, m, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = s })
    over(LinearGradient(0f, m + r, 0f, m - r, intArrayOf(0x8A0B1230.toInt(), 0x000B1230), floatArrayOf(0f, 0.6f), Shader.TileMode.CLAMP))
    over(RadialGradient(0f, 0f, 1f, intArrayOf(0x4DE1EFFF, 0x00E1EFFF), floatArrayOf(0f, 0.6f), Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(r * 1.75f, r * 1.75f); postTranslate(m - r * 0.3f, m - r * 1.3f) }) })
    // Round like a ball: darker where the glass turns away, then the thin bright rim.
    over(RadialGradient(m, m - r * 0.08f, r * 1.08f, intArrayOf(0x00060B1E, 0x00060B1E, 0x42060B1E, 0xA8060B1E.toInt()), floatArrayOf(0f, 0.58f, 0.82f, 1f), Shader.TileMode.CLAMP))
    over(RadialGradient(m, m, r, intArrayOf(0x00D2E8FF, 0x00D2E8FF, 0x9AD2E8FF.toInt()), floatArrayOf(0f, 0.93f, 1f), Shader.TileMode.CLAMP))
    // The sky in the glass: a soft bright cap that ends in a curve.
    val cap = RectF(m - r * 0.80f, m - r * 0.955f, m + r * 0.80f, m + r * 0.06f)
    c.drawOval(cap, Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, cap.top, 0f, cap.bottom, intArrayOf(0x85F2F8FF.toInt(), 0x26F2F8FF, 0x05F2F8FF), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP) })
    // Light that went through the glass collects at the bottom right.
    over(RadialGradient(m + r * 0.30f, m + r * 0.86f, r * 0.66f, intArrayOf(0x6B8FC4FF, 0x008FC4FF), null, Shader.TileMode.CLAMP))
    c.drawCircle(m, m, r - k / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * k; color = 0xA6A9C2EA.toInt() })
    return out
}

/** How far the picture goes round the ball (radians; more = rounder). */
private const val BULGE = 0.95f

/** The lamp's reflection, the same for all bubbles; it moves by itself when one tilts and never reaches the rim. */
internal fun slide(turn: Float) = -15f * tanh(turn * 0.85f / 15f)
internal fun paintGlint(k0: Float): Bitmap {
    val k = k0 * BIG; val r = R * k; val m = (R + BUBBLE_PAD) * k; val size = (2 * m).roundToInt()
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
    c.save(); c.rotate(-32f, m, m)
    c.drawOval(RectF(m - r * 0.40f, m - r * 0.76f, m + r * 0.40f, m - r * 0.50f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xA6FFFFFF.toInt(); maskFilter = BlurMaskFilter(r * 0.07f, BlurMaskFilter.Blur.NORMAL) })
    c.restore()
    return out
}

/** Start-up: the first bubble, ready before the screen is. */
internal suspend fun preloadBubble(e: SystemEntry, file: File?, u: Units) { Pics.make(bubbleId(e, file, u.pxPerUnit)) { read -> paintBubble(e, file, u.pxPerUnit, read) } }

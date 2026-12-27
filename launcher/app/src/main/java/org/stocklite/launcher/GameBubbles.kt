package org.stocklite.launcher

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sign

// The Bubbles game list: ten games on a page in rows of three, four and three, with the same glass and movement as the systems of
// the Bubbles theme (Bubbles.kt). It works in every theme except liteBlue.

private const val PAGE = 10
private const val GR = 70f                                  // radius of a game's bubble
private const val SHRINK = GR / 82f                         // the glass is painted for the systems' bubbles
private val STARTS = intArrayOf(0, 3, 7, 10)                // first place of each row

private fun rowOf(slot: Int) = if (slot < 3) 0 else if (slot < 7) 1 else 2
private fun gx(slot: Int): Float { val r = rowOf(slot); return SCREEN_W / 2 + (slot - STARTS[r] - if (r == 1) 1.5f else 1f) * 214f }
private fun gy(slot: Int) = SCREEN_H / 2 + 155f * (rowOf(slot) - 1)     // the title is on the bottom line (the user), so they stand in the middle

/** Up / down: the nearest bubble one row on, across the pages. At the first and last row it only goes round with a new press. */
internal fun gameBubbleRow(at: Int, by: Int, n: Int, round: Boolean): Int {
    fun row(i: Int) = i / PAGE * 3 + rowOf(i % PAGE)
    val rows = row(n - 1) + 1; val to = row(at) + by
    if (to !in 0 until rows && !round) return at
    val r = Math.floorMod(to, rows); val col = at % PAGE - STARTS[rowOf(at % PAGE)]
    if (r / 3 != at / PAGE) turnedBy = by
    return (r / 3 * PAGE + STARTS[r % 3] + col.coerceAtMost(STARTS[r % 3 + 1] - STARTS[r % 3] - 1)).coerceAtMost(n - 1)
}

/** L2 / R2 and swipes: the same place on the next page, round without an end. */
internal fun gameBubblePage(at: Int, by: Int, n: Int): Int {
    val pages = (n + PAGE - 1) / PAGE
    if (pages < 2) return at
    turnedBy = by
    return (Math.floorMod(at / PAGE + by, pages) * PAGE + at % PAGE).coerceAtMost(n - 1)
}
/** The way the last page turn went: with two pages both ways lead to the same one. */
private var turnedBy = 0

@Composable
internal fun GameBubbles(u: Units, games: List<Game>, f: Int, touch: Boolean, faves: Boolean, files: (Int) -> GameFiles, open: () -> Float) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val n = games.size
    val pages = (n + PAGE - 1) / PAGE
    val scope = rememberCoroutineScope()
    // Virtual page, as on the systems screen: the pages go round without an end.
    val target = remember(games) { mutableIntStateOf(f / PAGE) }
    val last = remember(games) { mutableIntStateOf(f) }
    val was = last.intValue
    if (was != f) {
        val d = Math.floorMod(f / PAGE - target.intValue, pages)
        val back = d * 2 > pages || (d * 2 == pages && (if (turnedBy != 0) turnedBy < 0 else if (abs(f - was) * 2 > n) f > was else f < was))
        target.intValue += if (back) d - pages else d
        last.intValue = f; turnedBy = 0
    }
    val t = target.intValue
    val turner = remember(games, look) { Turner(look, t, look.listMove, scope) }
    val at = turner.at
    LaunchedEffect(turner) { turner.run() }
    // A letter jump can be many pages away: it still turns only one.
    LaunchedEffect(turner, t) { val far = t - at(); if (abs(far) > 1.6f) turner.jump(t - sign(far).toInt()); turner.to(t) }
    val sway = remember(games) { Sway(PAGE) }
    val lean: () -> Float = { if (look.full) (sway.pace() * 3.2f).coerceIn(-24f, 24f) else 0f }
    LaunchedEffect(sway, turner) { if (look.full) sway.run({ turner.finger }, at) }
    val wobbles = remember(games) { Array(PAGE) { Wobble() } }
    val seen = remember(games) { intArrayOf(f, t) }
    LaunchedEffect(games, f) {
        val (from, page) = seen; seen[0] = f; seen[1] = t
        if (from == f || page != t || !look.full) return@LaunchedEffect
        val a = from % PAGE; val b = f % PAGE
        wobbles[b].push(scope, -(gy(b) - gy(a)).sign * 270f, (gx(b) - gx(a)).sign * 270f)
    }
    val clock = rememberDrift(look.full)
    val space = remember(clock, look) { Space(clock, look.full, gy(3)) }
    val now = rememberUpdatedState(f)
    fun go(i: Int) { if (faves) Nav.tabAt = i else Nav.game = i }
    fun turn(by: Int) = go(gameBubblePage(now.value, by, n))

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier.pointerInput(games, look) {
        bubbleTouch(u, GR, look.full, pages, turner, { target.intValue }, { x, y ->
            val first = Math.floorMod(target.intValue, pages) * PAGE
            (0 until PAGE).firstOrNull { first + it < n && hypot(x - space.x(gx(it), gy(it)), y - space.y(gx(it), gy(it))) < GR + 9f }?.let { first + it } ?: -1
        }, { wobbles[it % PAGE] }, scope,
            turn = { turn(it) }, tap = { if (open() > 0.9f) { go(it); Nav.onKey(ctx, KeyEvent.KEYCODE_BUTTON_A, 0) } }      /* one tap plays; not while the list is still opening (a double tap on the system) */, hold = { go(it); Nav.scrollHeld = 0; Nav.details = true },
            miss = { x, y -> val by = arrowAt(look, x, y, gy(3)); if (by != 0 && pages > 1) turn(by) })
    })) {
        // Only the pages around this one exist, so a list of a thousand games is as light as a short one. The neighbours come
        // one after the other once everything stands still: turning a page then only moves things.
        val here = remember(games) { LinkedHashSet<Int>() }
        var calm by remember(games) { mutableIntStateOf(0) }
        val low by remember(at) { derivedStateOf { floor(at()).toInt() } }
        val high by remember(at) { derivedStateOf { ceil(at()).toInt() } }
        for (p in intArrayOf(t, low, high)) here.add(Math.floorMod(p, pages))
        LaunchedEffect(games, t) {
            delay(850)
            val near = intArrayOf(t, t + 1, t - 1).map { Math.floorMod(it, pages) }
            if (here.retainAll(near.toSet())) calm++
            for (p in near) if (here.add(p)) { calm++; delay(120) }
        }
        val shown = calm.let { here.toList() }
        Box(space.board(u)) { for (p in shown) key(p) {
            val d: () -> Float = { val a = p - at(); a - pages * floor((a + pages / 2f) / pages) }
            for (slot in 0 until PAGE) { val i = p * PAGE + slot; if (i < n) key(slot) { GameBubble(u, games[i], slot, i == f, files(i), wobbles[slot], sway, space, lean, open, d) } }
        } }
        if (pages > 1) PageDots(u, pages, { ease(open().coerceIn(0f, 1f)) }, at, gy(3))
    }
}

@Composable
private fun GameBubble(u: Units, g: Game, slot: Int, chosen: Boolean, files: GameFiles, w: Wobble, sway: Sway, space: Space, lean: () -> Float, open: () -> Float, d: () -> Float) {
    val look = LocalLook.current
    val k = u.pxPerUnit / u.fine * SHRINK
    val file = files.cover ?: files.back
    val pic by rememberMade("gbubble|$k|${file?.path ?: g.name}") { read ->
        // The part with the title and the picture: the middle of the cover, a little up.
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; file?.let { BitmapFactory.decodeFile(it.path, o) }
        val need = 2 * GR / SHRINK * k * BIG / PART / minOf(o.outWidth, o.outHeight).coerceAtLeast(1)
        paintGlass(k, if (file == null || o.outWidth <= 0) null else read(file, (o.outWidth * need).toInt(), (o.outHeight * need).toInt()), 0.5f, 0.47f, PART, g.name)
    }
    val glint by rememberMade("glint|$k") { _ -> paintGlint(k) }
    val on: State<Float> = animateFloatAsState(if (chosen) 1f else 0f, when (look.motion) { Motion.None -> snap(); Motion.Fade -> tween(220); Motion.Full -> spring(dampingRatio = 0.5f, stiffness = 330f) }, label = "bubble")
    val ring: State<Float> = animateFloatAsState(if (chosen) 1f else 0f, if (look.motion == Motion.None) snap() else tween(200), label = "ring")
    val cx = gx(slot); val cy = gy(slot); val half = 108f * SHRINK
    val tipX: () -> Float = { w.x.value + lean() - (if (look.full) sway.turn(slot) else 0f) }
    val tipY: () -> Float = { w.y.value }
    Box(Modifier.zIndex(if (chosen) 0.2f else 0.1f).offset(u.dp(cx - half), u.dp(cy - half)).size(u.dp(2 * half)).graphicsLayer {
        val dd = d(); val a = abs(dd)
        alpha = if (look.full) ease(((1f - a) * 1.7f).coerceIn(0f, 1f)) else ease((1f - a).coerceIn(0f, 1f))
        if (alpha == 0f) return@graphicsLayer
        // Opening a system: they rise one after the other, the ones in the middle first.
        val o = if (look.full) ease((open() * 1.5f - 0.5f * hypot(cx - SCREEN_W / 2, cy - gy(3)) / 356f).coerceIn(0f, 1f)) else 1f
        val s = (1f + (BIG - 1f) * on.value) * (0.55f + 0.45f * o); scaleX = s; scaleY = s
        if (look.full) {
            translationY = dd * u.px(SCREEN_H) + u.px(sway.of(slot) + (1f - o) * 60f)
        }
        rotationX = tipX(); rotationY = tipY()
        cameraDistance = u.px(440f * SHRINK) / 72f
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        glint?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer {
            if (abs(d()) >= 1f) return@graphicsLayer
            translationX = u.px(slide(tipY() + space.yaw) * SHRINK); translationY = u.px(-0.7f * slide(tipX() + space.pitch) * SHRINK); compositingStrategy = CompositingStrategy.ModulateAlpha }, contentScale = ContentScale.FillBounds) }
        if (chosen || ring.value > 0f) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = ring.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
            drawCircle(C.blue.copy(alpha = 0.30f), u.px(GR + 3.6f), style = Stroke(u.px(7f)))
            drawCircle(C.blue, u.px(GR + 2f), style = Stroke(u.px(3.1f)))
            drawCircle(Color(0xE6EAF4FF), u.px(GR), style = Stroke(u.px(1.5f)))
        }
    }
}

private const val PART = 0.94f                              // a little of the cover's edge is left out
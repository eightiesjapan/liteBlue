package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

// The Orbit and Rail themes: every system is a 4:3 card. Orbit = a ring of all systems, the chosen one in front.
// Rail = a straight row with a big card in the middle. The numbers come from the "System Carousel Preview" page,
// which counts in hundredths of the screen width (Q = one of those, in our units).

/** What is behind the cards. */
enum class Back(val label: String, val line: String) {
    Blur("Blurred art", "The system's picture, soft and dark, behind the cards."),
    Sharp("Sharp art", "The system's picture, dimmed but sharp, behind the cards."),
    Liquid("Liquid light", "Two soft strings of light flow slowly over blue."),
    Ribbon("Blue ribbon", "A glowing blue wave drifts slowly across the screen."),
    Glass("Glass floor", "A dark blue glow over a floor of dark glass."),
    Aurora("Aurora", "Soft dark blue light drifts and blends, with a hint of purple."),
    Midnight("Midnight blue", "A calm blue light."),
    Grid("Dot grid", "Fine dots on dark blue-grey."),
    Charcoal("Charcoal", "One plain dark grey."),
    /** Blades' own blue, not offered as a choice. */
    Deep("Deep blue", "Our deep blue.");
    companion object { val choices get() = entries - Deep }
}

/** How the system under the cards is named. */
enum class Names(val label: String, val line: String) {
    Text("Text", "The system's name in plain writing."),
    Logo("White logo", "The system's own logo, in white."),
}

/** The two small arrows next to the name (for fingers). */
enum class Arrows(val label: String, val line: String) {
    On("Show", "Two arrows for fingers, in the same design as the corners."),
    Off("Hide", "No arrows. Swiping and tapping still work."),
}

private const val Q = 9.6f
private const val CARD_W = 32.5f * Q       // 312 x 234 before scaling
private const val CARD_H = CARD_W * 0.75f
private const val ROUND = 1.35f * Q
private const val BIG_W = 406f             // the biggest a card is ever shown at rest (Rail's middle one)
private const val SMALL_W = 176f           // copy for the cards further away (no shimmer, less work)
private const val DRAG = 230f              // finger: this far = one system

/** Distance [x] on a ring of [n], the short way round: -n/2 .. n/2. */
private fun around(x: Float, n: Int): Float { val h = n / 2f; return x - n * floor((x + h) / n) }

/** Rail with only a few systems has ends: on a round row a card would jump from one side of the screen to the other. */
private fun round(orbit: Boolean, n: Int) = orbit || n > 5
private fun away(x: Float, n: Int, round: Boolean) = if (round) around(x, n) else x

private class Pose(val x: Float, val y: Float, val scale: Float, val tilt: Float, val bright: Float)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ringAngle(step: Int, n: Int) = PI.toFloat() * (step / (n / 2f)).coerceAtMost(1f).pow(0.60f)

/** Where the card [d] systems from the front sits. [spread] 0..1 = how far the ring / row has opened. */
private fun pose(orbit: Boolean, d: Float, n: Int, spread: Float): Pose {
    val a = abs(d)
    if (orbit) {
        val i = floor(a).toInt()
        val angle = sign(d) * mix(ringAngle(i, n), ringAngle(i + 1, n), a - i) * spread
        val near = ((1f + cos(angle)) / 2f).coerceIn(0f, 1f)
        val c = (1f - a).coerceAtLeast(0f)          // the chosen one comes forward: clearly bigger than the rest
        return Pose(42.2f * sin(angle), 29.1f + 9.5f * cos(angle) - 1.6f * c, 0.26f + 0.74f * near.pow(1.8f) + 0.27f * c, -29f * sin(angle), 0.36f + 0.64f * near.pow(3))
    }
    val c = a.coerceAtMost(1f)
    return Pose(sign(d) * (if (a < 1f) 28f * a else 28f + (a - 1f) * 24f) * spread, 36.3f, mix(1.30f, 0.94f, c), 0f, mix(1f, 0.64f, c))
}

@Composable
internal fun Carousel(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val orbit = look.theme == Theme.Orbit
    val n = systems.size
    val round = round(orbit, n)
    val scope = rememberCoroutineScope()
    // Virtual position: the ring has no end, so going past the last system is one step like any other.
    val target = remember(n) { mutableIntStateOf(v) }
    val dir = remember { mutableIntStateOf(1) }
    val pos = remember(n) { Animatable(v.toFloat(), 0.0005f) }
    val drag = remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    if (Math.floorMod(target.intValue, n) != v) {
        val dl = away((v - Math.floorMod(target.intValue, n)).toFloat(), n, round).roundToInt()
        dir.intValue = if (dl > 0) 1 else -1
        target.intValue += dl
    }
    val t = target.intValue
    LaunchedEffect(n, t) { if (!dragging) pos.animateTo(t.toFloat(), look.systemMove) }
    val still = look.motion == Motion.None
    val at: () -> Float = remember(still, pos) { { (pos.value + drag.floatValue).let { if (still) it.roundToInt().toFloat() else it } } }
    val base by remember(at) { derivedStateOf { floor(at()).toInt() } }
    // The ring / row opens up from the middle once, when this screen appears.
    val spread = remember { Animatable(if (look.full) 0.25f else 1f) }
    LaunchedEffect(Unit) { spread.animateTo(1f, tween(1100, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))) }
    val into: () -> Float = { if (look.full) zoom() else 0f }       // opening a system: fly into its card
    val now = rememberUpdatedState(t)
    val move = look.systemMove

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier
        .pointerInput(n, look) {
            if (n == 1) return@pointerInput
            val vt = VelocityTracker(); val step = u.px(DRAG)
            fun place(i: Int) = if (round) i else i.coerceIn(0, n - 1)
            fun settle(to: Int) { val end = place(to); scope.launch { pos.snapTo(pos.value + drag.floatValue); drag.floatValue = 0f; dragging = false; go(Math.floorMod(end, n)); pos.animateTo(end.toFloat(), move) } }
            detectHorizontalDragGestures(
                onDragStart = { vt.resetTracking(); dragging = true; scope.launch { pos.stop() } },
                onHorizontalDrag = { change, dx ->
                    vt.addPosition(change.uptimeMillis, change.position)
                    if (dx != 0f) dir.intValue = if (dx < 0f) 1 else -1
                    val x = pos.value + drag.floatValue
                    drag.floatValue -= dx / step * (if (!round && (x < 0f || x > n - 1f)) 0.3f else 1f)
                    go(Math.floorMod(place(at().roundToInt()), n))
                },
                onDragEnd = { settle((pos.value + drag.floatValue - vt.calculateVelocity().x / step * 0.16f).roundToInt()) },
                onDragCancel = { settle(now.value) },
            )
        }
        .pointerInput(n, look) {
            // Tap: the front card opens it, any other card comes to the front, the arrows move one on.
            detectTapGestures(onLongPress = { systems.getOrNull(Math.floorMod(now.value, n))?.let { CorePick.open(it.def) } }) { o ->
                val x = o.x / u.pxPerUnit; val y = o.y / u.pxPerUnit
                val c = now.value
                if (y > 518f) { val side = if (x < 290f) -1 else if (x > 670f) 1 else 0
                    if (side == 0) Nav.open(Math.floorMod(c, n)) else if (look.arrows == Arrows.On) go(Math.floorMod(c + side, n)); return@detectTapGestures }
                for (k in 0..(if (round) n / 2 else n - 1)) for (s in if (k == 0) intArrayOf(1) else intArrayOf(1, -1)) {
                    if (!round && c + k * s !in 0 until n) continue
                    val p = pose(orbit, (k * s).toFloat(), n, 1f)
                    if (abs(x - SCREEN_W / 2 - p.x * Q) < CARD_W / 2 * p.scale && abs(y - p.y * Q) < CARD_H / 2 * p.scale) {
                        if (k == 0) Nav.open(Math.floorMod(c, n)) else go(Math.floorMod(c + k * s, n))
                        return@detectTapGestures
                    }
                }
            }
        })) {
        Backs(u, systems, t, base, artDir, orbit, { dir.intValue }, at)
        if (orbit) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - into() }) {       // the ring's faint line
            drawOval(Color(0x21A9C6F3), Offset(size.width * 0.04f, size.height * 0.22f), Size(size.width * 0.92f, size.height * 0.44f), style = Stroke(u.px(1f)))
        }
        // Leaning into the move: Rail's cards tilt with their speed and straighten up as they stop.
        val lean: () -> Float = { if (orbit || !look.full) 0f else (pos.velocity * 4.5f).coerceIn(-26f, 26f) }
        if (look.motion == Motion.Fade) {
            // Two whole sets of cards, each standing still: the next one fades in over the one being left.
            for (p in 0..1) key(p) {
                val c = remember(at) { derivedStateOf { floor(at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
                val ahead = if (dir.intValue > 0) base + 1 else base
                Box(Modifier.fillMaxSize().zIndex(if (c.value == ahead) 0.2f else 0.1f).graphicsLayer { alpha = crossfade(c.value - at(), dir.intValue) }) {
                    CardSet(u, systems, t, artDir, orbit, { 1f }, { 0f }, { 0f }) { c.value.toFloat() }
                }
            }
        } else CardSet(u, systems, t, artDir, orbit, { spread.value }, into, lean, at)
        Box(Modifier.fillMaxSize().zIndex(1f)) { Titles(u, systems, base, artDir, look.full, into, at) }
    }
}

@Composable
private fun CardSet(u: Units, systems: List<SystemEntry>, t: Int, artDir: File?, orbit: Boolean, spread: () -> Float, into: () -> Float, lean: () -> Float, at: () -> Float) {
    val n = systems.size
    val round = round(orbit, n)
    val look = LocalLook.current
    // Who is in front of whom: changes only when the position passes a half, not every frame.
    val order = remember(at) { derivedStateOf { floor(at() * 2f) / 2f + 0.25f } }
    val shadow = remember(u) { Pics.glow(u.px(CARD_W).roundToInt(), u.px(CARD_H).roundToInt(), u.px(ROUND), u.px(22f), 0xFF05070B.toInt()) }
    Box(Modifier.fillMaxSize()) {
        for (i in 0 until n) key(systems[i].def.folder) {
            val front = i == Math.floorMod(t, n)
            SystemTile(u, systems[i], n, artDir, orbit, front, shadow, spread, into, lean, { -abs(away(i - order.value, n, round)) }) { away(i - at(), n, round) }
        }
    }
}

@Composable
private fun SystemTile(u: Units, e: SystemEntry, n: Int, artDir: File?, orbit: Boolean, front: Boolean, shadow: ImageBitmap,
                       spread: () -> Float, into: () -> Float, lean: () -> Float, z: () -> Float, d: () -> Float) {
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val black = remember(u) { blackCard(u.px(BIG_W / u.fine).roundToInt()) }
    val far by remember(d) { derivedStateOf { abs(d()) > (if (orbit) 3.6f else 6f) } }
    val pic by rememberCard(u, e, file, if (far) SMALL_W else BIG_W)
    if (front && !Startup.reported && pic != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; Startup.report(act) }
    }
    Box(Modifier
        .layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0, z()) } }
        .offset(u.dp((SCREEN_W - CARD_W) / 2), u.dp(-CARD_H / 2)).size(u.dp(CARD_W), u.dp(CARD_H))
        .graphicsLayer {
            val dd = d(); val a = abs(dd)
            if (!orbit && a > 4f) { alpha = 0f; return@graphicsLayer }
            val p = pose(orbit, dd, n, spread()); val o = into(); val c = (1f - a).coerceAtLeast(0f)
            // Opening a system: its card comes at you, the others make way.
            val s = p.scale * (1f + 1.5f * o * c + 0.25f * o)
            scaleX = s; scaleY = s
            translationX = p.x * u.px(Q) * (1f + 0.7f * o); translationY = mix(p.y, 37.5f, o * c) * u.px(Q)
            rotationY = p.tilt - lean()
            cameraDistance = u.px(95f * Q) / 72f
            alpha = 1f - o * (1f - 0.6f * c)
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
        .drawBehind {
            val pad = (shadow.width - size.width) / 2f
            drawImage(shadow, Offset(-pad, -pad + u.px(11f)), alpha = 0.7f)
            cardImage(black)       // a dimmer picture = more of this black
        }) {
        pic?.let { Box(Modifier.fillMaxSize().graphicsLayer { alpha = pose(orbit, d(), n, spread()).bright; compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind { cardImage(it) }) }
        // The front card's fine light edge.
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - abs(d()) * 1.6f - 1.6f * into()).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind {
            val w = u.px(1.4f); val o = u.px(1.6f)
            drawRoundRect(Color(0x2EC6DFFF), Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(u.px(ROUND) + o), style = Stroke(u.px(2.4f)))
            drawRoundRect(Color(0xD9DDE8F8), Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(u.px(ROUND) - w / 2), style = Stroke(w))
        })
    }
}

/** The chosen system's name with its number of games, between two small arrows (for fingers). */
@Composable
internal fun Titles(u: Units, systems: List<SystemEntry>, base: Int, artDir: File?, full: Boolean, into: () -> Float, at: () -> Float, y: Float = 518f, count: Boolean = true) {
    val n = systems.size
    val logos = LocalLook.current.names == Names.Logo
    val logoDir = remember(artDir) { artDir?.parentFile?.let { File(it, "logos") } }
    val gone: () -> Float = { (1f - 2.2f * into()).coerceIn(0f, 1f) }
    // Logos: one more on each side, so the next one is already loaded when it is needed.
    for (i in if (logos) base - 1..base + 2 else base..base + 1) key(i) {
        val name = systems[Math.floorMod(i, n)].def.name
        val file = if (logos) remember(i) { Pics.find(logoDir, systems[Math.floorMod(i, n)].def.id) } else null
        val logo = if (file != null) rememberLogo(u, file).value else null
        Column(Modifier.offset(u.dp(255f), u.dp(y)).size(u.dp(450f), u.dp(120f)).graphicsLayer {
            val dd = i - at()
            alpha = ease(((0.48f - abs(dd)) / 0.48f).coerceIn(0f, 1f)) * gone()
            if (full) translationX = dd * u.px(190f)
        }, horizontalAlignment = Alignment.CenterHorizontally) {
            val s = if (name.length <= 17) 44f else (44f * 17 / name.length).coerceAtLeast(30f)
            if (file != null) Box(Modifier.fillMaxWidth().height(u.dp(78f)), contentAlignment = Alignment.Center) {
                logo?.let { Image(it, null, Modifier.size(u.dp(NAME_W), u.dp(NAME_H)), contentScale = ContentScale.Fit) }
            } else Box(Modifier.fillMaxWidth().height(u.dp(56f)), contentAlignment = Alignment.Center) { BasicText(name, style = style(u, s, FontWeight.SemiBold).copy(textAlign = TextAlign.Center, letterSpacing = (-0.03f).em, lineHeight = u.sp(50f)), maxLines = 1) }
            val bios = systems[Math.floorMod(i, n)].def.id in Bios.without
            if (count || bios) BasicText(if (!count) "BIOS missing" else when (val g = systems[Math.floorMod(i, n)].games.size) { 0 -> "No games"; 1 -> "1 game"; else -> "$g games" } + if (bios) "  •  BIOS missing" else "", Modifier.padding(top = u.dp(6f)), style = style(u, 17f, color = Color(0xFFB6C4D6)).copy(letterSpacing = 0.12.em))
        }
    }
    if (LocalLook.current.arrows == Arrows.On && n > 1) SideArrows(u, if (count) y + 41f else if (logos) y + 39f else y + 30f, 248f, gone)
}

/** Two small arrows for fingers at height [y], each [away] from the middle [x]; [upright] = one above and one below that point. */
@Composable
internal fun SideArrows(u: Units, y: Float, away: Float, gone: () -> Float, x: Float = SCREEN_W / 2, upright: Boolean = false) {
    // Same shape language as the clock and the screen name (see Corner).
    val c = LocalLook.current.corners
    val fill = when (c) { Corners.Clear -> Color(0x2BFFFFFF); Corners.Light -> Color(0xE0F3F6FA); Corners.Dark -> Color(0xA6101217); Corners.Tab -> C.bar; Corners.Dots -> Color(0xB3101217); Corners.NoBox -> null }
    val edge = when (c) { Corners.Clear -> Color(0x40FFFFFF); Corners.Dark -> Color(0x1FFFFFFF); else -> null }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = gone() }) {
        for (s in intArrayOf(-1, 1)) {
            val o = if (upright) Offset(u.px(x), u.px(y + s * away)) else Offset(u.px(x + s * away), u.px(y)); val r = u.px(21f); val w = u.px(if (fill == null) 7f else 5f)
            fill?.let { drawCircle(it, r, o) }
            edge?.let { drawCircle(it, r - u.px(0.5f), o, style = Stroke(u.px(1f))) }
            drawPath(Path().apply { if (upright) { moveTo(o.x - w, o.y - s * w / 2); lineTo(o.x, o.y + s * w / 2); lineTo(o.x + w, o.y - s * w / 2); return@apply }; moveTo(o.x - s * w / 2, o.y - w); lineTo(o.x + s * w / 2, o.y); lineTo(o.x - s * w / 2, o.y + w) },
                if (c == Corners.Light) C.bar else Color.White, style = Stroke(u.px(if (fill == null) 3f else 2.4f), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
// ---------------------------------------------------------------- backgrounds

@Composable
internal fun Backs(u: Units, systems: List<SystemEntry>, t: Int, base: Int, artDir: File?, orbit: Boolean, dir: () -> Int, at: () -> Float) {
    val kind = LocalLook.current.back
    val w = u.px(SCREEN_W / u.fine).roundToInt(); val h = u.px(SCREEN_H / u.fine).roundToInt()
    if (kind != Back.Blur && kind != Back.Sharp) {
        val pic by rememberMade("back|$kind|$w") { _ -> Scene.paint(null, w, h, kind, 1f) }
        Box(Modifier.fillMaxSize().zIndex(-3f).background(C.canvas)) { pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }; if (kind == Back.Ribbon) Ribbon(u); if (kind == Back.Aurora) Aurora(u); if (kind == Back.Liquid) LiquidLight(u) }
        return
    }
    Box(Modifier.fillMaxSize().zIndex(-3f).background(C.canvas)) {
        val ahead = if (dir() > 0) base + 1 else base
        for (i in (listOf(base - 1, base, base + 1, base + 2, t - 1, t, t + 1)).distinct()) key(i) {
            val e = systems[Math.floorMod(i, systems.size)]
            val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
            val frame = remember(file) { framing(e.def.id, Art.isOwn(artDir, e.def.id)) }
            val soft = kind == Back.Blur
            // Blurred: painted tiny and stretched, which costs next to nothing while moving.
            val pw = if (soft) 120 else w; val ph = if (soft) 90 else h
            val share = if (!soft) 0.48f else if (orbit) 0.29f else 0.43f
            val pic by rememberMade("back|$kind|$share|$w|${file?.path}") { read -> Scene.paint(file?.let { read(it, (pw * frame.first).toInt(), (ph * frame.first).toInt()) }, pw, ph, kind, share, frame) }
            pic?.let { Image(it, null, Modifier.fillMaxSize().zIndex(if (i == ahead) 1f else 0f).graphicsLayer { alpha = crossfade(i - at(), dir()) }, contentScale = ContentScale.FillBounds) }
        }
    }
}

/** Paints whole backgrounds once, so a moving screen only has to fade two finished pictures. */
internal object Scene {
    private fun radial(c: android.graphics.Canvas, cx: Float, cy: Float, rx: Float, ry: Float, colors: IntArray, stops: FloatArray) {
        val g = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
        g.setLocalMatrix(Matrix().apply { setScale(rx, ry); postTranslate(cx, cy) })
        c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = g })
    }
    private fun line(c: android.graphics.Canvas, x: Float, y: Float, colors: IntArray, stops: FloatArray) =
        c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, x, y, colors, stops, Shader.TileMode.CLAMP) })

    /** [share] = how strong the picture is; [frame] = see framing(). */
    fun paint(src: Bitmap?, w: Int, h: Int, kind: Back, share: Float, frame: Pair<Float, Float> = 1f to 0.5f): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
        val fw = w.toFloat(); val fh = h.toFloat(); val far = 1.4142f
        when (kind) {
            Back.Charcoal -> c.drawColor(0xFF13161B.toInt())
            Back.Deep -> c.drawColor(DEEP_BLUE)
            Back.Ribbon -> {        // the still part; Ribbon() moves over it
                line(c, 0f, fh, intArrayOf(0xFF101827.toInt(), 0xFF080E1E.toInt(), 0xFF0C1221.toInt()), floatArrayOf(0f, 0.78f, 1f))
                radial(c, fw * 0.5f, fh * 0.5f, fw * 0.5f * far, fh * 0.5f * far, intArrayOf(0xFF15264B.toInt(), 0x0015264B), floatArrayOf(0f, 0.68f))
                line(c, 0f, fh, intArrayOf(0x55080F1D, 0x00080F1D, 0x00080E1C, 0x87080E1C.toInt()), floatArrayOf(0f, 0.32f, 0.58f, 1f))
            }
            Back.Glass -> {
                c.drawColor(0xFF0A0F1A.toInt())
                radial(c, fw * 0.5f, fh * 0.50f, fw * 0.66f, fh * 0.60f, intArrayOf(0xFF15438F.toInt(), 0xD0113066.toInt(), 0x700D1F42, 0x000A0F1A), floatArrayOf(0f, 0.34f, 0.68f, 1f))
                // The floor: darker, with the glow lying on it, and a fine line of light where it begins.
                val y = fh * HORIZON / SCREEN_H
                c.save(); c.clipRect(0f, y, fw, fh)
                c.drawColor(0xFF0A1222.toInt())
                radial(c, fw * 0.5f, y, fw * 0.60f, fh * 0.26f, intArrayOf(0xC01A4C9E.toInt(), 0x6012306B, 0x000A1222), floatArrayOf(0f, 0.45f, 1f))
                c.drawRect(0f, y, fw, fh, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, y, 0f, fh, intArrayOf(GLASS_FLOOR and 0x00FFFFFF, GLASS_FLOOR and 0xFFFFFF or (0x80 shl 24), GLASS_FLOOR, GLASS_FLOOR), floatArrayOf(0f, 0.42f, 0.78f, 1f), Shader.TileMode.CLAMP) })
                c.restore()
                c.drawRect(0f, y, fw, y + fh / 720f * 1.2f, Paint().apply { shader = LinearGradient(0f, 0f, fw, 0f, intArrayOf(0x004A8CF0, 0x734A8CF0, 0x004A8CF0), floatArrayOf(0.04f, 0.5f, 0.96f), Shader.TileMode.CLAMP) })
            }
            Back.Liquid -> c.drawColor(0xFF0A1C48.toInt())        // LiquidLight() covers it
            Back.Aurora -> c.drawColor(0xFF050812.toInt())        // the dark sky; Aurora() moves its light over it
            Back.Midnight -> radial(c, fw * 0.5f, fh * 0.42f, fw * 0.72f, fh * 0.57f, intArrayOf(0xFF354F6E.toInt(), 0xFF192636.toInt(), 0xFF11161E.toInt()), floatArrayOf(0f, 0.55f, 1f))
            Back.Grid -> {
                radial(c, fw * 0.5f, fh * 0.39f, fw * 0.5f * far, fh * 0.61f * far, intArrayOf(0xFF253241.toInt(), 0xFF14191F.toInt()), floatArrayOf(0f, 0.72f))
                val s = fw / 960f * 11f; val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2E9CB7D2 }
                var y = s / 2; while (y < fh) { var x = s / 2; while (x < fw) { c.drawCircle(x, y, s / 11f, dot); x += s }; y += s }
                line(c, 0f, fh, intArrayOf(0x2214191F, 0x9014191F.toInt(), 0xFF14191F.toInt()), floatArrayOf(0f, 0.68f, 0.94f))
            }
            else -> {
                radial(c, fw * 0.5f, fh * 0.55f, fw * 0.5f * far, fh * 0.55f * far, intArrayOf(0xFF202B3A.toInt(), 0xFF111419.toInt()), floatArrayOf(0f, 0.74f))
                val soft = kind == Back.Blur
                if (src != null) {
                    val p = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(if (soft) 0.72f else 0.74f) }) }
                    val pic = if (soft) Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) else null
                    if (pic != null) {
                        val m = 0.055f      // a little bigger than the screen: the blur has no edge
                        android.graphics.Canvas(pic).drawBitmap(src, window(src, w, h, frame), RectF(-fw * m, -fh * m, fw * (1 + m), fh * (1 + m)), p)
                        blur(pic, 4)
                        c.drawBitmap(pic, 0f, 0f, Paint().apply { alpha = (share * 255).toInt() })
                    } else c.drawBitmap(src, window(src, w, h, frame), RectF(0f, 0f, fw, fh), p.apply { alpha = (share * 255).toInt() })
                }
                if (soft) line(c, 0f, fh, intArrayOf(0xFF111419.toInt(), 0x40111419, 0x70111419, 0xFF111419.toInt()), floatArrayOf(0f, 0.35f, 0.64f, 0.94f))
                else {
                    line(c, fw, 0f, intArrayOf(0x0011151B, 0x4811151B, 0xAF11151B.toInt()), floatArrayOf(0.22f, 0.58f, 1f))
                    line(c, 0f, fh, intArrayOf(0x4010141C, 0x6711151B, 0xF511151B.toInt(), 0xFF11151B.toInt()), floatArrayOf(0f, 0.51f, 0.77f, 0.98f))
                }
            }
        }
        return out
    }

    /** The part of [src] that fills w x h (cropped to its shape), framed tighter for the pictures that need it. */
    fun window(src: Bitmap, w: Int, h: Int, frame: Pair<Float, Float>): Rect {
        val k = minOf(src.width.toFloat() / w, src.height.toFloat() / h)
        val cw = w * k / frame.first; val ch = h * k / frame.first
        val x = (src.width - w * k) / 2 + frame.second * (w * k - cw); val y = (src.height - ch) / 2
        return Rect(x.roundToInt(), y.roundToInt(), (x + cw).roundToInt(), (y + ch).roundToInt())
    }

    /** The part of [src] that fills w x h, with the spot [fx], [fy] (0..1) in its middle as far as the picture goes. */
    fun around(src: Bitmap, w: Int, h: Int, fx: Float, fy: Float): Rect {
        val k = minOf(src.width.toFloat() / w, src.height.toFloat() / h); val cw = w * k; val ch = h * k
        val x = (fx * src.width - cw / 2).coerceIn(0f, src.width - cw); val y = (fy * src.height - ch / 2).coerceIn(0f, src.height - ch)
        return Rect(x.roundToInt(), y.roundToInt(), (x + cw).roundToInt(), (y + ch).roundToInt())
    }

    /** Three soft passes in each direction = close to a real (Gaussian) blur. */
    private fun blur(b: Bitmap, r: Int) {
        val w = b.width; val h = b.height; var a = IntArray(w * h); var o = IntArray(w * h)
        b.getPixels(a, 0, w, 0, 0, w, h)
        fun pass(len: Int, lines: Int, step: Int, next: Int) {
            for (l in 0 until lines) for (i in 0 until len) {
                var rr = 0; var gg = 0; var bb = 0
                for (j in -r..r) { val p = a[l * next + (i + j).coerceIn(0, len - 1) * step]; rr += p shr 16 and 255; gg += p shr 8 and 255; bb += p and 255 }
                val k = 2 * r + 1
                o[l * next + i * step] = (255 shl 24) or ((rr + r) / k shl 16) or ((gg + r) / k shl 8) or ((bb + r) / k)
            }
            val s = a; a = o; o = s
        }
        repeat(3) { pass(w, h, 1, w); pass(h, w, w, 1) }
        b.setPixels(a, 0, w, 0, 0, w, h)
    }
}

// ---------------------------------------------------------------- card pictures

/** White logos under the cards: the box they sit in. */
internal const val NAME_W = 350f
internal const val NAME_H = 76f

/** A logo without its empty margins, sized so that long flat and short tall ones look equally big. */
@Composable
internal fun rememberLogo(u: Units, file: File, left: Boolean = false, /** Shown this much bigger than its box. */ bigger: Float = 1f): State<ImageBitmap?> {
    val k = u.pxPerUnit / u.fine * bigger
    return rememberMade("logo|$k|$left|${file.path}") { read ->
        val w = (NAME_W * k).roundToInt(); val h = (NAME_H * k).roundToInt()
        val src = read(file, w * 2, w) ?: return@rememberMade null      // [left]: starts at the left edge of its box, else centred
        val px = IntArray(src.width * src.height); src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        var l = src.width; var t = src.height; var r = -1; var b = -1
        for (y in 0 until src.height) for (x in 0 until src.width) if (px[y * src.width + x] ushr 24 > 24) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        if (r < 0) return@rememberMade null
        val shape = (r + 1f - l) / (b + 1f - t)
        val lh = minOf(kotlin.math.sqrt(16500f / shape), NAME_H - 2f, (NAME_W - 4f) / shape) * k; val lw = lh * shape
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            android.graphics.Canvas(it).drawBitmap(src, Rect(l, t, r + 1, b + 1), ((if (left) 0f else (w - lw) / 2).let { x -> RectF(x, (h - lh) / 2, x + lw, (h + lh) / 2) }), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
    }
}

/** Loads a picture that is painted once and kept (see Pics.make). */
@Composable
internal fun rememberMade(id: String, paint: ((File, Int, Int) -> Bitmap?) -> Bitmap?): State<ImageBitmap?> =
    produceState(initialValue = Pics.made(id), id, Pics.version) { value = Pics.make(id, paint) }

@Composable
private fun rememberCard(u: Units, e: SystemEntry, file: File?, w: Float): State<ImageBitmap?> {
    val px = u.px(w / u.fine).roundToInt()
    return produceState(initialValue = Pics.made(cardId(e, file, px)), e.def.id, file, px, Pics.version) { value = card(e, file, px) }
}

private fun cardId(e: SystemEntry, file: File?, w: Int) = "card|${e.def.id}|$w|${file?.path}"

/** Card pictures have a see-through margin of this many dots: turned cards keep smooth edges instead of steps. */
internal const val MARGIN = 2

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.cardImage(b: ImageBitmap) {
    val m = size.width * MARGIN / (b.width - 2 * MARGIN)
    drawImage(b, IntOffset.Zero, IntSize(b.width, b.height), IntOffset((-m).roundToInt(), (-m).roundToInt()), IntSize((size.width + 2 * m).roundToInt(), (size.height + 2 * m).roundToInt()))
}

private var blackCards = HashMap<Int, ImageBitmap>()
private fun blackCard(w: Int): ImageBitmap = blackCards.getOrPut(w) {
    val h = (w * 0.75f).roundToInt(); val r = w * ROUND / CARD_W; val m = MARGIN.toFloat()
    Bitmap.createBitmap(w + 2 * MARGIN, h + 2 * MARGIN, Bitmap.Config.ARGB_8888).also {
        android.graphics.Canvas(it).drawRoundRect(RectF(m, m, m + w, m + h), r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() })
    }.asImageBitmap()
}

/** A system's card, [w] wide: its picture with round corners and a fine edge already in it (nothing to clip while moving). */
private suspend fun card(e: SystemEntry, file: File?, w: Int): ImageBitmap? = Pics.make(cardId(e, file, w)) { read ->
    val h = (w * 0.75f).roundToInt(); val r = w * ROUND / CARD_W
    val frame = framing(e.def.id, file?.path?.contains("/mine/") == true)
    val out = Bitmap.createBitmap(w + 2 * MARGIN, h + 2 * MARGIN, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out).apply { translate(MARGIN.toFloat(), MARGIN.toFloat()) }
    val all = RectF(0f, 0f, w.toFloat(), h.toFloat()); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val src = file?.let { read(it, (w * frame.first).toInt(), (h * frame.first).toInt()) }
    if (src != null) {
        val from = RectF(Scene.window(src, w, h, frame))
        p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(from, all, Matrix.ScaleToFit.FILL) }) }
        c.drawRoundRect(all, r, r, p)
    } else {
        // No picture: the name on a dark card.
        p.color = 0xFF1B2030.toInt(); c.drawRoundRect(all, r, r, p)
        p.color = 0xFFF5F7FC.toInt(); p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.DEFAULT_BOLD; p.textSize = h * 0.14f
        val tw = p.measureText(e.def.name); if (tw > w * 0.86f) p.textSize *= w * 0.86f / tw
        c.drawText(e.def.name, w / 2f, h / 2f + p.textSize * 0.35f, p)
    }
    val l = w / CARD_W
    c.drawRoundRect(RectF(l / 2, l / 2, w - l / 2, h - l / 2), r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = l; color = 0x48C5D6EF })
    out
}

/** Start-up: the first card, ready before the screen is. */
internal suspend fun preloadCard(e: SystemEntry, file: File?, u: Units) { card(e, file, u.px(BIG_W).roundToInt()) }

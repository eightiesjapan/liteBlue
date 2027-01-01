package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.em
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

// The game lists of the Orbit and Rail themes (sizes and angles partly from the "Game List Preview" page). liteBlue's own list (Single) is GameBrowser in Screens.kt.

enum class GameStyle(val label: String, /** Second line: its keys, or what it shows. */ val keys: String, val line: String) {
    Wheel("Wheel", "Up / Down", "Covers turn on a wheel, with the video and the name beside it."),
    SpotlightArt("Spotlight", "Image", "The game's picture fills the screen, with no video. The covers wait in a strip below."),
    Spotlight("Spotlight", "Video", "The video fills the screen. The covers wait in a strip below."),
    Shelf("Shelf", "Left / Right", "Covers stand on edge, the chosen one faces you. Up or Down plays its video."),
    Row("Cover row", "Left / Right", "A big cover in the middle. Up or Down plays its video."),
    Ring("Ring", "Left / Right", "Covers stand in a circle, like Orbit's systems. Up or Down plays the video."),
    Grid("Grid", "All directions", "Many covers at once. The quickest way through a long list."),
    Bubbles("Bubbles", "All directions", "Ten games on a page, each in its own bubble. Swipe up or down for the next page."),
    TitlesCover("Title list", "Image", "All names from A to Z, with the big cover beside them."),
    TitlesVideo("Title list", "Video", "All names from A to Z, with the video beside them."),
    Titles("Title list", "Image and text", "All names from A to Z, with a picture, the cover and the story. Left or Right plays the video."),
    Boxes("3D boxes", "Left / Right", "Real cases on the floor. X turns one round to read its back, Up or Down turns it in your hand."),
    Tiles("Tiles", "Left / Right", "The game's picture opens wide, the other covers stand beside it. Up or Down plays its video."),
    Blade("Open blade", "Left / Right", "Slanted pictures side by side. The chosen one opens in the middle, with its cover. Up or Down plays its video."),
    Cut("Big cut", "Up / Down", "A big slanted picture with the cover, and all names beside it. Left or Right plays the video."),
    Steps("Steps", "Up / Down", "Every game is a slanted step, the chosen one opens. Left or Right plays its video."),
    Gate("Gate", "Left / Right", "Covers circle a glowing gate that shows the game in front. Up or Down plays its video inside."),
    Flight("Time flight", "Left / Right", "Fly from game to game, the newest first. L1 and R1 jump to another year, Up or Down plays the video."),
    Light("Circle of light", "Left / Right", "One game at a time beside a circle of seven lights. No video."),
    Single("Panorama", "Left / Right", "One cover over full-screen art, like in the Panorama theme."),
    Desk("Shelf and monitor", "Left / Right", "The games stand on a shelf over the desk. Only in the Home computer theme.");

    /** Many games side by side: the position is only used for the name and the art behind them. */
    val flat get() = this == Grid || this == Bubbles
    val spot get() = this == Spotlight || this == SpotlightArt
    val titles get() = this == TitlesCover || this == TitlesVideo || this == Titles
    /** Up / down moves through the games, left / right switches the video. */
    val upright get() = this == Wheel || this == Cut || this == Steps || titles
    /** The three from the Blades theme. */
    val slanted get() = this == Blade || this == Cut || this == Steps
    /** The three that stand in space (Portal, Time machine, Emotion). */
    val deep get() = this == Gate || this == Flight || this == Light
    companion object { /** To choose from. */ val all = entries - Desk }
    /** Label for a place without a second line: two styles can share their first name. */
    val full get() = if (spot || titles) "$label: ${keys.lowercase()}" else label
}

/** A game list in the style the user chose for this theme. */
@Composable
internal fun GameList(u: Units, games: List<Game>, entry: SystemEntry, focus: () -> Int, fade: () -> Float) {
    val s = LocalLook.current.list
    if (s == GameStyle.Single) GameBrowser(u, games, { entry }, focus, { entry.def.name }, fade = fade)
    else if (s == GameStyle.Desk) GameDesk(u, games, { entry }, focus, false, fade)
    else key(s, entry.def.folder) { CoverList(u, games, { entry }, s, focus, false, fade) }
}

/** The Faves tab in the same style: games of many systems, so each one says which system it is from. */
@Composable
internal fun FaveList(u: Units, games: List<Game>, entryOf: (Int) -> SystemEntry, focus: () -> Int) {
    val s = LocalLook.current.list
    if (s == GameStyle.Single) GameBrowser(u, games, entryOf, focus, { "" }, corner = false, asList = true)
    else if (s == GameStyle.Desk) GameDesk(u, games, entryOf, focus, true) { 1f }
    else key(s) { CoverList(u, games, entryOf, s, focus, true) { 1f } }
}

// ---------------------------------------------------------------- sizes and places

/** Where a card sits: centre, size, turn, brightness. */
private class Spot(val x: Float, val y: Float, val scale: Float, val turn: Float, val bright: Float, val tilt: Float = 0f, val alpha: Float = 1f)

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

private val shapes = HashMap<String, Float>()
/** The usual cover shape of a system (width / height), from a few of its covers: N64 boxes lie flat, most others stand. */
private fun shapeOf(root: File?, id: String): Float {
    shapes["$id|${Pics.version}"]?.let { return it }
    val all = File(File(root ?: return 0.75f, id), "box2d").listFiles()?.sortedBy { it.name } ?: return 0.75f
    if (all.isEmpty()) return 0.75f
    val some = (0 until minOf(5, all.size)).mapNotNull { i ->
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(all[i * all.size / minOf(5, all.size)].path, o)
        if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else null
    }.sorted()
    return (some.getOrNull(some.size / 2) ?: 0.75f).coerceIn(0.6f, 1.5f).also { shapes["$id|${Pics.version}"] = it }
}

/** Faves mix standing and lying covers: a square place treats both the same. All of one kind: that kind's shape. */
private fun shapeOf(root: File?, systems: List<SystemEntry>): Float {
    val all = systems.map { it.def.media }.distinct().map { shapeOf(root, it) }
    val lo = all.minOrNull() ?: return 0.75f; val hi = all.max()
    return if (hi / lo < 1.3f) all.sorted()[all.size / 2] else 0.95f
}

private const val STRIP_X = 40f
private const val FRAME_X = 478f; private const val FRAME_Y = 150f; private const val FRAME_W = 442f; private const val FRAME_H = 331.5f     // Wheel's video

/** All places of one list, worked out once from its cover shape. */
private class Plan(val style: GameStyle, shape: Float, val n: Int) {
    val h: Float; val w: Float
    /** The widest a cover may get: some room for covers wider than most of this system's. */
    val maxW: Float
    init {
        val area = when (style) { GameStyle.Wheel -> 72000f; GameStyle.Spotlight, GameStyle.SpotlightArt -> 15800f; GameStyle.TitlesCover -> 150000f; GameStyle.Shelf, GameStyle.Ring -> 88000f; GameStyle.Grid -> 24500f; GameStyle.Titles -> 14500f; else -> 112000f }
        val top = when (style) { GameStyle.Wheel -> 330f to 330f; GameStyle.Spotlight, GameStyle.SpotlightArt -> 170f to 150f; GameStyle.TitlesCover -> FRAME_W to 460f; GameStyle.Shelf, GameStyle.Ring -> 380f to 366f; GameStyle.Grid -> 196f to 194f; GameStyle.Titles -> 140f to 142f; else -> 430f to 400f }
        val hh = minOf(sqrt(area / shape), top.second, top.first / shape); h = hh; w = hh * shape
        maxW = if (style == GameStyle.TitlesCover) FRAME_W else w * 1.18f
    }
    private val step = if (style.spot) w + 17f else w * 0.72f + 18f
    private val fits = if (style.spot) floor((SCREEN_W - 2 * STRIP_X - w) / step).toInt() + 1 else 0      // covers side by side
    /** Ring: how many covers stand on each half of the circle. */
    private val half = minOf(n / 2f, 8f)
    val left = when (style) { GameStyle.Spotlight, GameStyle.SpotlightArt -> 1; GameStyle.Ring -> 8; GameStyle.Shelf -> 4; else -> 3 }
    val right = if (style.spot) ceil(SCREEN_W / step).toInt() else left
    /** Grid: covers next to each other. */
    val cols = floor((SCREEN_W - 2 * STRIP_X + 18f) / (w * 1.12f + 18f)).toInt().coerceIn(3, 6)
    /** Long lists go round; short ones stand still at their ends, so no game shows up twice. */
    val loop = !style.flat && !style.titles && n > left + right + 1
    /** A short list still closes the ring. */
    fun away(i: Int, at: Float): Float { val d = i - at; return if (style != GameStyle.Ring || loop) d else d - n * floor((d + n / 2f) / n) }
    private fun angle(k: Int) = Math.PI.toFloat() * Math.pow((k / half).coerceAtMost(1f).toDouble(), 0.6).toFloat()

    fun spot(i: Int, at: Float, open: Float): Spot {
        val d = away(i, at); val a = abs(d); val c = a.coerceAtMost(1f); val side = sign(d)
        return when (style) {
            GameStyle.Wheel -> {
                val t = d * 0.30f * mix(0.45f, 1f, open)
                Spot(-150f + 430f * cos(t) - 130f * (1f - open), SCREEN_H / 2 + 640f * sin(t), mix(1f, 0.64f, c) - 0.045f * (a - 1f).coerceIn(0f, 4f), d * 5f, mix(1f, 0.62f, c) - 0.1f * (a - 1f).coerceIn(0f, 2f))
            }
            GameStyle.Spotlight, GameStyle.SpotlightArt -> {
                val off = if (loop) d else i - at.coerceIn(0f, (n - fits).coerceAtLeast(0).toFloat())
                Spot(STRIP_X + w / 2 + 9f + off * step + sign(d) * c * 9f, 556f + (1f - open) * (90f + 25f * a), mix(1f, 0.87f, c), 0f, mix(1f, 0.66f, c))
            }
            GameStyle.Shelf -> Spot(SCREEN_W / 2 + side * (if (a < 1f) a * (w * 0.80f + 26f) else w * 0.80f + 26f + (a - 1f) * (w * 0.52f + 18f)) * mix(0.5f, 1f, open), 308f + 8f * c,
                mix(1f, 0.79f, c), 0f, if (a < 1f) mix(1f, 0.76f, c) else mix(0.76f, 0.50f, (a - 1f).coerceAtMost(1f)), -side * (if (a < 1f) 24f * a else 24f + 9f * (a - 1f).coerceAtMost(1f)))
            GameStyle.Ring -> {
                val k = floor(a).toInt(); val t = side * mix(angle(k), angle(k + 1), a - k) * mix(0.3f, 1f, open)
                val near = ((1f + cos(t)) / 2f).coerceIn(0f, 1f)
                Spot(SCREEN_W / 2 + 403f * sin(t), 238f + 94f * cos(t), 0.28f + 0.72f * Math.pow(near.toDouble(), 2.2).toFloat(), 0f, 0.42f + 0.58f * near * near * near, -22f * sin(t), if (loop) ((half + 0.5f - a) * 2f).coerceIn(0f, 1f) else 1f)
            }
            else -> Spot(SCREEN_W / 2 + side * (if (a < 1f) a * (w * 0.86f + 22f) else w * 0.86f + 22f + (a - 1f) * step) * mix(0.55f, 1f, open), 306f, mix(1f, 0.72f, c), 0f, mix(1f, 0.6f, c))
        }
    }
}

// ---------------------------------------------------------------- the list

@Composable
private fun CoverList(u: Units, games: List<Game>, entryOf: (Int) -> SystemEntry, style: GameStyle, focus: () -> Int, faves: Boolean, fade: () -> Float) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val root = remember { ctx.getExternalFilesDir("media") }
    val n = games.size
    val plan = remember(style, games, Pics.version) { Plan(style, if (faves) shapeOf(root, games.indices.map(entryOf)) else shapeOf(root, entryOf(0).def.media), n) }
    fun wrap(i: Int) = Math.floorMod(i, n)

    // Virtual position, as on the systems screen: going round is one step like any other (short lists: the real one).
    val f = focus().coerceIn(0, n - 1)
    val target = remember(games, plan.loop) { mutableIntStateOf(f) }
    val dir = remember(games) { mutableIntStateOf(1) }
    val pos = remember(games, plan.loop) { Animatable(f.toFloat(), 0.0005f) }
    val scope = rememberCoroutineScope()
    if (wrap(target.intValue) != f) {
        var dl = f - wrap(target.intValue)
        if (plan.loop) { if (dl > n / 2) dl -= n; if (dl < -(n - 1) / 2) dl += n }
        dir.intValue = if (dl > 0) 1 else -1
        target.intValue += dl
        if (abs(dl) > (if (style.flat) 1 else 3) && (plan.loop || style.flat || style == GameStyle.Ring || style.titles)) { val to = target.intValue; scope.launch { pos.snapTo((to - dir.intValue).toFloat()) } }      // letter jump
    }
    val v = target.intValue
    LaunchedEffect(games, plan.loop, v) { pos.animateTo(v.toFloat(), look.listMove) }
    val still = look.motion == Motion.None
    val at: () -> Float = remember(still, pos) { { if (still) pos.value.roundToInt().toFloat() else pos.value } }
    val base by remember(at) { derivedStateOf { floor(at()).toInt() } }
    val open: () -> Float = { if (look.full) fade() else 1f }

    val files = remember(games, Pics.version) { HashMap<Int, GameFiles>() }
    fun filesAt(i: Int) = files.getOrPut(wrap(i)) { filesOf(root, entryOf(wrap(i)), games[wrap(i)]) }
    fun real(i: Int) = plan.loop || i in 0 until n
    val near = listOf(base, base + 1, v - 1, v, v + 1).distinct().filter(::real)
    val ahead = if (dir.intValue > 0) base + 1 else base

    // The clip starts once the list has stopped; the one being left plays on until it has faded away.
    // Wheel and the two "video" styles: by themselves (page 1 = off). Shelf, Ring, Row, Titles: page 1 = on. Grid and the two "image" styles: never.
    val sample = u.k < 1f
    val joined = look.joined && !faves || look.theme == Theme.Emotion && !sample      // Emotion: Recent and Faves too are drawn under the app
    val big = style == GameStyle.Row || style == GameStyle.Shelf || style == GameStyle.Ring
    val asked = big || style == GameStyle.Titles || style == GameStyle.Tiles || style.slanted || style.deep
    val wanted = look.theme != Theme.Emotion && !style.flat && style != GameStyle.Light && style != GameStyle.Boxes && style != GameStyle.SpotlightArt && style != GameStyle.TitlesCover && (Nav.page == 1) == asked && !Nav.details && (!sample || u.k > 0.4f)
    var playing by remember(games) { mutableStateOf<Int?>(null) }
    LaunchedEffect(games, v, wanted) {
        if (!wanted) { playing = null; return@LaunchedEffect }
        if (playing != v) { delay(if (still) 300 else 480); playing = v }
    }

    Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = if (joined) 1f else ease(fade().coerceIn(0f, 1f)) }.then(if (joined) Modifier else Modifier.background(C.canvas))) {
        if (style.spot) {
            for (i in near) key(i) {
                Box(Modifier.fillMaxSize().zIndex(if (i == ahead) 1f else 0f).graphicsLayer { alpha = crossfade(i - at(), dir.intValue) }.background(C.canvas), contentAlignment = Alignment.Center) {
                    Art(u, filesAt(i).back, SCREEN_W, SCREEN_H)
                    if (i == playing) filesAt(i).video?.let { Clip(u, it, SCREEN_W, SCREEN_H, fill = true, sound = !sample) }
                }
            }
            Box(Modifier.fillMaxSize().zIndex(2f).background(Brush.verticalGradient(0f to Color(0x59111419), 0.22f to Color(0x00111419), 0.42f to Color(0x14111419), 0.62f to Color(0xBF111419), 0.80f to Color(0xF2111419), 1f to C.canvas)))
        } else if (style != GameStyle.Blade && style != GameStyle.Steps && !style.deep) GameBacks(u, near, ahead, { filesAt(it).back }, { dir.intValue }, at)

        Box(Modifier.fillMaxSize().zIndex(3f)) {
            if (style == GameStyle.Boxes) {
                // Details = the back of the case itself.
                GameBoxes(u, games, entryOf, f, touch = !sample, faves, root, { filesAt(it) }, open)
                val names by animateFloatAsState(if (Nav.details && !sample) 0f else 1f, tween(180), label = "names")
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = names }) { for (i in listOf(base, base + 1).filter(::real)) key("name$i") { NameOf(u, games[wrap(i)], entryOf(wrap(i)), root, style, look.full, faves) { i - at() } } }
            } else if (style.deep) {
                val l = ListOf(games, entryOf, f, !sample, faves, { filesAt(it) }, root, playing != null, !sample, open)
                if (style == GameStyle.Gate) GameGate(u, l, entryOf(0), fade) else if (style == GameStyle.Light) GameLight(u, l) else GameFlight(u, l, entryOf(0))
            } else if (!Nav.details && style == GameStyle.Tiles) {
                GameTiles(u, games, f, touch = !sample, faves, { filesAt(it) }, playing != null, !sample, open)
                for (i in listOf(base, base + 1).filter(::real)) key("info$i") { TileInfo(u, games[wrap(i)], entryOf(wrap(i)), root, faves, look.full, open) { i - at() } }
            } else if (!Nav.details && style.slanted) {
                val l = ListOf(games, entryOf, f, !sample, faves, { filesAt(it) }, root, playing != null, !sample, open)
                when (style) { GameStyle.Blade -> GameBlades(u, l); GameStyle.Cut -> GameCut(u, l); else -> GameSteps(u, l) }
            } else if (!Nav.details) {
                if (style == GameStyle.Grid) GridCovers(u, games, plan, f, look.motion, { filesAt(it).cover })
                else if (style == GameStyle.Bubbles) GameBubbles(u, games, f, touch = !sample, faves, { filesAt(it) }, open)
                else if (style.titles) TitleRows(u, games, f, look.motion)
                else if (look.motion == Motion.Fade) {
                    // Two whole sets of covers, each standing still, fading over each other.
                    for (p in 0..1) key(p) {
                        val c = remember(at) { derivedStateOf { floor(at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
                        Box(Modifier.fillMaxSize().zIndex(if (c.value == ahead) 0.2f else 0.1f).graphicsLayer { alpha = crossfade(c.value - at(), dir.intValue) }) {
                            Covers(u, games, plan, c.value, { filesAt(it).cover }, open) { c.value.toFloat() }
                        }
                    }
                } else Covers(u, games, plan, base, { filesAt(it).cover }, open, at)
                if (style == GameStyle.TitlesCover) TitleCover(u, games, plan, near, ahead, { filesAt(it).cover }, open, at)
                if (style == GameStyle.Wheel || style == GameStyle.Titles || style == GameStyle.TitlesVideo) WheelFrame(u, if (style == GameStyle.TitlesVideo) TITLES_CY - FRAME_H / 2 else FRAME_Y, near, ahead, { filesAt(it) }, playing, !sample, { dir.intValue }, open, at)
                if (big) playing?.let { p -> filesAt(p).video?.let { file -> key(p) { BigVideo(u, file, if (style == GameStyle.Ring) 328f else 306f, !sample) { p - at() } } } }
                if (style != GameStyle.Bubbles && (!style.titles || style == GameStyle.Titles)) for (i in listOf(base, base + 1).filter(::real)) key("name$i") { if (style == GameStyle.Titles) About(u, games[wrap(i)], entryOf(wrap(i)), root, plan, filesAt(i).cover, faves) { i - at() } else NameOf(u, games[wrap(i)], entryOf(wrap(i)), root, style, look.full, faves) { i - at() } }
            }
        }
    }
    // Always at the top, where the list leaves room: over the open tile, over the left edge of the picture or video, or opposite the clock.
    JumpLetter(u, when (style) { GameStyle.Tiles -> 306f; GameStyle.Spotlight, GameStyle.SpotlightArt -> 77f; GameStyle.Cut -> 290f; GameStyle.Wheel, GameStyle.TitlesCover, GameStyle.TitlesVideo, GameStyle.Titles -> FRAME_X + 29f; else -> SCREEN_W / 2 })
    if (Nav.details && style != GameStyle.Boxes) { GameDetails(u, games[f], entryOf(f), filesAt(v), root); return }
    if (style == GameStyle.Bubbles) {
        // Its name on the bottom line, in the corner design like the system on the right; as wide as that one leaves room.
        val ruler = androidx.compose.ui.text.rememberTextMeasurer()
        val right = "${entryOf(f).def.name}   ${f + 1} / $n"
        val room = if (faves) 600f else remember(u, right.length, f / 10) { SCREEN_W - 150f - ruler.measure(right, style(u, 20f, FontWeight.SemiBold)).size.width / u.px(1f) }
        Corner(u, top = false, alpha = fade, left = true) { color, weight ->
            BasicText(games[f].name, Modifier.widthIn(max = u.dp(room)), style = style(u, 20f, weight, color, shadow = look.corners == Corners.NoBox), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    // The two in space have the system's logo at the top; Time flight counts by year.
    val place = if (style == GameStyle.Flight && !sample) YearList.known(games)?.rank?.getOrNull(f) ?: f else f
    if (!faves && style != GameStyle.Light) Corner(u, top = false, alpha = fade) { color, weight -> CornerText(u, (if (style.deep) "" else "${entryOf(f).def.name}   ") + "${place + 1} / $n", color, weight) }
}

@Composable
private fun Art(u: Units, file: File?, w: Float, h: Float) {
    val pic by rememberPic(file, u.px(w / u.fine).roundToInt(), u.px(h / u.fine).roundToInt())
    pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
}

/** Behind the covers: the theme's background, with the game's own art where the theme shows art. */
@Composable
private fun GameBacks(u: Units, near: List<Int>, ahead: Int, art: (Int) -> File?, dir: () -> Int, at: () -> Float) {
    val kind = LocalLook.current.back
    val w = u.px(SCREEN_W / u.fine).roundToInt(); val h = u.px(SCREEN_H / u.fine).roundToInt()
    if (kind != Back.Blur && kind != Back.Sharp) {
        val pic by rememberMade("back|$kind|$w") { _ -> Scene.paint(null, w, h, kind, 1f) }
        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        if (kind == Back.Ribbon) Ribbon(u)
        if (kind == Back.Aurora) Aurora(u)
        if (kind == Back.Liquid) LiquidLight(u)
        return
    }
    val soft = kind == Back.Blur
    val pw = if (soft) 120 else w; val ph = if (soft) 90 else h
    for (i in near) key(i) {
        val file = art(i)
        val pic by rememberMade("gback|$kind|$w|${file?.path}") { read -> Scene.paint(file?.let { read(it, pw, ph) }, pw, ph, kind, if (soft) 0.43f else 0.40f) }
        pic?.let { Image(it, null, Modifier.fillMaxSize().zIndex(if (i == ahead) 1f else 0f).graphicsLayer { alpha = crossfade(i - at(), dir()) }, contentScale = ContentScale.FillBounds) }
    }
}

/** Wheel: the video (or the game's picture until it plays) in a fixed frame on the right. */
@Composable
private fun WheelFrame(u: Units, y: Float, near: List<Int>, ahead: Int, files: (Int) -> GameFiles, playing: Int?, sound: Boolean, dir: () -> Int, open: () -> Float, at: () -> Float) {
    val shadow = remember(u) { Pics.glow(u.px(FRAME_W).roundToInt(), u.px(FRAME_H).roundToInt(), u.px(14f), u.px(22f), 0xFF05070B.toInt()) }
    Box(Modifier.offset(u.dp(FRAME_X), u.dp(y)).size(u.dp(FRAME_W), u.dp(FRAME_H)).graphicsLayer { translationX = (1f - open()) * u.px(120f) }
        .drawBehind { val pad = (shadow.width - size.width) / 2f; drawImage(shadow, Offset(-pad, -pad + u.px(11f)), alpha = 0.7f) }) {
        val shape = RoundedCornerShape(u.dp(14f))
        Box(Modifier.fillMaxSize().clip(shape).background(C.panel)) {
            for (i in near) key(i) {
                Box(Modifier.fillMaxSize().zIndex(if (i == ahead) 1f else 0f).graphicsLayer { alpha = crossfade(i - at(), dir()) }.background(C.panel), contentAlignment = Alignment.Center) {
                    val g = files(i)
                    Art(u, g.back, FRAME_W, FRAME_H)
                    if (i == playing && g.video != null) {
                        var ready by remember { mutableStateOf(false) }
                        val dark by animateFloatAsState(if (ready) 1f else 0f, tween(200), label = "dark")
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = dark }.background(Color.Black))
                        Clip(u, g.video, FRAME_W, FRAME_H, { ready = true }, sound = sound)
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().border(u.dp(1.4f), Color(0x8CDDE8F8), shape))
    }
}

/** Row, Shelf, Ring: the clip takes the place of the big cover. */
@Composable
private fun BigVideo(u: Units, file: File, cy: Float, sound: Boolean, d: () -> Float) {
    val shape = RoundedCornerShape(u.dp(14f)); val w = 556f; val h = 417f
    var ready by remember { mutableStateOf(false) }
    val show by animateFloatAsState(if (ready) 1f else 0f, tween(220), label = "video")
    Box(Modifier.offset(u.dp((SCREEN_W - w) / 2), u.dp(cy - h / 2)).size(u.dp(w), u.dp(h)).zIndex(5f).graphicsLayer { alpha = (1f - 2.4f * abs(d())).coerceIn(0f, 1f) * (0.02f + 0.98f * show) }
        .clip(shape).background(Color.Black).border(u.dp(1.4f), Color(0x8CDDE8F8), shape), contentAlignment = Alignment.Center) {
        Clip(u, file, w, h, { ready = true }, sound = sound)
    }
}

// ---------------------------------------------------------------- covers

@Composable
private fun Covers(u: Units, games: List<Game>, plan: Plan, base: Int, cover: (Int) -> File?, open: () -> Float, at: () -> Float) {
    val n = games.size
    // Who is in front of whom: changes only when the position passes a half, not every frame.
    val order = remember(at) { derivedStateOf { floor(at() * 2f) / 2f + 0.25f } }
    val shadow = remember(u) { Pics.glow(SHADOW, SHADOW, SHADOW * 0.05f, SHADOW * 0.08f, 0xFF05070B.toInt()) }
    Box(Modifier.fillMaxSize()) {
        for (i in if (plan.loop) base - plan.left..base + 1 + plan.right else 0 until n) key(i) {
            val g = games[Math.floorMod(i, n)]
            CoverCard(u, cover(i), g.name, plan, shadow, { -abs(plan.away(i, order.value)) }, { plan.spot(i, at(), open()) }) { plan.away(i, at()) }
        }
    }
}

private const val TITLES_CY = 358f          // the middle of the space between clock and corner label

/** Title list with image: one big cover beside the names. */
@Composable
private fun TitleCover(u: Units, games: List<Game>, plan: Plan, near: List<Int>, ahead: Int, cover: (Int) -> File?, open: () -> Float, at: () -> Float) {
    val shadow = remember(u) { Pics.glow(SHADOW, SHADOW, SHADOW * 0.05f, SHADOW * 0.08f, 0xFF05070B.toInt()) }
    val full = LocalLook.current.full
    Box(Modifier.fillMaxSize()) {
        for (i in near) key(i) {
            CoverCard(u, cover(i), games[Math.floorMod(i, games.size)].name, plan, shadow, { if (i == ahead) 1f else 0f }, {
                val d = i - at(); val a = abs(d)
                Spot(FRAME_X + FRAME_W / 2 + (1f - open()) * 120f, TITLES_CY + (if (full) d * 60f else 0f), 1f - (if (full) 0.08f * a.coerceAtMost(1f) else 0f), 0f, 1f, 0f, ease((1f - 1.25f * a).coerceIn(0f, 1f)))
            }) { 0f }
        }
    }
}

/** Grid: two rows at a time; the page moves one row when the focus leaves it. */
@Composable
private fun GridCovers(u: Units, games: List<Game>, plan: Plan, f: Int, motion: Motion, cover: (Int) -> File?) {
    val cols = plan.cols; val rows = (games.size + cols - 1) / cols; val row = f / cols
    Nav.gridCols = cols
    val top = remember(games) { mutableIntStateOf((if (row == rows - 1) row - 1 else row).coerceAtLeast(0)) }
    if (row < top.intValue) top.intValue = row else if (row > top.intValue + 1) top.intValue = row - 1
    val scroll by animateFloatAsState(top.intValue.toFloat(), if (motion == Motion.None) snap() else spring(dampingRatio = 0.9f, stiffness = 260f), label = "rows")
    val shadow = remember(u) { Pics.glow(SHADOW, SHADOW, SHADOW * 0.05f, SHADOW * 0.08f, 0xFF05070B.toInt()) }
    val step = (SCREEN_W - 2 * STRIP_X) / cols
    for (r in (top.intValue - 1).coerceAtLeast(0)..minOf(rows - 1, top.intValue + 2)) for (c in 0 until cols) {
        val i = r * cols + c
        if (i < games.size) key(i) {
            val on by animateFloatAsState(if (i == f) 1f else 0f, if (motion == Motion.None) snap() else tween(if (motion == Motion.Fade) 200 else 160), label = "focus")
            CoverCard(u, cover(i), games[i].name, plan, shadow, { if (i == f) 1f else 0f }, {
                val y = r - scroll
                Spot(STRIP_X + step * (c + 0.5f), 198f + 214f * y, 1f + (if (motion == Motion.Full) 0.10f else 0.06f) * on, 0f, 0.68f + 0.32f * on, 0f, (1f - maxOf(-y, y - 1f, 0f) * 1.8f).coerceIn(0f, 1f))
            }) { 1f - on }
        }
    }
}

/** Titles: the names, A to Z; a blue letter marks where each one starts. */
@Composable
private fun TitleRows(u: Units, games: List<Game>, f: Int, motion: Motion) {
    val rowH = 50f; val y0 = 92f; val view = 550f; val fits = 11
    val top = (f - fits / 2).coerceIn(0, (games.size - fits).coerceAtLeast(0))
    val spec = if (motion == Motion.None) snap<Float>() else spring(dampingRatio = 0.95f, stiffness = 420f)
    val scroll by animateFloatAsState(top.toFloat(), spec, label = "titles")
    val bar by animateFloatAsState(f.toFloat(), spec, label = "bar")
    val from by remember { derivedStateOf { floor(scroll).toInt() } }
    fun letter(g: Game) = g.sort.firstOrNull()?.let { if (it.isLetter()) it.uppercaseChar() else '#' } ?: '#'
    Box(Modifier.offset(u.dp(28f), u.dp(y0)).size(u.dp(426f), u.dp(view)).clipToBounds()) {
        val shape = RoundedCornerShape(u.dp(12f))
        Box(Modifier.offset(u.dp(34f), u.dp(2f)).size(u.dp(390f), u.dp(rowH - 4f)).graphicsLayer { translationY = (bar - scroll) * u.px(rowH) }
            .clip(shape).background(Color(0x332C7BFF)).border(u.dp(1.6f), C.blue, shape))
        for (i in (from - 1).coerceAtLeast(0)..minOf(games.size - 1, from + fits + 1)) key(i) {
            val g = games[i]; val on = i == f
            Box(Modifier.size(u.dp(426f), u.dp(rowH)).graphicsLayer {
                val y = i - scroll; translationY = y * u.px(rowH)
                alpha = (1f - maxOf(-y, y - (fits - 1), 0f)).coerceIn(0f, 1f)
            }) {
                if (i == 0 || letter(games[i - 1]) != letter(g)) BasicText(letter(g).toString(), Modifier.align(Alignment.CenterStart).offset(x = u.dp(8f)), style = style(u, 18f, FontWeight.Bold, color = Color(0xFF6FB0FF)))
                BasicText(g.name, Modifier.align(Alignment.CenterStart).padding(start = u.dp(50f)).width(u.dp(360f)),
                    style = style(u, if (g.name.length > 32) 20f else 23f, if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) Color.White else Color(0xFFCBD5E2)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Titles: the cover, the facts and the first lines of the story, under the video. */
@Composable
private fun About(u: Units, g: Game, e: SystemEntry, root: File?, plan: Plan, cover: File?, faves: Boolean, d: () -> Float) {
    // Only the start of the story: laying out a long one costs a frame.
    val about by produceState<Pair<String, String>?>(null, g.path, Pics.version) { value = withContext(Dispatchers.IO) { infoOf(root, e, g).let { i -> (if (faves) listOfNotNull(e.def.name, i?.year).joinToString("  •  ") else facts(i)) to (i?.description?.take(400)?.replace(Regex("\\s+"), " ")?.take(230) ?: "") } } }
    val k = u.pxPerUnit / u.fine; val bw = (plan.w * 1.1f * k).roundToInt(); val bh = (plan.h * k).roundToInt()
    val pic by rememberMade("cover|$bw|$bh|${cover?.path ?: g.name}") { read -> paintCover(cover?.let { read(it, bw, bh) }, g.name, bw, bh, (plan.w * k).roundToInt(), k) }
    Box(Modifier.offset(u.dp(FRAME_X), u.dp(FRAME_Y + FRAME_H + 20f)).size(u.dp(FRAME_W), u.dp(146f)).graphicsLayer { alpha = ease(((0.48f - abs(d())) / 0.48f).coerceIn(0f, 1f)) }) {
        val b = pic; val w = if (b != null) (b.width - 2 * MARGIN) / k else plan.w
        if (b != null) Image(b, null, Modifier.size(u.dp(b.width / k), u.dp(b.height / k)), contentScale = ContentScale.FillBounds)
        Column(Modifier.offset(x = u.dp(w + 20f)).width(u.dp(FRAME_W - w - 20f))) {
            BasicText(about?.first ?: "", style = style(u, 19f, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(about?.second ?: "", Modifier.padding(top = u.dp(6f)), style = style(u, 18f, color = Color(0xFFC3CFDE)).copy(lineHeight = u.sp(25f)), maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

private const val SHADOW = 240

@Composable
private fun CoverCard(u: Units, file: File?, name: String, plan: Plan, shadow: ImageBitmap, z: () -> Float, spot: () -> Spot, d: () -> Float) {
    val k = u.pxPerUnit / u.fine
    val bw = (plan.maxW * k).roundToInt(); val bh = (plan.h * k).roundToInt()
    val pic by rememberMade("cover|$bw|$bh|${file?.path ?: name}") { read -> paintCover(file?.let { read(it, bw, bh) }, name, bw, bh, (plan.w * k).roundToInt(), k) }
    val b = pic ?: return
    val w = (b.width - 2 * MARGIN) / k; val h = (b.height - 2 * MARGIN) / k
    val r = minOf(8f, h * 0.05f)
    Box(Modifier
        .layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0, z()) } }
        .offset(u.dp(-w / 2), u.dp(-h / 2)).size(u.dp(w), u.dp(h))
        .graphicsLayer {
            val s = spot()
            translationX = u.px(s.x); translationY = u.px(s.y); scaleX = s.scale; scaleY = s.scale; rotationZ = s.turn; rotationY = s.tilt
            cameraDistance = u.px(SCREEN_W * 0.95f) / 72f
            alpha = s.alpha; compositingStrategy = CompositingStrategy.ModulateAlpha
            if (s.x < -220f || s.x > SCREEN_W + 220f || s.y < -220f || s.y > SCREEN_H + 220f) alpha = 0f
        }
        .drawBehind {
            val pad = (shadow.width - SHADOW) / 2f / SHADOW
            drawImage(shadow, dstOffset = IntOffset((-pad * size.width).roundToInt(), (-pad * size.height + u.px(8f)).roundToInt()),
                dstSize = IntSize((size.width * (1 + 2 * pad)).roundToInt(), (size.height * (1 + 2 * pad)).roundToInt()), alpha = 0.75f)
            drawRoundRect(Color(0xFF05070B), cornerRadius = CornerRadius(u.px(r)))        // a dimmer cover = more of this
        }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = spot().bright; compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind { cardImage(b) })
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - abs(d()) * 1.6f).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind {
            val e = u.px(1.5f); val o = u.px(2f)
            drawRoundRect(Color(0x2EC6DFFF), Offset(-o, -o), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(u.px(r) + o), style = Stroke(u.px(3f)))
            drawRoundRect(Color(0xE6DDE8F8), Offset(-e / 2, -e / 2), Size(size.width + e, size.height + e), CornerRadius(u.px(r) + e / 2), style = Stroke(e))
        })
    }
}

/** A cover with round corners and a see-through margin, as big as fits; no cover = the game's name on a dark card. */
private fun paintCover(src: Bitmap?, name: String, maxW: Int, maxH: Int, plainW: Int, unit: Float): Bitmap {
    val s = if (src != null) minOf(maxW.toFloat() / src.width, maxH.toFloat() / src.height) else 1f
    val w = if (src != null) (src.width * s).roundToInt().coerceAtLeast(1) else plainW
    val h = if (src != null) (src.height * s).roundToInt().coerceAtLeast(1) else maxH
    val r = minOf(8f * unit, h * 0.05f)
    val out = Bitmap.createBitmap(w + 2 * MARGIN, h + 2 * MARGIN, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(out).apply { translate(MARGIN.toFloat(), MARGIN.toFloat()) }
    val all = RectF(0f, 0f, w.toFloat(), h.toFloat()); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (src != null) {
        c.drawRoundRect(all, r, r, p)
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        c.drawBitmap(src, Rect(0, 0, src.width, src.height), all, p)
        return out
    }
    p.color = 0xFF1B2230.toInt(); c.drawRoundRect(all, r, r, p)
    c.drawRoundRect(RectF(unit / 2, unit / 2, w - unit / 2, h - unit / 2), r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeWidth = unit; color = 0x48C5D6EF })
    val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); textSize = minOf(w, h) * 0.125f; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val l = StaticLayout.Builder.obtain(name, 0, name.length, t, (w * 0.84f).toInt().coerceAtLeast(1)).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).build()
    c.translate(w * 0.08f, (h - l.height) / 2f); l.draw(c)
    return out
}

// ---------------------------------------------------------------- name and facts

internal fun facts(i: GameInfo?, system: String? = null) = i?.let { listOfNotNull(system, it.year, it.genre?.split('/', ',')?.first()?.trim(), it.players?.let { p -> if (p == "1") "1 player" else "$p players" }).joinToString("  •  ") } ?: system ?: ""

@Composable
private fun NameOf(u: Units, g: Game, e: SystemEntry, root: File?, style: GameStyle, full: Boolean, faves: Boolean, d: () -> Float) {
    val info by produceState("", g.path, Pics.version) { value = withContext(Dispatchers.IO) { facts(infoOf(root, e, g), if (faves) e.def.name else null) } }
    val m = Modifier.graphicsLayer {
        val dd = d(); alpha = ease(((0.48f - abs(dd)) / 0.48f).coerceIn(0f, 1f))
        if (full) { if (style == GameStyle.Wheel) translationY = dd * u.px(46f) else translationX = dd * u.px(90f) }
    }
    when (style) {
        GameStyle.Wheel -> Column(Modifier.offset(u.dp(FRAME_X + 2f), u.dp(FRAME_Y + FRAME_H + 18f)).width(u.dp(FRAME_W - 2f)).then(m)) { Lines(u, g.name, 26f, FRAME_W - 2f, TextAlign.Start, info) }
        GameStyle.Spotlight, GameStyle.SpotlightArt -> Box(Modifier.offset(u.dp(STRIP_X + 2f), u.dp(290f)).size(u.dp(870f), u.dp(172f)).then(m), contentAlignment = Alignment.BottomStart) { Column { Lines(u, g.name, 30f, 860f, TextAlign.Start, info) } }
        else -> Column(Modifier.offset(u.dp(30f), u.dp(if (style == GameStyle.Row) 526f else if (style == GameStyle.Boxes) 528f else 538f)).width(u.dp(900f)).then(m), horizontalAlignment = Alignment.CenterHorizontally) { Lines(u, g.name, 28f, 900f, TextAlign.Center, info) }
    }
}

@Composable
private fun Lines(u: Units, name: String, size: Float, maxW: Float, align: TextAlign, facts: String) {
    TitleBubble(u, name, size, maxW, align)
    BasicText(facts, Modifier.padding(top = u.dp(8f), start = u.dp(if (align == TextAlign.Start) 4f else 0f)), style = style(u, 19f, color = Color(0xFFC3CFDE), shadow = true).copy(textAlign = align), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ---------------------------------------------------------------- Settings > Themes > game list

/** A tile with a little drawing of each style; the focused one runs in the sample with the user's own games. */
@Composable
internal fun GameListPage(u: Units) {
    val now = Themes.look()
    val styles = GameStyle.all
    val focused = styles[Nav.listAt.coerceIn(0, styles.size - 1)]
    Heading(u, 40f, 26f, "${now.theme.label}: game list")
    val tile = 112f; val step = 122f; val view = 562f
    val scroll = androidx.compose.foundation.rememberScrollState()
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(Nav.listAt) {
        val to = u.px(Nav.listAt * step + tile / 2 - view / 2).roundToInt().coerceAtLeast(0)
        if (first[0]) { first[0] = false; snapshotFlow { scroll.maxValue }.first { it in 1 until Int.MAX_VALUE }; scroll.scrollTo(to) } else scroll.animateScrollTo(to, tween(260))
    }
    Box(Modifier.offset(u.dp(40f), u.dp(82f)).size(u.dp(336f), u.dp(view)).scrollFade(u, scroll).verticalScroll(scroll)) {
        Box(Modifier.size(u.dp(336f), u.dp(styles.size * step))) {
            styles.forEachIndexed { i, s ->
                val on = s == focused; val shape = RoundedCornerShape(u.dp(14f))
                Box(Modifier.offset(u.dp(0f), u.dp(i * step)).size(u.dp(336f), u.dp(tile)).clip(shape).background(if (on) C.focus else C.panel)
                    .then(if (on) Modifier.border(u.dp(2f), C.blue, shape) else Modifier)
                    .clickable { if (on) Themes.set(now.theme, s) else Nav.listAt = i }) {
                    Drawing(u, s, Modifier.offset(u.dp(16f), u.dp(16f)).size(u.dp(107f), u.dp(80f)))
                    BasicText(s.label, Modifier.offset(u.dp(140f), u.dp(24f)), style = style(u, 24f, FontWeight.Bold), maxLines = 1)
                    BasicText(s.keys, Modifier.offset(u.dp(140f), u.dp(60f)), style = style(u, 18f, color = C.text2), maxLines = 1)
                    if (s == now.list) Tick(u, Modifier.align(Alignment.TopEnd).padding(top = u.dp(16f), end = u.dp(16f)).size(u.dp(24f)))
                }
            }
        }
    }
    val sx = 400f; val sw = 520f
    Sample(u, sx, 118f, sw, now.copy(list = focused))
    for (s in 0..1) Box(Modifier.offset(u.dp(sx + s * sw / 2), u.dp(118f)).size(u.dp(sw / 2), u.dp(sw * 0.75f)).clickable(interactionSource = null, indication = null) { Nav.sampleMove(s * 2 - 1) })
    BasicText(focused.line, Modifier.offset(u.dp(sx + 4f), u.dp(526f)).width(u.dp(sw - 8f)), style = style(u, 21f).copy(lineHeight = u.sp(28f)))
    BasicText("◀ ▶  Next game        X  Other system", Modifier.offset(u.dp(sx + 4f), u.dp(590f)), style = style(u, 20f, color = C.text2))
    BasicText((if (focused == now.list) "In use" else "A  Use this") + "        B  Back", Modifier.offset(x = u.dp(40f), y = u.dp(660f)), style = style(u, 20f, color = C.text2))
}

@Composable
internal fun Tick(u: Units, m: Modifier) = Canvas(m) {
    drawCircle(C.blue)
    val s = size.width; val w = u.px(2.6f)
    drawLine(Color.White, Offset(s * 0.28f, s * 0.52f), Offset(s * 0.44f, s * 0.68f), w, StrokeCap.Round)
    drawLine(Color.White, Offset(s * 0.44f, s * 0.68f), Offset(s * 0.73f, s * 0.35f), w, StrokeCap.Round)
}

/** A style in a few shapes: grey = other covers, white = the chosen one, blue = the video, amber = a picture. */
@Composable
private fun Drawing(u: Units, s: GameStyle, m: Modifier) = Canvas(m) {
    val w = size.width; val h = size.height; val grey = Color(0xFF55657A); val white = Color(0xFFF1F5FA); val art = Color(0xFFD9A45B)
    fun box(c: Color, x: Float, y: Float, bw: Float, bh: Float, r: Float = 3f) = drawRoundRect(c, Offset(w * x, h * y), Size(w * bw, h * bh), CornerRadius(u.px(r)))
    drawRoundRect(Color(0xFF0C0F14), cornerRadius = CornerRadius(u.px(8f)))
    when (s) {
        GameStyle.Wheel -> { box(grey, 0.07f, 0.06f, 0.16f, 0.26f); box(grey, 0.07f, 0.68f, 0.16f, 0.26f); box(white, 0.11f, 0.28f, 0.23f, 0.44f); box(C.blue, 0.45f, 0.22f, 0.47f, 0.44f); box(grey, 0.45f, 0.73f, 0.30f, 0.06f, 1f) }
        GameStyle.Spotlight, GameStyle.SpotlightArt -> { box(if (s == GameStyle.Spotlight) C.blue else art, 0.05f, 0.07f, 0.90f, 0.50f); box(white, 0.05f, 0.64f, 0.16f, 0.29f); for (k in 0..3) box(grey, 0.25f + k * 0.18f, 0.66f, 0.14f, 0.25f) }
        GameStyle.Shelf -> { for (k in 0..2) { box(grey, 0.05f + k * 0.10f, 0.20f, 0.075f, 0.46f, 2f); box(grey, 0.875f - k * 0.10f, 0.20f, 0.075f, 0.46f, 2f) }; box(white, 0.35f, 0.12f, 0.30f, 0.62f); box(grey, 0.34f, 0.82f, 0.32f, 0.06f, 1f) }
        GameStyle.Ring -> { box(grey, 0.30f, 0.10f, 0.08f, 0.15f, 1f); box(grey, 0.46f, 0.07f, 0.08f, 0.15f, 1f); box(grey, 0.62f, 0.10f, 0.08f, 0.15f, 1f); box(grey, 0.04f, 0.18f, 0.11f, 0.24f, 2f); box(grey, 0.85f, 0.18f, 0.11f, 0.24f, 2f)
            box(grey, 0.15f, 0.30f, 0.17f, 0.36f); box(grey, 0.68f, 0.30f, 0.17f, 0.36f); box(white, 0.36f, 0.27f, 0.28f, 0.52f); box(grey, 0.36f, 0.87f, 0.28f, 0.05f, 1f) }
        GameStyle.Grid -> for (r in 0..1) for (k in 0..3) box(if (r == 0 && k == 1) white else grey, 0.08f + k * 0.22f, 0.10f + r * 0.43f, 0.18f, 0.37f)
        GameStyle.Bubbles -> for (r in 0..2) for (k in 0 until if (r == 1) 4 else 3) {
            val on = r == 1 && k == 1; val o = Offset(w * (0.5f + (k - if (r == 1) 1.5f else 1f) * 0.22f), h * (0.21f + r * 0.28f))
            drawCircle(if (on) white else grey, h * if (on) 0.125f else 0.105f, o)
        }
        GameStyle.TitlesCover, GameStyle.TitlesVideo, GameStyle.Titles -> {
            for (k in 0..6) box(if (k == 2) white else grey, 0.07f, 0.12f + k * 0.115f, if (k % 2 == 0) 0.34f else 0.27f, 0.06f, 1f)
            when (s) {
                GameStyle.TitlesCover -> box(art, 0.54f, 0.13f, 0.34f, 0.74f)
                GameStyle.TitlesVideo -> box(C.blue, 0.50f, 0.27f, 0.43f, 0.44f)
                else -> { box(art, 0.50f, 0.14f, 0.43f, 0.42f); box(grey, 0.50f, 0.64f, 0.12f, 0.22f, 2f); box(grey, 0.66f, 0.66f, 0.27f, 0.05f, 1f); box(grey, 0.66f, 0.76f, 0.22f, 0.05f, 1f) }
            }
        }
        GameStyle.Boxes -> {
            for (k in 0..1) { box(grey, 0.05f + k * 0.13f, 0.22f, 0.10f, 0.50f, 2f); box(grey, 0.85f - k * 0.13f, 0.22f, 0.10f, 0.50f, 2f) }
            box(Color(0xFF8FA2BC), 0.33f, 0.15f, 0.06f, 0.62f, 1f); box(white, 0.40f, 0.13f, 0.27f, 0.66f, 1f); box(C.blue, 0.10f, 0.83f, 0.80f, 0.02f, 1f)
        }
        GameStyle.Tiles -> { box(art, 0.05f, 0.14f, 0.46f, 0.44f); for (k in 0..1) box(grey, 0.55f + k * 0.22f, 0.14f, 0.18f, 0.44f); box(white, 0.05f, 0.67f, 0.34f, 0.07f, 1f); box(grey, 0.05f, 0.80f, 0.62f, 0.05f, 1f) }
        GameStyle.Blade, GameStyle.Cut, GameStyle.Steps -> {
            fun quad(c: Color, x: Float, y: Float, bw: Float, bh: Float, lean: Float = 0f, rise: Float = 0f) = drawPath(androidx.compose.ui.graphics.Path().apply {
                moveTo(w * (x + lean), h * (y + rise)); lineTo(w * (x + bw + lean), h * (y - rise)); lineTo(w * (x + bw - lean), h * (y + bh - rise)); lineTo(w * (x - lean), h * (y + bh + rise)); close() }, c)
            when (s) {
                GameStyle.Blade -> { for (k in 0..1) { quad(grey, 0.09f + k * 0.12f, 0.10f, 0.09f, 0.80f, 0.045f); quad(grey, 0.71f + k * 0.12f, 0.10f, 0.09f, 0.80f, 0.045f) }; quad(art, 0.33f, 0.10f, 0.35f, 0.80f, 0.045f); box(white, 0.42f, 0.30f, 0.17f, 0.36f, 2f) }
                GameStyle.Cut -> { quad(art, 0.10f, 0.10f, 0.45f, 0.80f, 0.045f); box(white, 0.12f, 0.55f, 0.15f, 0.27f, 2f); for (k in 0..4) box(if (k == 2) white else grey, 0.67f - k * 0.018f, 0.17f + k * 0.15f, 0.26f, 0.06f, 1f) }
                else -> { quad(grey, 0.07f, 0.13f, 0.86f, 0.11f, rise = 0.04f); quad(art, 0.07f, 0.29f, 0.86f, 0.38f, rise = 0.04f); quad(grey, 0.07f, 0.72f, 0.86f, 0.11f, rise = 0.04f); box(white, 0.13f, 0.36f, 0.15f, 0.27f, 2f) }
            }
        }
        GameStyle.Gate -> {
            drawCircle(art, h * 0.27f, Offset(w * 0.5f, h * 0.38f)); drawCircle(C.blue, h * 0.30f, Offset(w * 0.5f, h * 0.38f), style = Stroke(u.px(2.5f)))
            box(grey, 0.07f, 0.34f, 0.13f, 0.28f, 2f); box(grey, 0.80f, 0.34f, 0.13f, 0.28f, 2f); box(grey, 0.20f, 0.44f, 0.16f, 0.36f, 2f); box(grey, 0.64f, 0.44f, 0.16f, 0.36f, 2f); box(white, 0.39f, 0.46f, 0.22f, 0.46f)
        }
        GameStyle.Light -> { for ((x, y) in listOf(0.10f to 0.12f, 0.24f to 0.06f, 0.76f to 0.10f, 0.08f to 0.66f, 0.80f to 0.70f)) box(Color(0xFF2B3350), x, y, 0.12f, 0.16f, 1f); for (n in 0..6) { val a = n * 0.9f; box(white, 0.235f + 0.11f * kotlin.math.cos(a), 0.44f + 0.15f * kotlin.math.sin(a), 0.03f, 0.04f, 1f) }; box(Color(0xFFD2DA26), 0.50f, 0.32f, 0.30f, 0.06f, 1f); box(grey, 0.53f, 0.45f, 0.24f, 0.05f, 1f); box(Color(0xFF54D4FC), 0.46f, 0.57f, 0.38f, 0.07f, 1f) }
        GameStyle.Flight -> {
            box(Color(0xFF2B3A55), 0.56f, 0.12f, 0.24f, 0.24f, 2f); box(grey, 0.42f, 0.18f, 0.32f, 0.32f, 2f); box(art, 0.12f, 0.27f, 0.50f, 0.48f); box(white, 0.52f, 0.40f, 0.20f, 0.42f, 2f); box(white, 0.12f, 0.84f, 0.22f, 0.08f, 1f)
        }
        GameStyle.Row -> { box(grey, 0.04f, 0.24f, 0.22f, 0.40f); box(grey, 0.74f, 0.24f, 0.22f, 0.40f); box(white, 0.33f, 0.12f, 0.34f, 0.62f); box(grey, 0.34f, 0.82f, 0.32f, 0.06f, 1f) }
        GameStyle.Single -> { box(Color(0xFF2B3646), 0.04f, 0.05f, 0.92f, 0.90f, 6f); box(white, 0.14f, 0.16f, 0.32f, 0.60f); box(grey, 0.60f, 0.58f, 0.28f, 0.11f, 1f) }
        GameStyle.Desk -> {}
    }
}

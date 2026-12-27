package org.stocklite.launcher

import android.graphics.Paint
import android.text.TextPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

// The Time machine theme: the systems stand behind each other in time, stars rush past while you travel. Opening a system is one more
// step through time: it flies past you like all the others and its newest game takes its place. The games go on the same way, year by year.

/** The far point everything comes from (the middle of the screen = 0,0; y goes up). */
private const val EYE_X = 403f
private const val EYE_Y = 238f
private val BLUE_LIGHT = floatArrayOf(0.10f, 0.42f, 1f)

// ---------------------------------------------------------------- the games by their year

/** A system's games from the newest to the oldest. [order] = place in time -> place in the list, [rank] = the other way, [year] by place in time (0 = not known: last). */
internal class Years(val order: IntArray, val year: IntArray) {
    val rank = IntArray(order.size).also { r -> order.forEachIndexed { i, g -> r[g] = i } }
}

internal object YearList {
    private val made = ConcurrentHashMap<String, Years>()
    private fun id(games: List<Game>, many: Boolean) = "${System.identityHashCode(games)}|${games.size}|$many|${Pics.version}"
    fun known(games: List<Game>): Years? = made[id(games, false)]
    /** [many] (Recent, Faves): the list keeps its own order. */
    suspend fun load(games: List<Game>, many: Boolean, root: File?, entryOf: (Int) -> SystemEntry): Years = made[id(games, many)] ?: withContext(Dispatchers.IO) {
        val y = IntArray(games.size) { i -> infoOf(root, entryOf(i), games[i])?.year?.take(4)?.toIntOrNull()?.takeIf { it in 1950..2100 } ?: 0 }
        val o = if (many) IntArray(games.size) { it } else games.indices.sortedByDescending { y[it] }.toIntArray()
        if (made.size > 60) made.clear()
        Years(o, IntArray(o.size) { y[o[it]] }).also { made[id(games, many)] = it }
    }

    /** L1 / R1: the first game of the next year, or of the one before. [at] and the answer = places in the list. */
    fun jump(games: List<Game>, at: Int, dir: Int): Int? {
        val y = known(games) ?: return null; val n = y.order.size; var r = y.rank[at]; val year = y.year[r]
        if (dir > 0) { while (r < n && y.year[r] == year) r++; return y.order[if (r >= n) 0 else r] }
        while (r > 0 && y.year[r - 1] == year) r--
        r = if (r == 0) n - 1 else r - 1
        val to = y.year[r]; while (r > 0 && y.year[r - 1] == to) r--
        return y.order[r]
    }
    /** Left / right. Past the end it goes back to the other one, but not with the button [held]. */
    fun step(games: List<Game>, at: Int, by: Int, held: Boolean): Int? { val y = known(games) ?: return null; val r = y.rank[at] + by; return if (held && r !in y.order.indices) at else y.order[Math.floorMod(r, y.order.size)] }
}

/** The year at a place between two stops: it counts down (or up) on the way. */
private fun yearAt(at: Float, get: (Int) -> Int): Int {
    val b = floor(at + 1e-4f).toInt(); val f = at - b; val a = get(b); if (f < 0.001f) return a; val z = get(b + 1)
    return if (a > 0 && z > 0) blend(a.toFloat(), z.toFloat(), f).roundToInt() else if (f < 0.5f) a else z
}

// ---------------------------------------------------------------- drawing

/** What the open system's games need to know: the systems around it, to fly on from there. */
private object Flying { var systems: List<SystemEntry> = emptyList() }

private fun gone(x: Float) = (if (x < 0f) step01(-0.46f, -0.04f, x) else 1f) * (1f - step01(3f, 4.2f, x))
private fun depth(x: Float) = SPACE * (if (x > 0f) 0.5f * x else 1.25f * x)

private class Flight {
    val space = Space3().apply { vx = EYE_X; vy = EYE_Y }
    private val s = Spot3()
    private fun haze(x: Float, h: Float, a: Float) { s.z = depth(x); s.a = a; s.dim = blend(0.45f, 1f, h); s.fog = (1f - h) * 0.62f; s.ry = 0f }

    fun system(c: android.graphics.Canvas, x: Float, a: Float, pic: ImageBitmap?) {
        val h = exp(-maxOf(x, 0f) * 0.30f); haze(x, h, a); s.x = -119f; s.y = 14f; s.w = 536f; s.h = 402f
        space.panel(c, pic?.asAndroidBitmap(), s, 14f, if (x > -0.5f) 0.42f else 0f, 0.55f * h, BLUE_LIGHT)
    }
    fun game(c: android.graphics.Canvas, x: Float, a: Float, pic: ImageBitmap?) {
        val h = exp(-maxOf(x, 0f) * 0.34f); haze(x, h, a); s.x = -126f; s.y = 36f; s.w = 490f; s.h = 368f
        space.panel(c, pic?.asAndroidBitmap(), s, 14f, if (x > -0.5f) 0.42f else 0f, 0.55f * h, BLUE_LIGHT)
    }
    fun cover(c: android.graphics.Canvas, x: Float, a: Float, pic: ImageBitmap?, k: Float) {
        val b = pic?.asAndroidBitmap() ?: return; val h = exp(-maxOf(x, 0f) * 0.34f); haze(x, h, a); s.x = 142f; s.y = -34f; s.ry = -8f      // always as deep as its picture: the two move as one, forwards and back
        s.w = (b.width - 2 * MARGIN) / k; s.h = (b.height - 2 * MARGIN) / k
        space.panel(c, b, s, 5f, 0.6f, 0f, BLUE_LIGHT)
    }

    private var year: TextPaint? = null
    fun year(ctx: android.content.Context, c: android.graphics.Canvas, text: String, y: Float, size: Float, a: Float) {
        if (a <= 0.01f || text.isEmpty()) return
        val p = year ?: TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = selawik(ctx, R.font.selawik_bold); letterSpacing = -0.03f; setShadowLayer(12f, 0f, 3f, 0xC0000510.toInt()) }.also { year = it }
        p.textSize = size; p.color = 0xFFFFFFFF.toInt(); p.alpha = (a * 255).roundToInt(); c.drawText(text, 38f, y, p)
    }
}

/** A stop you race past: shown if its picture is there. */
@Composable
private fun passing(id: String): State<ImageBitmap?> = remember(id) { mutableStateOf(Pics.made(id)) }

@Composable
private fun systemPanel(u: Units, e: SystemEntry, artDir: File?, front: Boolean, racing: Boolean = false): State<ImageBitmap?> {
    val k = u.pxPerUnit / u.fine
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    if (racing) return passing(panelId(e, file, k))
    val pic = rememberMade(panelId(e, file, k)) { read -> paintPanel(e, file, k, read) }
    if (front && !Startup.reported && pic.value != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    return pic
}
private fun panelId(e: SystemEntry, file: File?, k: Float) = "time|$k|${e.def.id}|${file?.path}"
private fun paintPanel(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> android.graphics.Bitmap?): android.graphics.Bitmap {
    val w = (536f * k).roundToInt(); val h = (402f * k).roundToInt(); val (src, from) = systemArt(e, file, w, h, k, read)
    return framed(src, from, w, h, k, 14f, 0.8f)
}
private fun gameId(f: GameFiles, k: Float) = "timeg|$k|${f.back?.path ?: f.cover?.path}"
private fun coverId(g: Game, f: GameFiles, k: Float) = "timec|$k|${f.cover?.path ?: g.name}"
private fun paintGame(f: GameFiles, k: Float, read: (File, Int, Int) -> android.graphics.Bitmap?): android.graphics.Bitmap {
    val w = (490f * k).roundToInt(); val h = (368f * k).roundToInt(); val (src, from) = gameArt(f, w, h, read); return framed(src, from, w, h, k, 14f, 0.8f)
}
/** Start-up: the first picture, ready before the screen is. */
internal suspend fun preloadTime(e: SystemEntry, file: File?, u: Units) { Pics.make(panelId(e, file, u.pxPerUnit)) { read -> paintPanel(e, file, u.pxPerUnit, read) } }

// ---------------------------------------------------------------- the systems

@Composable
internal fun TimeStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = systems.size
    val g = rememberGlider(n, n, v, false, look, 0.154f, far = true)      // time has a beginning and an end
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue
    val pics = HashMap<Int, State<ImageBitmap?>>()
    for (i in ((base - 1)..(base + 5)) + ((t - 1)..(t + 1))) if (i !in pics && g.real(i)) key(i) { pics[i] = systemPanel(u, systems[g.wrap(i)], artDir, i == t, g.racing.value && abs(i - t) > 5) }
    val now = rememberUpdatedState(pics as Map<Int, State<ImageBitmap?>>)
    SideEffect { Flying.systems = systems }
    // The years of this system's games, looked up before it is opened.
    if (look.list == GameStyle.Flight) { val e = systems[g.wrap(t)]; LaunchedEffect(e.games, Pics.version) {
        delay(150); val root = ctx.getExternalFilesDir("media"); val y = YearList.load(e.games, false, root) { e }; val s = e.games.size
        // The first games, ready before the system is opened: the opening then has nothing to read.
        if (u.k == 1f && s > 0) withContext(Dispatchers.IO) { val k = u.pxPerUnit; val at = Nav.startOf(e)?.let { y.rank[it] } ?: 0
            for (j in 0 until minOf(5, s)) { val gm = e.games[y.order[(at + j) % s]]; val f = filesOf(root, e, gm); Pics.make(gameId(f, k)) { read -> paintGame(f, k, read) }; Pics.make(coverId(gm, f, k)) { read -> coverPic(gm, f, 250f, 310f, k, read) } } }
    } }
    val covered: () -> Boolean = { zoom() > 0f && look.joined && systems[g.wrap(g.target.intValue)].games.isNotEmpty() }

    Box(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF040B1E)).then(if (!touch) Modifier else Modifier.glide(g, u, 260f, go,
        tap = { x, y -> if (x in 90f..630f && y in 140f..560f) Nav.open(g.wrap(g.target.intValue)) else if (y < 600f) go(g.wrap(g.target.intValue + 1)) },
        hold = { x, y -> if (x in 90f..630f && y in 140f..560f) CorePick.open(systems[g.wrap(g.target.intValue)].def) }))) {
        if (look.list == GameStyle.Flight && u.k == 1f) {
            val fly = remember { Flight() }; val k = u.pxPerUnit; val pic = { now.value[g.target.intValue]?.value }
            Rehearse("flight", 3, { zoom() == 0f && pic() != null }, { withContext(Dispatchers.Default) { Halo.prepare(536f, 402f, 5f) } }) { s ->
                val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(k, k)
                if (s < 2) fly.cover(c, s.toFloat(), if (s == 0) 1f else 0.5f, pic(), k) else fly.game(c, -0.3f, 0.5f, pic())
                c.restore()
            }
        }
        if (!hidden(covered)) RushSky(EYE_X, EYE_Y, { Way.step("systems", g.at()) }, { abs(g.pace) * 0.55f })
        Sets(look, g) { at ->
            val fly = remember { Flight() }
            Canvas(Modifier.fillMaxSize()) {
                if (covered()) return@Canvas
                val c = drawContext.canvas.nativeCanvas; val p = at(); val b = floor(p + 1e-4f).toInt()
                c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                for (i in b + 4 downTo b - 1) { val a = gone(i - p); if (a > 0.004f) fly.system(c, i - p, a, now.value[i]?.value) }
                c.restore()
            }
        }
        val away: () -> Float = { if (look.full) 1f - step01(0f, 0.25f, zoom()) else 1f }
        BigYear(u, { g.at() }) { yearAt(it) { i -> systems[g.wrap(i)].def.since } }
        if (!g.racing.value) for (i in base..base + 1) if (g.real(i)) key("n$i") { SystemStop(u, systems[g.wrap(i)], artDir) { near(i - g.at()) * away() } }
    }
}

/** Reads a changing answer without building the screen anew each time the number behind it moves. */
@Composable
private fun hidden(of: () -> Boolean): Boolean { val now = rememberUpdatedState(of); val h by remember { derivedStateOf { now.value() } }; return h }

@Composable
private fun BigYear(u: Units, at: () -> Float, year: (Float) -> Int) {
    val ctx = LocalContext.current; val fly = remember { Flight() }
    Canvas(Modifier.fillMaxSize()) {
        val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
        fly.year(ctx, c, year(at()).let { if (it > 0) "$it" else "" }, 600f, 108f, 1f); c.restore()
    }
}

/** Bottom left: the system's logo (or name) and how many games it has. */
@Composable
private fun SystemStop(u: Units, e: SystemEntry, artDir: File?, alpha: () -> Float) {
    val file = remember(e.def.id, Pics.version) { if (LocalLogos.wanted()) Pics.find(artDir?.parentFile?.let { File(it, "logos") }, e.def.id) else null }
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
        if (file != null) { val logo by rememberLogo(u, file, left = true); logo?.let { Image(it, null, Modifier.offset(u.dp(44f), u.dp(609f)).size(u.dp(290f), u.dp(63f)), contentScale = ContentScale.FillBounds) } }
        else BasicText(e.def.name, Modifier.offset(u.dp(44f), u.dp(614f)), style = style(u, 38f, FontWeight.Bold, shadow = true), maxLines = 1)
        val count = when (val c = e.games.size) { 0 -> "No games"; 1 -> "1 game"; else -> "$c games" }
        BasicText(count + if (e.def.id in Bios.without) "  •  BIOS missing" else "", Modifier.offset(u.dp(46f), u.dp(674f)), style = style(u, 19f, color = Color(0xFFB8C6E4), shadow = true), maxLines = 1)
    }
}

// ---------------------------------------------------------------- the games

private val SystemDef.since get() = year.take(4).toIntOrNull() ?: 0

/** How far a system behind the open one ([j] = how many steps) has faded: the furthest go first. */
private fun farFirst(j: Int, o: Float) = 1f - step01(0.04f * (4 - j), 0.20f + 0.04f * (4 - j), o)
/** How far a game has come up: the first one first. */
private fun upFrom(j: Int, o: Float) = step01(0.14f + 0.06f * j, 0.40f + 0.06f * j, o)
/** How far the open system has flown past at [o]. */
private fun flown(o: Float) = if (o >= 1f) 1f else ease(clamp01((o - 0.28f) / 0.72f))

@Composable
internal fun GameFlight(u: Units, l: ListOf, entry: SystemEntry) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size; val k = u.pxPerUnit / u.fine; val sample = u.k < 1f
    val joined = look.joined && !l.many
    val artDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "systems") } }
    val years by produceState(if (l.many) null else YearList.known(l.games), l.games, l.many, Pics.version) {
        value = YearList.load(l.games, l.many, l.root, l.entryOf)
        if (!l.many && !sample) value?.let { Nav.newest(it.order[0]) }
    }
    val y = years
    val whole = remember { l.open() >= 1f }
    val came = remember { Animatable(if (whole && look.full) 0f else 1f) }
    LaunchedEffect(y != null) { if (y != null && came.value < 1f) came.animateTo(1f, tween(900, easing = LinearEasing)) }

    // The systems it starts from, only while it opens.
    val opening by remember { derivedStateOf { joined && l.open() < 1f } }
    val all = Flying.systems; val home = remember(all, entry) { all.indexOfFirst { it.def.folder == entry.def.folder }.coerceAtLeast(0) }
    val systems = HashMap<Int, State<ImageBitmap?>>()
    if (opening && all.isNotEmpty()) for (j in -1..4) if (home + j in all.indices) key("s$j") { systems[j] = systemPanel(u, all[home + j], artDir, false) }
    val starts = rememberUpdatedState(systems as Map<Int, State<ImageBitmap?>>)

    val v = if (y == null) 0 else if (sample || l.many) l.f else y.rank[l.f.coerceIn(0, n - 1)]
    fun place(r: Int) = y?.order?.get(Math.floorMod(r, n)) ?: 0
    val g = rememberGlider(y ?: Unit, n, v, false, look, 0.154f, far = true)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue
    val pics = HashMap<Int, State<ImageBitmap?>>(); val covers = HashMap<Int, State<ImageBitmap?>>()
    if (y != null) for (i in ((base - 1)..(base + 5)) + ((t - 1)..(t + 1))) if (i !in pics && g.real(i)) key(i) { val at = place(i); val f = l.files(at)
        if (g.racing.value && abs(i - t) > 5) { pics[i] = passing(gameId(f, k)); covers[i] = passing(coverId(l.games[at], f, k)) }
        else {
            pics[i] = rememberMade(gameId(f, k)) { read -> paintGame(f, k, read) }
            covers[i] = rememberMade(coverId(l.games[at], f, k)) { read -> coverPic(l.games[at], f, 250f, 310f, k, read) }
        } }
    val now = rememberUpdatedState(pics as Map<Int, State<ImageBitmap?>>); val cards = rememberUpdatedState(covers as Map<Int, State<ImageBitmap?>>)
    val away by animateFloatAsState(if (Nav.details && !sample) 0f else 1f, tween(180), label = "details")
    val going: (Int) -> Unit = { if (y != null) l.go(place(it)) }
    // While it opens, the first game comes from one step further back.
    val shift: () -> Float = { val o = l.open(); if (joined && o < 1f) 1f - flown(o) else 0f }
    fun alphaOf(j: Int, x: Float): Float { val o = l.open(); return gone(x) * (if (o < 1f) upFrom(maxOf(0, j), o) else 1f) * (if (came.value < 1f) upFrom(maxOf(0, j), came.value) else 1f) }

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!l.touch) Modifier else Modifier.glide(g, u, 230f, going,
        tap = { x, yy -> if (x in 90f..760f && yy in 130f..570f) l.play(ctx) else if (yy < 600f) going(g.target.intValue + 1) },
        hold = { x, yy -> if (x in 90f..760f && yy in 130f..570f) l.about() }))) {
        RushSky(EYE_X, EYE_Y, { Way.step("games", g.at()) + (if (joined) flown(l.open()) else 1f) * 1.7f }, { val f = flown(l.open()); abs(g.pace) * 0.55f + (if (joined) 4f * f * (1f - f) * 0.94f else 0f) })
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = away }) {
            Sets(look, g) { at ->
                val fly = remember { Flight() }
                Canvas(Modifier.fillMaxSize()) {
                    val c = drawContext.canvas.nativeCanvas; val p = at(); val b = floor(p + 1e-4f).toInt(); val o = l.open(); val sh = shift(); val on = joined && o < 1f
                    c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                    var j = if (on) 4 else -2; val f = 1f - sh; var i = b + 4; val end = if (o < 1f) b else b - 1
                    // Two rows of pictures, one after the other by their depth, the furthest first.
                    while (j >= -1 || i >= end) {
                        val xs = j - f; val xg = i - p + sh
                        if (j >= -1 && (i < end || depth(xs) - 6f >= depth(xg))) { val a = gone(xs) * (if (j > 0) farFirst(j, o) else 1f); if (a > 0.004f) fly.system(c, xs, a, starts.value[j]?.value); j-- }
                        else { val a = alphaOf(i - b, xg); if (a > 0.004f) { fly.game(c, xg, a, now.value[i]?.value); if (abs(xg) >= 0.5f) fly.cover(c, xg, a, cards.value[i]?.value, k) }; i-- }
                    }
                    c.restore()
                }
            }
        }
        // The video lies on the picture, under the cover.
        val clip = if (l.playing && y != null) l.files(place(t)).video else null
        if (clip != null) key(t) {
            var ready by remember { mutableStateOf(false) }
            val show by animateFloatAsState(if (ready) 1f else 0f, tween(220), label = "clip"); val shape = RoundedCornerShape(u.dp(14f))
            Box(Modifier.offset(u.dp(SCREEN_W / 2 - 126f - 245f), u.dp(SCREEN_H / 2 - 36f - 184f)).size(u.dp(490f), u.dp(368f)).graphicsLayer { alpha = clamp01(1f - 6f * abs(t - g.at())) * (0.02f + 0.98f * show) * away }.clip(shape).background(Color.Black), contentAlignment = Alignment.Center) {
                Clip(u, clip, 490f, 368f, { ready = true }, fill = true, sound = l.sound, cut = 1.05f..1.85f)
                Box(Modifier.fillMaxSize().border(u.dp(2f), Color(0x8C99CCFF), shape))
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = away }) {
            Sets(look, g) { at ->
                val fly = remember { Flight() }
                Canvas(Modifier.fillMaxSize()) {
                    val c = drawContext.canvas.nativeCanvas; val p = at(); val b = floor(p + 1e-4f).toInt(); val sh = shift()
                    c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                    for (i in b + 1 downTo b - 1) { val x = i - p + sh; if (abs(x) < 0.5f && (l.open() >= 1f || i >= b)) fly.cover(c, x, alphaOf(i - b, x), cards.value[i]?.value, k) }
                    c.restore()
                }
            }
            val fly = remember { Flight() }
            Canvas(Modifier.fillMaxSize()) {
                val o = l.open(); val c = drawContext.canvas.nativeCanvas; val yg = if (y == null) 0 else yearAt(g.at()) { y.year[Math.floorMod(it, n)] }
                fun s(i: Int) = if (i > 0) "$i" else ""
                c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                if (!joined || o >= 1f) fly.year(ctx, c, s(yg), 602f, 96f, 1f)
                else {
                    val w = ease(clamp01((o - 0.2f) / 0.65f)); val ys = entry.def.since; val top = blend(600f, 602f, w); val size = blend(108f, 96f, w)
                    if (ys > 0 && yg > 0) fly.year(ctx, c, s(blend(ys.toFloat(), yg.toFloat(), w).roundToInt()), top, size, 1f)
                    else { fly.year(ctx, c, s(ys), top, size, 1f - w); fly.year(ctx, c, s(yg), top, size, w) }
                }
                c.restore()
            }
            if (y != null && !g.racing.value) for (i in base..base + 1) if (g.real(i)) key("n$i") {
                NameUnder(u, l, place(i), centred = false, x = 44f, y = 614f, w = if (l.many) 640f else 780f, size = 29f, year = false) { near(i - g.at()) * step01(0.70f, 1f, l.open()) }
            }
        }
        if (opening) SystemStop(u, entry, artDir) { 1f - step01(0f, 0.25f, l.open()) }
        if (!l.many) HeadLogo(u, entry, artDir) { away * step01(0.6f, 1f, l.open()) }
    }
}

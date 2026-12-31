package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.text.TextPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.pow
import kotlin.math.sin

// The Emotion theme (user's idea and name): the mood of a console starting up in the year 2000. One system's logo in the light; behind it one column for
// every game you have started, higher the more often you did. In a system: one game at a time beside a circle of seven lights, like a page of its settings.
// Everything is drawn by LightPainter (EmotionLight.kt); here is what it shows and when.

private val DARK = Color(0xFF020202)

/** What the game list wants to show; the systems screen underneath draws it (one picture for both, so opening a system is one long move). */
internal class LightGames(val board: LightBoard, val go: Float, val act: Float, val pick: String?, val ring: Float, val ringX: Float, val words: List<LightWord>)
internal object Emotion {
    var games by mutableStateOf<(() -> LightGames)?>(null)
    /** What the systems screen wants to see on the layer under the app (null = the screen is not there), and the pictures it needs soon. */
    var shot by mutableStateOf<(() -> LightShot?)?>(null)
    var soon by mutableStateOf(emptyList<LightPic>())
    /** The choice behind X that is open (see EmotionPages.kt). */
    var choice by mutableStateOf<LightChoice?>(null)
    /** Something was shown before: a page opened now comes out of the dark. */
    var seen = false
}

/** A page of Emotion on the layer under the app: what it shows, and the pictures it needs next. */
@Composable
internal fun EmotionShot(soon: List<LightPic>, shot: () -> LightShot?) {
    val latest = rememberUpdatedState(shot); LaunchedEffect(soon) { Emotion.soon = soon }
    DisposableEffect(Unit) { val f = { latest.value() }; Emotion.shot = f; onDispose { if (Emotion.shot === f) Emotion.shot = null } }
}
/** Milliseconds as they really pass: the handheld's animation speed (liteBlue sets it to half) doesn't shorten these. */
internal fun real(ms: Int) = (ms / android.animation.ValueAnimator.getDurationScale().coerceAtLeast(0.1f)).toInt()
/** 0..1 while a page that was just opened comes out of the dark. */
@Composable
internal fun rememberCome(look: Look, dark: Boolean): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val come = remember { Animatable(if (dark && look.full && Emotion.seen) 0f else 1f) }
    LaunchedEffect(Unit) { Emotion.seen = true; if (come.value < 1f) come.animateTo(1f, tween(real(550), easing = LinearEasing)) }
    return come
}

/** Opening or on the way back? (The way back is a shorter, calmer move.) */
private class Course { private var was = 0f; private var back = false
    fun back(e: Float): Boolean { if (e >= 1f || e <= 0f || e > was) back = false else if (e < was && was > 0.6f) back = true; was = e; return back } }

// ---------------------------------------------------------------- pictures

/** A picture file, at most [w] x [h] dots. */
private fun readPic(f: File, w: Int, h: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); if (o.outWidth <= 0) return null
    var s = 1; while (o.outWidth / (s * 2) >= w || o.outHeight / (s * 2) >= h) s *= 2
    return fitted(BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null, w, h)
}
private fun fitted(b: Bitmap, w: Int, h: Int): Bitmap { val k = min(w.toFloat() / b.width, h.toFloat() / b.height); return if (k >= 1f) b else Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true) }

private fun logoPic(ctx: android.content.Context, artDir: File?, d: SystemDef): LightPic = LightPic("logo|${d.id}|${Pics.version}") {
    // The long PlayStation 2 logo is only for this theme (user); every other system has its usual one.
    if (d.id == "ps2") BitmapFactory.decodeResource(ctx.resources, R.drawable.logo_ps2_wide, BitmapFactory.Options().apply { inScaled = false })?.let { fitted(it, 800, 400) }
    else Pics.find(artDir?.parentFile?.let { File(it, "logos") }, d.id)?.let { readPic(it, 800, 400) } ?: wordPic(ctx, d.name)
}
/** No logo: the name in white. */
private fun wordPic(ctx: android.content.Context, s: String): Bitmap {
    val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = selawik(ctx, R.font.selawik_bold); textSize = 90f; color = -1 }; val w = p.measureText(s).coerceAtLeast(260f)
    return Bitmap.createBitmap((w + 24).toInt(), 124, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).drawText(s, (it.width - p.measureText(s)) / 2, 92f, p) }
}

// ---- the writing: plain and widely spaced, yellow, grey and light blue

internal const val YELLOW = 0xFFD2DA26.toInt(); internal const val GREY = 0xFFA9A9AB.toInt(); internal const val LIGHTBLUE = 0xFF54D4FC.toInt()
/** Where it stands: the middle of all lines, and how wide they may be. */
internal const val WORDS_X = 560f; internal const val WORDS_W = 500f

/** A line of writing (units; its picture is made at two thirds) and how wide it is. */
internal class Line(val pic: LightPic, val wide: Float)
private fun ink(ctx: android.content.Context, size: Float, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = selawik(ctx, R.font.plain); textSize = size; letterSpacing = 0.055f; this.color = color; setShadowLayer(5f, 0f, 0f, 0xFF000000.toInt()) }
/** Too long: smaller first, then "...". */
private fun fit(p: TextPaint, s: String, small: Float, room: Float = WORDS_W): String { while (p.measureText(s) > room && p.textSize > small) p.textSize -= 1f; return android.text.TextUtils.ellipsize(s, p, room, android.text.TextUtils.TruncateAt.END).toString() }
private fun drawn(p: TextPaint, s: String, star: Boolean = false): Bitmap {
    val k = 2f / 3f; val w = p.measureText(s); val room = if (star) 34f else 0f
    // Both sides equally wide, so the middle of the picture is the middle of the writing.
    val b = Bitmap.createBitmap((((w + 2 * room + 20f) * k).toInt() + 3) / 2 * 2, (p.textSize * 1.7f * k).toInt() / 2 * 2, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(b); val W = b.width / k; val H = b.height / k; c.scale(k, k)
    c.drawText(s, (W - w) / 2, H / 2 + p.textSize * 0.35f, p)
    if (star) {
        val t = android.graphics.Path(); for (n in 0 until 10) { val r = if (n % 2 == 0) 11.5f else 5.2f; val a = Math.toRadians(-90.0 + n * 36.0); val x = (W + w) / 2 + 21f + (r * Math.cos(a)).toFloat(); val y = H / 2 + (r * Math.sin(a)).toFloat(); if (n == 0) t.moveTo(x, y) else t.lineTo(x, y) }
        t.close(); c.drawPath(t, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC83D.toInt() })
    }
    return b
}
private fun line(ctx: android.content.Context, s: String, size: Float, color: Int, small: Float = 20f) = LightPic("line|$s|$size|$color") { val p = ink(ctx, size, color); drawn(p, fit(p, s, small)) }
/** The same, with its width: at most [room] units. */
internal fun lineOf(ctx: android.content.Context, s: String, size: Float, color: Int, room: Float, small: Float = 20f): Line {
    val p = ink(ctx, size, color); val t = fit(p, s, min(size, small), room); return Line(LightPic("line|$t|${p.textSize}|$color") { drawn(p, t) }, p.measureText(t))
}
private fun systemLine(ctx: android.content.Context, d: SystemDef) = line(ctx, d.name, 31f, YELLOW)
/** The small arrow right of a name; the left one is the same, turned round. */
internal val arrow = LightPic("arrow") {
    Bitmap.createBitmap(10, 16, Bitmap.Config.ARGB_8888).also { android.graphics.Canvas(it).drawPath(android.graphics.Path().apply { moveTo(1f, 1f); lineTo(8.6f, 8f); lineTo(1f, 15f); close() }, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFDDDDDD.toInt() }) }
}

/** What stands on the page of one game. */
private class GameLines(val name: Line, val facts: LightPic, val count: LightPic, val system: LightPic)
private fun gameLines(ctx: android.content.Context, root: File?, e: SystemEntry, games: List<Game>, i: Int, many: Boolean, faves: Boolean): GameLines {
    val g = games[i]; val star = !faves && Library.isFave(g.path); val n = starts(g.path)
    val p = ink(ctx, 33f, LIGHTBLUE); val name = fit(p, g.name, 22f)
    // Played before frontBlue began to count: then it says nothing.
    val often = when (n) { 0 -> if (many && !faves) "" else "Not started yet"; 1 -> "Started once"; else -> "Started $n times" }
    return GameLines(Line(LightPic("name|$name|${p.textSize}|$star") { drawn(p, name, star) }, p.measureText(name)),
        LightPic("facts|${g.path}|${Pics.version}") { val q = ink(ctx, 25f, GREY); drawn(q, fit(q, facts(infoOf(root, e, g)), 20f)) },
        line(ctx, often, 20f, GREY), systemLine(ctx, e.def))
}

// ---- the columns

/** Dev flag "columns=30": a full screen to look at and to measure with, nothing saved. */
private val pretend = Dev.flags.firstOrNull { it.startsWith("columns=") }?.substringAfter('=')?.toIntOrNull()
private fun starts(path: String) = Library.starts[path]?.n ?: 0
/** A system's own columns: one for every game started there. Made again only when something was started or the games changed. */
private val boards = HashMap<String, Triple<Any, Any, LightBoard>>()
private fun boardOf(e: SystemEntry): LightBoard {
    val s = Library.starts; boards[e.def.id]?.let { if (it.first === s && it.second === e.games) return it.third }
    val seed = e.def.id.hashCode()
    val l = if (pretend != null) List(pretend) { LightColumn("$it", 1f - exp(-(1f + 40f * abs(sin(it * 12.9f + seed % 100)).pow(3)) / 11f), it) }
        else if (s.isEmpty()) emptyList() else e.games.mapNotNull { g -> s[g.path]?.let { x -> if (x.spot < 0) null else LightColumn(g.path, 1f - exp(-x.n / 11f), x.spot) } }
    return (if (l.isEmpty()) LightBoard.NONE else LightBoard(l, seed)).also { boards[e.def.id] = Triple(s, e.games, it) }
}

/** Recent and Faves: one column for each of their games (at most 60), and it keeps its place as long as it is in the list. One never started is a low block. */
private val seats = HashMap<Tab, HashMap<String, Int>>(); private val tabs = HashMap<Tab, Triple<Any, Any, LightBoard>>()
private fun boardOf(tab: Tab, games: List<Game>): LightBoard {
    val s = Library.starts; tabs[tab]?.let { if (it.first === s && it.second === games) return it.third }
    val some = games.take(Library.COLUMNS); val seat = seats.getOrPut(tab) { HashMap() }
    seat.keys.retainAll(some.mapTo(HashSet()) { it.path }); val used = seat.values.toHashSet(); var k = 0
    for (g in some) if (g.path !in seat) { while (k in used) k++; used += k; seat[g.path] = k }
    fun n(g: Game) = if (pretend != null) (g.path.hashCode() ushr 4) % 24 else s[g.path]?.n ?: if (tab == Tab.Recent) 1 else 0
    return LightBoard(some.map { LightColumn(it.path, 1f - exp(-n(it) / 11f), seat[it.path]!!) }, 40 + tab.ordinal).also { tabs[tab] = Triple(s, games, it) }
}

// ---------------------------------------------------------------- the picture on the screen

/**
 * The layer under the whole app: the painter's picture goes straight to the screen. Inside the app's own picture (TextureView) everything
 * was drawn a second time, 30 times a second at rest: that took more than the towers themselves. On other tabs a plain cover lies over it.
 */
@Composable
internal fun EmotionUnder(systems: List<SystemEntry>) {
    val act = LocalContext.current as? android.app.Activity
    val painter = remember { LightPainter({ act?.runOnUiThread { Startup.report(act) } }, { act?.runOnUiThread { Startup.report(act); Themes.stepAside() } }) }
    val corner = remember { LightCorner(act ?: throw IllegalStateException()) }
    DisposableEffect(Unit) { corner.start(); onDispose { corner.stop() } }
    val rising = corner.ahead(); LaunchedEffect(rising.size) { painter.want(rising) }
    val soon = Emotion.soon; LaunchedEffect(soon) { painter.want(soon) }; val more = LightAhead.pics; LaunchedEffect(more) { painter.want(more) }
    LaunchedEffect(Unit) { // A whole page of frontBlue's own over it (art, pictures): nothing to draw.
        snapshotFlow { if (Overlay.full) null else Emotion.shot?.invoke()?.let { corner.dress(it) } }.collect { if (it != null) painter.show(it) } }
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
        android.view.SurfaceView(c).apply {
            holder.setFormat(android.graphics.PixelFormat.RGBX_8888)
            // Never more dots than 960 across (see LightPainter.start): on bigger screens Android enlarges the soft picture itself.
            act?.windowManager?.currentWindowMetrics?.bounds?.let { b -> if (b.width() > 960) holder.setFixedSize(960, (b.height() * 960f / b.width()).toInt()) }
            holder.addCallback(object : android.view.SurfaceHolder.Callback2 {
                private var wide = 0; private var high = 0
                override fun surfaceCreated(h: android.view.SurfaceHolder) { wide = 0 }
                override fun surfaceChanged(h: android.view.SurfaceHolder, f: Int, w: Int, t: Int) { if (w == wide && t == high) return; if (wide > 0) painter.closeNow(); wide = w; high = t; painter.open(h.surface, w, t) }
                override fun surfaceDestroyed(h: android.view.SurfaceHolder) { painter.closeNow() }
                override fun surfaceRedrawNeeded(h: android.view.SurfaceHolder) {}
                // Android shows the app only once this says so: no black moment after a game.
                override fun surfaceRedrawNeededAsync(h: android.view.SurfaceHolder, done: Runnable) { painter.then { done.run() } }
            })
        }
    })
    val on = emotionScreen
    val cover by animateFloatAsState(if (on) 0f else 1f, tween(if (LocalLook.current.motion == Motion.None) 0 else 200), label = "cover")
    if (cover > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover }.background(C.canvas))
    DisposableEffect(Unit) { onDispose { painter.end() } }
}

/** The whole screen, drawn by its own thread. [shot] null = nothing new to draw. */
@Composable
private fun LightView(soon: List<LightPic>, ahead: Boolean = false, shot: () -> LightShot?) {
    val act = LocalContext.current as? android.app.Activity
    val painter = remember { LightPainter({ act?.runOnUiThread { Startup.report(act) } }, { act?.runOnUiThread { Startup.report(act); Themes.stepAside() } }) }
    val now = rememberUpdatedState(shot)
    LaunchedEffect(soon) { painter.want(soon) }
    if (ahead) { val more = LightAhead.pics; LaunchedEffect(more) { painter.want(more) } }
    LaunchedEffect(Unit) { snapshotFlow { now.value() }.collect { if (it != null) painter.show(it) } }
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
        android.view.TextureView(c).apply {
            isOpaque = true
            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) { painter.open(st, w, h) }
                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean { painter.close(st); return false }      // freed by the painter, after its last picture
                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
            }
        }
    })
    DisposableEffect(Unit) { onDispose { painter.end() } }
}

/** How far the thing in the middle has come together, [q] steps away from its place. "Fade" and "No animation": it never melts. */
private fun formAt(look: Look, q: Float) = if (look.full) clamp01(1.04f - q * 1.75f) else 1f
private fun alphaAt(look: Look, q: Float, from: Float) = if (look.full) step01(0.5f, from, q) else ease(clamp01(1f - 2f * q))

@Composable
internal fun EmotionStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = systems.size
    val g = rememberGlider(n, n, v, n > 1, look, 0.5f); val moving = look.motion != Motion.None
    val beat = rememberBeat(moving); val course = remember { Course() }
    val logos = remember(systems, Pics.version) { systems.map { logoPic(ctx, artDir, it.def) } }; val at = rememberUpdatedState(logos)
    val t = g.target.intValue
    // The neighbours, and the first game's page of this system: opening it then has nothing to read.
    val e = systems[g.wrap(t)]
    val soon = remember(logos, t, e.games, Library.starts, Library.faves) { (listOf(0, 1, -1, 2, -2).map { logos[g.wrap(t + it)] } + if (e.games.isEmpty()) emptyList() else { val root = ctx.getExternalFilesDir("media"); val s = Nav.startOf(e) ?: 0
        listOf(0, 1, -1).map { k -> Math.floorMod(s + k, e.games.size) }.distinct().flatMap { i -> gameLines(ctx, root, e, e.games, i, many = false, faves = false).let { x -> listOf(x.name.pic, x.facts, x.count, x.system) } } + arrow }).distinct() }
    val under = u.k == 1f; val come = rememberCome(look, under)
    Box(Modifier.fillMaxSize().then(if (under) Modifier else Modifier.background(DARK)).then(if (!touch) Modifier else Modifier.glide(g, u, 260f, go,
        tap = { x, _ -> if (abs(x - SCREEN_W / 2) < 280f) Nav.open(g.wrap(g.target.intValue)) else go(g.wrap(g.target.intValue + if (x > SCREEN_W / 2) 1 else -1)) },
        hold = { x, _ -> if (abs(x - SCREEN_W / 2) < 280f) CorePick.open(systems[g.wrap(g.target.intValue)].def) }))) {
        val shot: () -> LightShot? = {
            val z = zoom(); val games = if (look.joined) Emotion.games?.invoke() else null
            if (z >= 1f && !look.joined) null
            else {
                val p = g.at(); val r = p.roundToInt(); val q = abs(p - r); val back = course.back(z)
                LightShot(if (moving) beat.floatValue else 20f, Way.step("systems", p) + 0f * (games?.go ?: 0f), min(1f, abs(g.pace) * 0.25f), if (look.joined) z * LIGHT_OPEN else 0f, back,
                    at.value[g.wrap(r)], formAt(look, q), alphaAt(look, q, 0.22f), p > r,
                    games?.board ?: boardOf(systems[g.wrap(r)]), games?.act ?: 0f, games?.pick, games?.ring ?: 0f, games?.ringX ?: 0f, games?.words ?: emptyList(), come = come.value)
            }
        }
        if (under) {
            EmotionShot(soon, shot)
        } else LightView(soon, ahead = look.joined, shot)
        if (e.def.id in Bios.without) Box(Modifier.offset(u.dp(280f), u.dp(486f)).width(u.dp(400f)).graphicsLayer { alpha = near(t - g.at()) * (1f - step01(0f, 0.22f, zoom())) }, contentAlignment = Alignment.TopCenter) { BasicText("BIOS missing", style = style(u, 16f, color = Color(0xFF8F94BD), shadow = true)) }
    }
}

// ---------------------------------------------------------------- the games

@Composable
internal fun GameLight(u: Units, l: ListOf) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size
    val g = rememberGlider(l.games, n, l.f, n > 1, look, 0.2f); val t = g.target.intValue; val joined = look.joined && !l.many
    // Recent and Faves in Emotion itself: the same layer under the app as everything else.
    val under = l.many && u.k == 1f && look.theme == Theme.Emotion; val rise = rememberCome(look, under)
    val pages = remember(l.games, Pics.version, Library.starts, Library.faves) { HashMap<Int, GameLines>() };
    val list = rememberUpdatedState(l)
    fun page(i: Int) = pages.getOrPut(i) { val x = list.value; gameLines(ctx, x.root, x.entryOf(i), x.games, i, x.many, x.faves) }
    val soon = remember(pages, t) { listOf(0, 1, -1, 2, -2).map { g.wrap(t + it) }.distinct().flatMap { i -> page(i).let { listOf(it.name.pic, it.facts, it.count, it.system) } } + arrow }

    // Another system (L2 / R2) or another tab: no opening, the page comes by itself.
    val came = remember { Animatable(if (l.open() >= 1f && look.full && !under) 0f else 1f) }
    LaunchedEffect(Unit) { if (came.value < 1f) came.animateTo(1f, tween(750, easing = LinearEasing)) }
    val away by animateFloatAsState(if (Nav.details && u.k == 1f) 0f else 1f, tween(180), label = "details")
    val moving = look.motion != Motion.None; val beat = rememberBeat(moving)
    val shown: () -> LightGames = {
        val p = g.at(); val r = p.roundToInt(); val i = g.wrap(r); val a = came.value * away; val nr = clamp01(1f - abs(p - r) * 2.4f) * a; val x = page(i)
        val b = floor(p + 1e-4f).toInt(); val wide = blend(page(g.wrap(b)).name.wide, page(g.wrap(b + 1)).name.wide, ease(clamp01(p - b)))
        val words = ArrayList<LightWord>(6)
        words += LightWord(x.system, WORDS_X, 278f, if (l.many) nr else a); words += LightWord(x.facts, WORDS_X, 330f, nr); words += LightWord(x.count, WORDS_X, 470f, nr * 0.8f)
        // The name being left and the next one slide through each other between the arrows; the arrows go dark for a moment.
        slideNames(words, p - b, wide, a, n > 1, beat.floatValue, look) { j -> page(g.wrap(b + j)).name.pic }
        LightGames(if (under) boardOf(Nav.tab, list.value.games) else boardOf(list.value.entryOf(i)), Way.step("games", p), min(1f, abs(g.pace) * 0.2f), list.value.games[i].path, a, ringPlace(wide), words)
    }
    val latest = rememberUpdatedState(shown)
    if (joined) DisposableEffect(Unit) { val f = { latest.value() }; Emotion.games = f; onDispose { if (Emotion.games === f) Emotion.games = null } }

    Box(Modifier.fillMaxSize().then(if (!l.touch) Modifier else Modifier.glide(g, u, 230f, l::go,
        tap = { x, _ -> if (abs(x - WORDS_X) < 230f) l.play(ctx) else l.go(g.wrap(g.target.intValue + if (x > WORDS_X) 1 else -1)) },
        hold = { x, _ -> if (abs(x - WORDS_X) < 230f) l.about() }))) {
        if (joined) LightSoon(soon) else if (under) EmotionShot(soon) { val s = latest.value()
            LightShot(if (moving) beat.floatValue else 20f, s.go, 0f, LIGHT_OPEN, false, null, 0f, 0f, false, s.board, s.act, s.pick, s.ring, s.ringX, s.words, come = rise.value)
        } else {
            Box(Modifier.fillMaxSize().background(DARK)) { LightView(soon) { val s = latest.value()
                LightShot(if (moving) beat.floatValue else 20f, s.go, 0f, LIGHT_OPEN, false, null, 0f, 0f, false, s.board, s.act, s.pick, s.ring, s.ringX, s.words) } }
        }
    }
}
/** Where the seven lights turn, beside a name [wide] units wide. */
internal fun ringPlace(wide: Float) = max(-372f, min(-170f, WORDS_X - 480f - max(wide, 190f) / 2 - 134f))
/** The name being left and the next one slide through each other between the arrows; the arrows go dark for a moment. [off] = how far on the way, [name] 0 / 1 = this one / the next. */
internal fun slideNames(words: MutableList<LightWord>, off: Float, wide: Float, a: Float, arrows: Boolean, t: Float, look: Look, name: (Int) -> LightPic) {
    val far = wide / 2 + 41f
    for (j in 0..1) {
        val q = if (j == 0) off else 1f - off; if (q >= 0.8f || (j == 1 && off <= 0f)) continue
        val slide = if (look.full) ease(clamp01(q)) * 80f * (if (j == 0) -1f else 1f) else 0f; val room = far - 14f
        words += LightWord(name(j), WORDS_X + slide, 380f, (1f - step01(0.08f, 0.76f, q)) * a, snap = q == 0f, comb = if (look.full) step01(0.02f, 0.4f, q) else 0f, from = WORDS_X - room, to = WORDS_X + room)
    }
    if (arrows) { val blink = (0.55f + 0.45f * sin(t * 3f)) * a * (1f - 0.85f * step01(0f, 0.45f, min(off, 1f - off))); words += LightWord(arrow, WORDS_X - far, 380f, blink, flip = true); words += LightWord(arrow, WORDS_X + far, 380f, blink) }
}
/** The next games' pages: the systems screen's painter reads them ahead. */
@Composable private fun LightSoon(l: List<LightPic>) { LaunchedEffect(l) { LightAhead.pics = l } }
internal object LightAhead { var pics by mutableStateOf(emptyList<LightPic>()) }

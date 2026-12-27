package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.drawscope.scale
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

// The Tiles theme and game list: the chosen one is a wide picture on the left, the others stand next to it as tall cards.
// Moving on opens one card while the other closes. One canvas draws them all.

private const val X0 = 40f
private const val TOP = 94f
private const val HIGH = 360f
private const val WIDE = 520f
private const val TALL = 212f
private const val GAP = 14f
private const val R = 13f
private const val INFO_Y = 474f

/** One tile: [wide] fills it when open, [closed] (games: the cover) lies over it when shut. [logo] sits at the bottom (systems). */
private class Tile(val wide: State<ImageBitmap?>, val closed: State<ImageBitmap?>?, val logo: State<ImageBitmap?>?, /** Systems: the middle of the closed tile, 0..1 of the wide picture. */ val subject: Float = SUBJECT)
/** Our pictures have their subject in the left three quarters. */
private const val SUBJECT = 0.385f

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun left(d: Float) = if (d <= 0f) X0 + d * (TALL + GAP) else if (d < 1f) X0 + d * (WIDE + GAP) else X0 + WIDE + GAP + (d - 1f) * (TALL + GAP)

private class TilePainter {
    private val shaders = HashMap<ImageBitmap, BitmapShader>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val logo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val plain = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF191D25.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }
    private val m = Matrix(); private val box = RectF(); private val to = RectF()

    private fun fill(c: android.graphics.Canvas, b: ImageBitmap, s: Float, x: Float, y: Float, alpha: Float) {
        if (shaders.size > 40) shaders.clear()
        val sh = shaders.getOrPut(b) { BitmapShader(b.asAndroidBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        m.setScale(s, s); m.postTranslate(x, y); sh.setLocalMatrix(m)
        p.shader = sh; p.alpha = (alpha * 255).roundToInt()
        c.drawRoundRect(box, R, R, p)
    }

    fun draw(c: android.graphics.Canvas, t: Tile, d: Float, k: Float) {
        val f = (1f - abs(d)).coerceAtLeast(0f); val x = left(d); val w = mix(TALL, WIDE, f)
        if (x > SCREEN_W || x + w < 0f) return
        box.set(x, TOP, x + w, TOP + HIGH)
        val wide = t.wide.value
        if (wide == null) c.drawRoundRect(box, R, R, plain)
        else if (t.closed != null) {
            fill(c, wide, 1f / k, x + (w - WIDE) / 2, TOP, 1f)                       // a game: the middle of its picture
            val a = (1f - f * 1.7f).coerceIn(0f, 1f)
            if (a > 0f) t.closed.value?.let { val s = w / TALL; fill(c, it, s / k, x, TOP - (HIGH * s - HIGH) / 2, ease(a)) }
        } else fill(c, wide, 1f / k, x + mix(TALL / 2 - WIDE * t.subject, 0f, f), TOP, 1f)   // a system: the part with its subject, uncovered as it opens
        t.logo?.value?.let {
            val s = mix(0.50f, 0.70f, f); val lw = NAME_W * s; val lh = NAME_H * s
            val lx = x + mix((w - lw) / 2, w - lw - 10f, f); val ly = TOP + HIGH - lh - mix(16f, 20f, f)
            to.set(lx, ly, lx + lw, ly + lh); c.drawBitmap(it.asAndroidBitmap(), null, to, logo)
        }
        if (f > 0f) { ring.color = 0xFF006EFF.toInt(); ring.alpha = (f * 255).roundToInt(); box.inset(2f, 2f); c.drawRoundRect(box, R - 2f, R - 2f, ring) }
    }
}

@Composable
private fun TileRow(u: Units, g: Glider, touch: Boolean, fade: () -> Float, shift: () -> Float, go: (Int) -> Unit, choose: () -> Unit, hold: () -> Unit, tile: @Composable (Int) -> Tile) {
    val look = LocalLook.current
    val t = g.target.intValue
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val tiles = HashMap<Int, Tile>()
    for (i in (base - 2)..(base + 4)) if (g.real(i)) key(i) { tiles[i] = tile(i) }
    for (i in t - 1..t + 1) if (i !in tiles && g.real(i)) key(i) { tiles[i] = tile(i) }
    val now = rememberUpdatedState(tiles as Map<Int, Tile>)
    val k = u.pxPerUnit / u.fine

    @Composable
    fun Tiles(at: () -> Float) {
        val painter = remember { TilePainter() }
        Canvas(Modifier.fillMaxSize()) {
            val p = at(); val c = drawContext.canvas.nativeCanvas
            c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
            for ((i, x) in now.value) painter.draw(c, x, i - p, k)
            c.restore()
        }
    }
    Box(Modifier.fillMaxSize().clipToBounds().then(if (!touch) Modifier else Modifier.glide(g, u, 240f, go,
        tap = { x, y ->
            if (y in TOP..TOP + HIGH) {
                val p = g.at()
                now.value.keys.firstOrNull { val d = it - p; val l = left(d); x in l..l + mix(TALL, WIDE, (1f - abs(d)).coerceAtLeast(0f)) }?.let { if (it == g.target.intValue) choose() else go(g.wrap(it)) }
            }
        }, hold = { x, y -> if (y in TOP..TOP + HIGH && x in X0..X0 + WIDE) hold() }))) {
        val m = Modifier.graphicsLayer { alpha = fade(); translationX = shift() * u.px(1f) }
        if (look.motion == Motion.Fade) Box(Modifier.fillMaxSize().then(m)) {
            val ahead = if (g.dir.intValue > 0) base + 1 else base
            for (p in 0..1) key(p) {
                val c = remember(g) { derivedStateOf { floor(g.at()).toInt().let { if (Math.floorMod(it, 2) == p) it else it + 1 } } }
                Box(Modifier.fillMaxSize().zIndex(if (c.value == ahead) 0.2f else 0.1f).graphicsLayer { alpha = crossfade(c.value - g.at(), g.dir.intValue) }) { Tiles { c.value.toFloat() } }
            }
        } else Box(Modifier.fillMaxSize().then(m)) { Tiles(g.at) }
    }
}

// ---------------------------------------------------------------- the systems

@Composable
internal fun TilesStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current
    val n = systems.size
    val g = rememberGlider(n, n, v, n > 6, look, 0.15f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val into: () -> Float = { if (look.full) zoom() else 0f }
    val logoDir = remember(artDir) { artDir?.parentFile?.let { File(it, "logos") } }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Backs(u, systems, g.target.intValue, base, artDir, false, { g.dir.intValue }, g.at)
        val gone: () -> Float = { 1f - ease((into() * 1.3f).coerceIn(0f, 1f)) }
        TileRow(u, g, touch, gone, { -90f * into() }, go, { Nav.open(g.wrap(g.target.intValue)) }, { CorePick.open(systems[g.wrap(g.target.intValue)].def) }) { i ->
            systemTile(u, systems[g.wrap(i)], artDir, logoDir, i == g.target.intValue)
        }
        for (i in listOf(base, base + 1).filter(g::real)) key(i) { SystemInfo(u, systems[g.wrap(i)], i == g.target.intValue, look.full, gone) { i - g.at() } }
    }
}

@Composable
private fun systemTile(u: Units, e: SystemEntry, artDir: File?, logoDir: File?, front: Boolean): Tile {
    val k = u.pxPerUnit / u.fine
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val pic = rememberMade(systemId(e, file, k)) { read -> paintSystem(e, file, k, read) }
    val logoFile = remember(e.def.id, Pics.version) { Pics.find(logoDir, e.def.id) }
    val logo = if (logoFile != null && file != null) rememberLogo(u, logoFile) else null
    if (front && !Startup.reported && pic.value != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    val at = PicSpot.of(file)?.takeIf { it.chosen }?.x?.coerceIn(TALL / 2 / WIDE, 1f - TALL / 2 / WIDE) ?: SUBJECT
    return remember(pic, logo, at) { Tile(pic, null, logo, at) }
}
private fun systemId(e: SystemEntry, file: File?, k: Float) = "stile|$k|${e.def.id}|${file?.path}"

/** Start-up: the first tile, ready before the screen is. */
internal suspend fun preloadTile(e: SystemEntry, file: File?, u: Units) { Pics.make(systemId(e, file, u.pxPerUnit)) { read -> paintSystem(e, file, u.pxPerUnit, read) } }

private fun paintSystem(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> Bitmap?): Bitmap {
    val w = (WIDE * k).roundToInt(); val h = (HIGH * k).roundToInt(); val frame = framing(e.def.id, file?.path?.contains("/mine/") == true)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out); val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
    val src = file?.let { read(it, (w * frame.first).toInt(), (w * 0.75f * frame.first).toInt()) }
    if (src == null) { named(c, e.def.name, WIDE * 0.77f * k, h.toFloat(), k); return out }
    c.drawBitmap(src, PicSpot.of(file)?.let { Scene.around(src, w, h, it.x, it.y) } ?: Scene.window(src, w, h, frame), all, Paint(Paint.FILTER_BITMAP_FLAG))
    c.drawRect(all, Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, all.bottom, intArrayOf(0x0008090E, 0x0008090E, 0xD408090E.toInt()), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP) })
    return out
}

/** No picture: the name on dark blue-grey, in the first [w] dots (what a closed tile shows, too). */
private fun named(c: android.graphics.Canvas, name: String, w: Float, h: Float, k: Float) {
    c.drawPaint(Paint(Paint.DITHER_FLAG).apply { shader = LinearGradient(0f, 0f, 0f, h, 0xFF263650.toInt(), 0xFF141B28.toInt(), Shader.TileMode.CLAMP) })
    val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FC.toInt(); textSize = 27f * k; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val room = (180f * k).toInt()
    val l = StaticLayout.Builder.obtain(name, 0, name.length, t, room).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(6).setEllipsize(TextUtils.TruncateAt.END).build()
    c.save(); c.translate((w - room) / 2, (h - l.height) / 2); l.draw(c); c.restore()
}

/** The pile under the last cover: cards, and how far each one sits right and up (units). */
private const val PILE = 3
private const val PILE_X = 7f
private const val PILE_Y = 5f

/** Under the tiles: the system's name, a line about it and the covers of its first games. */
@Composable
private fun SystemInfo(u: Units, e: SystemEntry, front: Boolean, full: Boolean, gone: () -> Float, d: () -> Float) {
    val ctx = LocalContext.current
    var calm by remember { mutableStateOf(false) }
    LaunchedEffect(front) { if (front) { delay(180); calm = true } }
    val k = u.pxPerUnit / u.fine
    val games = e.games.take(9)
    // The covers that are there now, looked up again whenever a download brings pictures for this system: the row is never an old one.
    val news by remember(e.def.id) { derivedStateOf { Scraper.status.let { if (it.running && it.system == e.def.name) it.pics else -1 } } }
    val there by produceState<Pair<List<File>, Int>?>(null, calm, games, Pics.version, news) {
        if (calm) value = withContext(Dispatchers.IO) {
            val root = ctx.getExternalFilesDir("media")
            games.mapNotNull { filesOf(root, e, it).cover }.let { l -> l to l.map { "${it.path}|${it.lastModified()}" }.hashCode() }
        }
    }
    val found = there
    val strip = if (calm && found != null && found.first.isNotEmpty()) rememberMade("peek|$k|${e.def.id}|${e.games.size}|${found.second}") { read ->
        val hh = (104f * k).roundToInt(); val max = 712f * k
        // More games than covers shown: the last cover lies on a small pile of cards (user's pick of six endings, 2026-12-21).
        val sx = PILE_X * k; val sy = PILE_Y * k; val lift = (PILE * sy).roundToInt()
        val covers = ArrayList<Bitmap>(); var w = 0f; val gap = 10f * k; var full = false
        for (f in found.first) {
            val b = read(f, hh / 2, hh) ?: continue
            val bw = b.width * hh.toFloat() / b.height; if (w + bw + PILE * sx > max) { full = true; break }
            covers += b; w += bw + gap
        }
        // Only when the row really runs out of room (or there are more games than the nine looked at), not when a game has no cover.
        val pile = covers.isNotEmpty() && (full || e.games.size > games.size)
        if (covers.isEmpty()) null else Bitmap.createBitmap(max.roundToInt(), hh + lift, Bitmap.Config.ARGB_8888).also { out ->
            val c = android.graphics.Canvas(out); var x = 0f; val r = 5f * k; val top = lift.toFloat()
            for ((i, b) in covers.withIndex()) {
                val bw = b.width * hh.toFloat() / b.height; val to = RectF(x, top, x + bw, top + hh)
                if (pile && i == covers.lastIndex) for (s in PILE downTo 1) {
                    val card = RectF(to.left + s * sx, to.top - s * sy, to.right + s * sx, to.bottom - s * sy)
                    c.drawRoundRect(card, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(((0.35f + 0.12f * (PILE - s)) * 255).roundToInt(), 27, 42, 82) })
                    c.drawRoundRect(card, r, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * k; color = android.graphics.Color.argb(64, 255, 255, 255) })
                }
                c.drawRoundRect(to, r, r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()), to, Matrix.ScaleToFit.FILL) }) } })
                x += bw + gap
            }
        }
    }.value else null
    val show by animateFloatAsState(if (strip != null) 1f else 0f, tween(260), label = "peek")
    Box(Modifier.offset(u.dp(X0), u.dp(INFO_Y)).size(u.dp(880f), u.dp(230f)).graphicsLayer {
        alpha = ease(((0.48f - abs(d())) / 0.48f).coerceIn(0f, 1f)) * gone(); if (full) translationX = d() * u.px(90f)
    }) {
        BasicText(e.def.name, style = style(u, 32f, FontWeight.Bold), maxLines = 1)
        val count = when (val c = e.games.size) { 0 -> "No games"; 1 -> "1 game"; else -> "$c games" }
        BasicText("${e.def.year}  •  $count" + if (e.def.id in Bios.without) "  •  BIOS missing" else "", Modifier.offset(y = u.dp(42f)), style = style(u, 19f, color = Color(0xFFC3CFDE)))
        strip?.let { Image(it, null, Modifier.offset(y = u.dp(82f - PILE * PILE_Y)).size(u.dp(712f), u.dp(104f + PILE * PILE_Y)).graphicsLayer { alpha = show; if (full) translationY = (1f - show) * u.px(26f) }, contentScale = ContentScale.FillBounds) }
    }
}

// ---------------------------------------------------------------- the games

@Composable
internal fun GameTiles(u: Units, games: List<Game>, f: Int, touch: Boolean, faves: Boolean, files: (Int) -> GameFiles, playing: Boolean, sound: Boolean, open: () -> Float) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    val n = games.size
    val g = rememberGlider(games, n, f, n > 6, look, 0.15f)
    TileRow(u, g, touch, { 1f }, { (1f - open()) * 130f }, { if (faves) Nav.tabAt = it else Nav.game = it }, { if (open() > 0.9f) Nav.onKey(ctx, KeyEvent.KEYCODE_BUTTON_A, 0) }, { Nav.scrollHeld = 0; Nav.details = true }) { i ->
        gameTile(u, games[g.wrap(i)], files(g.wrap(i)))
    }
    val v = g.target.intValue
    val clip = if (playing) files(g.wrap(v)).video else null
    if (clip != null) key(v) {
        var ready by remember { mutableStateOf(false) }
        val show by animateFloatAsState(if (ready) 1f else 0f, tween(220), label = "clip")
        val shape = RoundedCornerShape(u.dp(R))
        Box(Modifier.offset(u.dp(X0), u.dp(TOP)).size(u.dp(WIDE), u.dp(HIGH)).graphicsLayer { alpha = (1f - 6f * abs(v - g.at())).coerceIn(0f, 1f) * (0.02f + 0.98f * show) }
            .clip(shape).background(Color.Black).border(u.dp(4f), C.blue, shape), contentAlignment = Alignment.Center) {
            Clip(u, clip, WIDE, HIGH, { ready = true }, fill = true, sound = sound)
            Box(Modifier.fillMaxSize().border(u.dp(4f), C.blue, shape))
        }
    }
}

@Composable
private fun gameTile(u: Units, g: Game, f: GameFiles): Tile {
    val k = u.pxPerUnit / u.fine
    val wide = rememberMade("gwide|$k|${f.back?.path}|${f.cover?.path ?: g.name}") { read ->
        val w = (WIDE * k).roundToInt(); val h = (HIGH * k).roundToInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
        val art = f.back?.let { read(it, w, h) }
        if (art != null) crop(c, art, w, h, 0f) else {
            val cover = f.cover?.let { read(it, w, h) }
            if (cover != null) { crop(c, cover, w, h, 0.78f); fit(c, cover, w, h) } else named(c, g.name, w.toFloat(), h.toFloat(), k)
        }
        out
    }
    val closed = rememberMade("gtall|$k|${f.back?.path}|${f.cover?.path ?: g.name}") { read ->
        val w = (TALL * k).roundToInt(); val h = (HIGH * k).roundToInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = android.graphics.Canvas(out)
        val cover = f.cover?.let { read(it, w, h) }
        if (cover == null) named(c, g.name, w.toFloat(), h.toFloat(), k)
        else if (cover.width.toFloat() / cover.height <= 0.85f) crop(c, cover, w, h, 0f)
        // Square and lying covers are shown whole, over the game's own picture.
        else { crop(c, f.back?.let { read(it, h * 4 / 3, h) } ?: cover, w, h, 0.62f); fit(c, cover, w, h) }
        out
    }
    return remember(wide, closed) { Tile(wide, closed, null) }
}

private fun crop(c: android.graphics.Canvas, b: Bitmap, w: Int, h: Int, dark: Float) {
    c.drawBitmap(b, Scene.window(b, w, h, 1f to 0.5f), RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    if (dark > 0f) c.drawColor(((dark * 255).toInt() shl 24) or 0x0A0C12)
}
private fun fit(c: android.graphics.Canvas, b: Bitmap, w: Int, h: Int) {
    val s = minOf(w.toFloat() / b.width, h.toFloat() / b.height); val bw = b.width * s; val bh = b.height * s
    c.drawBitmap(b, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
}

/** Under the tiles: name, facts, stars and the start of the story. */
@Composable
internal fun TileInfo(u: Units, g: Game, e: SystemEntry, root: File?, faves: Boolean, full: Boolean, open: () -> Float, d: () -> Float) {
    // Only the start of the story: laying out a long one costs a frame.
    val info by produceState<Triple<String, Int, String>?>(null, g.path, Pics.version) { value = withContext(Dispatchers.IO) {
        val i = infoOf(root, e, g)
        Triple(facts(i, if (faves) e.def.name else null), ((i?.rating ?: 0f) / 4f).roundToInt().coerceIn(0, 5), i?.description?.take(500)?.replace(Regex("\\s+"), " ")?.take(290) ?: "")
    } }
    Column(Modifier.offset(u.dp(X0), u.dp(INFO_Y)).width(u.dp(880f)).graphicsLayer {
        alpha = ease(((0.48f - abs(d())) / 0.48f).coerceIn(0f, 1f)) * open().coerceIn(0f, 1f); if (full) translationX = d() * u.px(90f)
    }) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(g.name, Modifier.weight(1f, fill = false), style = style(u, if (g.name.length > 46) 25f else 32f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // A favourite has a star by its name; it pops in when Y makes it one.
            val fave = Library.isFave(g.path)
            val pop by animateFloatAsState(if (fave) 1f else 0f, if (fave && full) spring(dampingRatio = 0.5f, stiffness = 420f) else tween(120), label = "fave")
            if (fave || pop > 0.01f) Star(Modifier.padding(start = u.dp(12f)).size(u.dp(24f)).graphicsLayer { scaleX = pop; scaleY = pop })
        }
        androidx.compose.foundation.layout.Row(Modifier.padding(top = u.dp(4f)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(info?.first ?: "", style = style(u, 19f, color = Color(0xFFC3CFDE)), maxLines = 1)
            val s = info?.second ?: 0
            if (s > 0) { BasicText("★".repeat(s), Modifier.padding(start = u.dp(16f)), style = style(u, 18f, color = Color(0xFF3D8BFF))); BasicText("★".repeat(5 - s), style = style(u, 18f, color = Color(0xFF465166))) }
        }
        BasicText(info?.third ?: "", Modifier.padding(top = u.dp(10f)).width(u.dp(800f)), style = style(u, 19f, color = Color(0xFFD5DEEA)).copy(lineHeight = u.sp(27f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

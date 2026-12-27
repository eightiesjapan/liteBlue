package org.stocklite.launcher

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// The Portal theme: one glowing gate that shows the world of a system, the light around it in the picture's own colours.
// Opening a system, the gate stays and calls the games in from all around; they circle it, and it shows the world of the one in front.

/** The whole 4:3 picture behind the gate, of which it shows a round part. */
private const val WORLD_W = 813f
private const val WORLD_H = 610f
/** The gate's middle (from the top) and radius: on the systems screen, and with games around it. */
private const val GATE_Y = 320f
private const val GAMES_Y = 282f
private const val GATE_R = 247f

private fun gateId(e: SystemEntry, file: File?, k: Float) = "gate|$k|${e.def.id}|${file?.path}"

private fun paintGate(e: SystemEntry, file: File?, k: Float, read: (File, Int, Int) -> android.graphics.Bitmap?): android.graphics.Bitmap {
    val w = (WORLD_W * k).roundToInt(); val h = (WORLD_H * k).roundToInt(); val (src, from) = systemArt(e, file, w, h, k, read)
    // A picture the user moved: that spot in the middle of the gate, as far as the picture goes.
    val spot = PicSpot.of(file)?.takeIf { it.chosen }
    val ox = spot?.let { it.x.coerceIn(0.31f, 0.69f) - 0.5f } ?: 0f; val oy = spot?.let { 0.5f - it.y.coerceIn(0.42f, 0.58f) } ?: 0f
    return world(gateId(e, file, k), src, from, w, h, ox, oy)
}

private fun world(id: String, src: android.graphics.Bitmap, from: android.graphics.RectF, w: Int, h: Int, ox: Float = 0f, oy: Float = 0f): android.graphics.Bitmap {
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(out).drawBitmap(src, android.graphics.Rect(from.left.roundToInt(), from.top.roundToInt(), from.right.roundToInt(), from.bottom.roundToInt()), android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    val far = android.graphics.Bitmap.createScaledBitmap(android.graphics.Bitmap.createScaledBitmap(out, 60, 45, true), 15, 11, true)
    extras[id] = Extra(accentOf(out), far, ox, oy)
    return out
}

/** Start-up: the first world, ready before the screen is. */
internal suspend fun preloadGate(e: SystemEntry, file: File?, u: Units) { Pics.make(gateId(e, file, u.pxPerUnit)) { read -> paintGate(e, file, u.pxPerUnit, read) } }

/** A world being loaded: the picture and the name it is kept under. */
private class World(val id: String, val pic: State<ImageBitmap?>) { fun gate() = Gates.of(pic.value, id) }

@Composable
private fun systemWorld(u: Units, e: SystemEntry, artDir: File?, front: Boolean): World {
    val k = u.pxPerUnit / u.fine
    val file = remember(e.def.id, Pics.version) { Art.system(artDir, e.def.id) }
    val id = gateId(e, file, k); val pic = rememberMade(id) { read -> paintGate(e, file, k, read) }
    if (front && !Startup.reported && pic.value != null) {
        val act = LocalContext.current as? android.app.Activity
        LaunchedEffect(Unit) { withFrameNanos { }; Startup.report(act) }
    }
    return remember(id, pic) { World(id, pic) }
}

private fun gameId(f: GameFiles, k: Float) = "gateg|$k|${f.back?.path ?: f.cover?.path}"
private fun paintGame(f: GameFiles, k: Float, read: (File, Int, Int) -> android.graphics.Bitmap?): android.graphics.Bitmap {
    val w = (WORLD_W * k).roundToInt(); val h = (WORLD_H * k).roundToInt(); val (src, from) = gameArt(f, w, h, read); return world(gameId(f, k), src, from, w, h)
}
private fun orbitId(g: Game, f: GameFiles, k: Float) = "orbit|$k|${f.cover?.path ?: g.name}"
private fun paintOrbit(g: Game, f: GameFiles, k: Float, read: (File, Int, Int) -> android.graphics.Bitmap?) = coverPic(g, f, 282f, 330f, k, read)

/** The first game and the covers next to it, ready before the system is opened: the opening then has nothing to read. */
private suspend fun warm(e: SystemEntry, root: File?, k: Float) = withContext(Dispatchers.IO) {
    val n = e.games.size; if (n == 0) return@withContext; val at = Nav.startOf(e) ?: 0
    for (j in intArrayOf(0, 1, -1, 2, -2, 3, -3, 4)) if (abs(j) < n) {
        val g = e.games[Math.floorMod(at + j, n)]; val f = filesOf(root, e, g)
        if (j == 0) Pics.make(gameId(f, k)) { read -> paintGame(f, k, read) }
        Pics.make(orbitId(g, f, k)) { read -> paintOrbit(g, f, k, read) }
    }
}

@Composable
private fun gameWorld(u: Units, f: GameFiles): World {
    val k = u.pxPerUnit / u.fine; val id = gameId(f, k)
    val pic = rememberMade(id) { read -> paintGame(f, k, read) }
    return remember(id, pic) { World(id, pic) }
}

private fun inGate(x: Float, y: Float, cy: Float) = hypot(x - SCREEN_W / 2, y - cy) < GATE_R

@Composable
internal fun PortalStage(u: Units, systems: List<SystemEntry>, v: Int, touch: Boolean, artDir: File?, zoom: () -> Float, go: (Int) -> Unit) {
    val look = LocalLook.current; val n = systems.size
    val g = rememberGlider(n, n, v, n > 1, look, 0.235f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue
    val worlds = HashMap<Int, World>()
    for (i in ((base - 1)..(base + 2)) + ((t - 1)..(t + 1))) if (i !in worlds && g.real(i)) key(i) { worlds[i] = systemWorld(u, systems[g.wrap(i)], artDir, i == t) }
    val now = rememberUpdatedState(worlds as Map<Int, World>)
    if (look.list == GameStyle.Gate && u.k == 1f) { val ctx = LocalContext.current; val e = systems[g.wrap(t)]; LaunchedEffect(e.games, Pics.version) { kotlinx.coroutines.delay(280); warm(e, ctx.getExternalFilesDir("media"), u.pxPerUnit) } }
    Box(Modifier.fillMaxSize().clipToBounds().background(Color(0xFF01020A)).then(if (!touch) Modifier else Modifier.glide(g, u, 260f, go,
        tap = { x, y -> if (inGate(x, y, GATE_Y) || y > 580f) Nav.open(g.wrap(g.target.intValue)) else if (y < 580f) go(g.wrap(g.target.intValue + if (x > SCREEN_W / 2) 1 else -1)) },
        hold = { x, y -> if (inGate(x, y, GATE_Y)) CorePick.open(systems[g.wrap(g.target.intValue)].def) }))) {
        if (look.list == GameStyle.Gate && u.k == 1f) {
            val ring = remember { Ring() }; val k = u.pxPerUnit; val pic = { now.value[g.target.intValue]?.pic?.value }
            Rehearse("gate", 7, { zoom() == 0f && pic() != null }, { withContext(Dispatchers.Default) { Halo.prepare(WORLD_W - 2 * MARGIN / k, WORLD_H - 2 * MARGIN / k, 5f) } }) { s ->
                val c = drawContext.canvas.nativeCanvas; c.save(); c.scale(k, k)
                ring.draw(c, if (s == 6) 0.5f else 0f, 10, floatArrayOf(0.08f, 0.16f, 0.24f, 0.36f, 0.50f, 1f, 1f)[s], 1f, k, floatArrayOf(0.12f, 0.45f, 1f)) { pic() }
                c.restore()
            }
        }
        GateView({ Way.step("systems", g.at()) }) {
            // Its own games open over it: they draw the gate themselves, from the first moment on.
            if (zoom() > 0f && look.joined && systems[g.wrap(g.target.intValue)].games.isNotEmpty()) null
            else { val p = g.at(); val b = floor(p + 1e-4f).toInt(); GateShot(now.value[b]?.gate(), now.value[b + 1]?.gate(), clamp01(p - b), 0f) }
        }
        val gone: () -> Float = { if (look.full) 1f - step01(0f, 0.22f, zoom()) else 1f }
        for (i in (base - 1)..(base + 2)) if (g.real(i)) key("n$i") { GateName(u, systems[g.wrap(i)], artDir) { near(i - g.at()) * gone() } }
        if (look.arrows == Arrows.On && n > 1) SideArrows(u, GATE_Y, 330f, gone)
    }
}

// ---------------------------------------------------------------- the games around the gate

/** Under the gate: only the system's logo, big (user: without the number of games). */
private const val LOGO_BIG = 1.4f
@Composable
private fun GateName(u: Units, e: SystemEntry, artDir: File?, alpha: () -> Float) {
    val file = remember(e.def.id, Pics.version) { if (LocalLogos.wanted()) Pics.find(artDir?.parentFile?.let { File(it, "logos") }, e.def.id) else null }
    val w = NAME_W * LOGO_BIG; val h = NAME_H * LOGO_BIG
    Box(Modifier.offset(u.dp((SCREEN_W - w) / 2), u.dp(594f)).size(u.dp(w), u.dp(h)).graphicsLayer { this.alpha = alpha() }, contentAlignment = Alignment.Center) {
        if (file != null) { val logo by rememberLogo(u, file, bigger = LOGO_BIG); logo?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) } }
        else BasicText(e.def.name, style = style(u, 50f, FontWeight.Bold, shadow = true), maxLines = 1)
    }
    if (e.def.id in Bios.without) Box(Modifier.offset(u.dp(280f), u.dp(692f)).width(u.dp(400f)).graphicsLayer { this.alpha = alpha() }, contentAlignment = Alignment.TopCenter) { BasicText("BIOS missing", style = style(u, 16f, color = Color(0xFFC4D2EE), shadow = true)) }
}

/** How many covers stand around the gate: a short list goes round more than once, a long one shows ten at a time (they change behind the gate). */
private fun around(n: Int) = if (n == 1) 1 else n.coerceIn(8, 10)

/** A cover on its way: [an] = its angle (0 = in front), [come] 0..1 = out of the dark in a wide spiral to its place. */
private fun orbit(s: Spot3, an: Float, come: Float): Float {
    val k = 1f - (1f - come).pow(2.6f); val a = an + (1f - k) * 2.4f; val r = blend(1500f, 430f, k); val front = (cos(a) + 1f) / 2f
    s.x = sin(a) * r; s.y = -98f + (1f - front) * 205f + (1f - k) * 160f; s.z = (1f - front) * 620f; s.ry = sin(a) * -40f; s.a = clamp01(come * 3f)
    return front
}

private class Ring {
    val space = Space3().apply { vy = 60f }
    private val spots = Array(10) { Spot3() }; private val order = IntArray(10); private val which = IntArray(10); private val fronts = FloatArray(10); private val offs = FloatArray(10)
    private val hole = android.graphics.Path().apply { addCircle(SCREEN_W / 2, GAMES_Y, 252f, android.graphics.Path.Direction.CW) }

    fun draw(c: android.graphics.Canvas, p: Float, n: Int, open: Float, frontAlpha: Float, k: Float, accent: FloatArray, cover: (Int) -> ImageBitmap?) {
        val cnt = around(n)
        for (i in 0 until cnt) {
            var x = i - p + cnt / 2f; x -= cnt * floor(x / cnt); x -= cnt / 2f
            val s = spots[i]; val come = if (open >= 1f) 1f else clamp01((open - abs(x) * 0.05f) / 0.48f)
            fronts[i] = orbit(s, x / cnt * 2f * PI.toFloat(), come); offs[i] = x; which[i] = (p + x).roundToInt(); order[i] = i
        }
        // Far ones first.
        for (i in 1 until cnt) { val o = order[i]; var j = i - 1; while (j >= 0 && spots[order[j]].z < spots[o].z) { order[j + 1] = order[j]; j-- }; order[j + 1] = o }
        for (q in 0 until cnt) {
            val i = order[q]; val s = spots[i]; if (s.a <= 0.004f) continue
            val b = cover(which[i])?.asAndroidBitmap() ?: continue
            val near = ease(clamp01(1f - abs(offs[i]))); val bw = (b.width - 2 * MARGIN) / k; val bh = (b.height - 2 * MARGIN) / k
            val fit = minOf((210f + 60f * near) / bw, (250f + 66f * near) / bh)
            s.w = bw * fit; s.h = bh * fit; s.y += near * 6f; val behind = s.z > 310f; s.z -= 40f * near
            s.dim = blend(0.35f, 1f, fronts[i] * fronts[i]); s.fog = (1f - fronts[i]) * 0.3f; if (abs(offs[i]) < 0.5f) s.a *= frontAlpha
            if (behind) { c.save(); c.clipOutPath(hole) }
            space.panel(c, b, s, 5f, 0.6f, near * 0.7f, accent, bw, bh)
            if (behind) c.restore()
        }
    }
}

@Composable
internal fun GameGate(u: Units, l: ListOf, entry: SystemEntry, fade: () -> Float) {
    val look = LocalLook.current; val ctx = LocalContext.current; val n = l.games.size; val k = u.pxPerUnit / u.fine
    val g = rememberGlider(l.games, n, l.f, n > 1, look, 0.21f)
    val base by remember(g) { derivedStateOf { floor(g.at()).toInt() } }
    val t = g.target.intValue; val half = around(n) / 2 + 1
    val joined = look.joined && !l.many
    // No opening (another system with L2 / R2, another tab): the covers come in by themselves, and the gate turns from the last world into the new one.
    val whole = remember { l.open() >= 1f }
    val came = remember { Animatable(if (whole && look.full) 0f else 1f) }
    val before = remember { if (whole && look.full && !l.many) Gates.last else null }
    LaunchedEffect(Unit) { if (came.value < 1f) came.animateTo(1f, tween(1100, easing = LinearEasing)) }

    val artDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "systems") } }
    val home = if (joined) systemWorld(u, entry, artDir, false) else null
    val worlds = HashMap<Int, World>()
    for (i in ((base - 1)..(base + 2)) + ((t - 1)..(t + 1))) if (i !in worlds && g.real(i)) key(i) { worlds[i] = gameWorld(u, l.files(g.wrap(i))) }
    val covers = HashMap<Int, State<ImageBitmap?>>()
    for (i in (base - half)..(base + half + 1)) if (g.real(i)) key("c$i") { val at = g.wrap(i); val f = l.files(at)
        covers[i] = rememberMade(orbitId(l.games[at], f, k)) { read -> paintOrbit(l.games[at], f, k, read) } }
    val now = rememberUpdatedState(worlds as Map<Int, World>); val cards = rememberUpdatedState(covers as Map<Int, State<ImageBitmap?>>)
    val seen = remember(g) { floatArrayOf(-1f) }
    val away by animateFloatAsState(if (Nav.details && u.k == 1f) 0f else 1f, tween(180), label = "details")

    // The video plays inside the gate; the cover in front steps aside for it.
    val clip = if (l.playing) l.files(g.wrap(t)).video else null
    var ready by remember(clip) { mutableStateOf(false) }
    val film by animateFloatAsState(if (clip != null && ready) 1f else 0f, tween(260), label = "clip")

    Box(Modifier.fillMaxSize().clipToBounds().then(if (!l.touch) Modifier else Modifier.glide(g, u, 230f, l::go,
        tap = { x, y -> if (abs(x - SCREEN_W / 2) < 150f || inGate(x, y, GAMES_Y) && film > 0.5f) l.play(ctx) else l.go(g.wrap(g.target.intValue + if (x > SCREEN_W / 2) 1 else -1)) },
        hold = { x, _ -> if (abs(x - SCREEN_W / 2) < 240f) l.about() }))) {
        GateView({ Way.step("games", g.at()) }) {
            val p = g.at(); val e = l.open(); val here = now.value[p.roundToInt()]?.gate()
            if (joined && e < 1f) {
                // The system's world turns into the first game's, as soon as that is there.
                val clock = Beat.t.floatValue
                if (here != null && seen[0] < 0f) seen[0] = if (e < 0.06f) clock - 1f else clock
                val f = if (here == null) 0f else minOf(ease(clamp01(e * 1.75f - 0.10f)), ease(clamp01((clock - seen[0]) / 0.35f)))
                GateShot(home?.gate(), here, f, e)
            } else if (before != null && came.value < 1f) GateShot(before, here, ease(clamp01(came.value * 1.5f)), 1f)
            else {
                val b = floor(p + 1e-4f).toInt(); val f = clamp01(p - b); val a = now.value[b]?.gate()
                if (f == 0f && a != null) Gates.last = a
                GateShot(a, now.value[b + 1]?.gate(), f, 1f)
            }
        }
        if (clip != null) key(t) {
            val edge = now.value[t]?.gate()?.accent ?: floatArrayOf(0.12f, 0.45f, 1f); val r = 243f
            Box(Modifier.offset(u.dp(SCREEN_W / 2 - r), u.dp(GAMES_Y - r)).size(u.dp(2 * r)).graphicsLayer { alpha = clamp01(1f - 6f * abs(t - g.at())) * (0.02f + 0.98f * film) }.clip(CircleShape).background(Color.Black), contentAlignment = Alignment.Center) {
                Clip(u, clip, 2 * r, 2 * r, { ready = true }, fill = true, sound = l.sound, cut = 0.9f..2.1f)
                Canvas(Modifier.fillMaxSize()) { val c = Color(edge[0], edge[1], edge[2]); drawRect(Brush.radialGradient(0.80f to Color.Transparent, 0.94f to c.copy(alpha = 0.28f), 1f to c.copy(alpha = 0.95f), radius = size.width / 2)) }
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = away }) {
            Sets(look, g) { at ->
                val ring = remember { Ring() }
                Canvas(Modifier.fillMaxSize()) {
                    val c = drawContext.canvas.nativeCanvas; val p = at(); val open = minOf(l.open(), came.value)
                    c.save(); c.scale(u.pxPerUnit, u.pxPerUnit)
                    ring.draw(c, p, n, open, 1f - film, k, now.value[p.roundToInt()]?.gate()?.accent ?: floatArrayOf(0.12f, 0.45f, 1f)) { cards.value[it]?.value }
                    c.restore()
                }
            }
            // Darker at the bottom, for the name.
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = step01(0.5f, 1f, l.open()) }) {
                drawRect(Brush.verticalGradient(0f to Color(0x00010206), 0.55f to Color(0xA6010206), 1f to Color(0xB3010206), startY = u.px(560f), endY = u.px(680f)), Offset(0f, u.px(560f)), Size(size.width, u.px(160f)))
            }
            for (i in base..base + 1) if (g.real(i)) key("n$i") {
                NameUnder(u, l, g.wrap(i), centred = true, x = if (l.many) 110f else 50f, y = 626f, w = if (l.many) 740f else 860f, size = 30f, year = true) { near(i - g.at()) * step01(0.42f, 0.62f, l.open()) }
            }
        }
        if (joined) {
            val opening by remember { derivedStateOf { l.open() < 0.5f } }
            if (opening) GateName(u, entry, artDir) { 1f - step01(0f, 0.22f, l.open()) }
        }
        if (!l.many) HeadLogo(u, entry, artDir) { away * step01(0.6f, 1f, l.open()) }
    }
}

// ---------------------------------------------------------------- writing (Portal, Time machine)

/** The system's logo at the top left of its game list (or its name, if the user wants text). */
@Composable
internal fun HeadLogo(u: Units, e: SystemEntry, artDir: File?, alpha: () -> Float) {
    val file = remember(e.def.id, Pics.version) { if (LocalLogos.wanted()) Pics.find(artDir?.parentFile?.let { File(it, "logos") }, e.def.id) else null }
    val m = Modifier.offset(u.dp(42f), u.dp(26f)).graphicsLayer { this.alpha = alpha() }
    if (file != null) { val logo by rememberLogo(u, file, left = true); logo?.let { Image(it, null, m.size(u.dp(190f), u.dp(190f * NAME_H / NAME_W)), contentScale = ContentScale.FillBounds) } }
    else BasicText(e.def.name, m.padding(top = u.dp(4f)), style = style(u, 24f, FontWeight.Bold, shadow = true), maxLines = 1)
}
internal object LocalLogos { fun wanted() = Themes.look().let { it.theme == Theme.LiteBlue || it.names == Names.Logo } }

/** A game's name (smaller if it is long) with its star, and a line about it. */
@Composable
internal fun NameUnder(u: Units, l: ListOf, i: Int, centred: Boolean, x: Float, y: Float, w: Float, size: Float, year: Boolean, alpha: () -> Float) {
    val ctx = LocalContext.current; val g = l.games[i]; val e = l.entryOf(i)
    val line by produceState("", g.path, l.many, Pics.version) { value = withContext(Dispatchers.IO) {
        val f = infoOf(l.root, e, g)?.let { if (year) it else GameInfo(it.name, null, it.genre, it.players, it.developer, it.publisher, it.rating, it.description) }
        facts(f, if (l.many) e.def.name else null) } }
    val fave = !l.faves && Library.isFave(g.path); val room = w - if (fave) 36f else 0f
    val s = remember(g.name, room, size) { val p = android.text.TextPaint().apply { typeface = selawik(ctx, R.font.selawik_bold); textSize = size }; val need = p.measureText(g.name) + 4f; if (need > room) (size * room / need).coerceAtLeast(size * 0.7f) else size }
    Column(Modifier.offset(u.dp(x), u.dp(y)).width(u.dp(w)).graphicsLayer { this.alpha = alpha() }, horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
        Row(horizontalArrangement = Arrangement.spacedBy(u.dp(12f)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(g.name, Modifier.weight(1f, fill = false), style = style(u, s, FontWeight.Bold, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (fave) Star(Modifier.size(u.dp(23f)))
        }
        BasicText(line, Modifier.padding(top = u.dp(3f)), style = style(u, 19f, color = Color(0xFFC4D2EE), shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

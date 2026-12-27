package org.stocklite.launcher

import android.app.Activity
import android.content.Context
import android.media.ThumbnailUtils
import android.util.Size
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

// One game's art: the edit page (what it has now) and the gallery (choose another background, cover or video).

internal fun kindName(kind: String) = when (kind) { Art.BACK -> "Background"; Art.COVER -> "Cover"; else -> "Video" }

private fun fileOf(dir: File, kind: String, base: String): File? =
    if (kind == Art.VIDEO) File(File(dir, kind), "$base.mp4").takeIf { it.isFile } else Pics.find(File(dir, kind), base)

/** A still from a video file. */
@Composable
private fun rememberStill(f: File?) = produceState<ImageBitmap?>(null, f?.path, Pics.version) {
    value = if (f == null) null else withContext(Dispatchers.IO) { runCatching { ThumbnailUtils.createVideoThumbnail(f, Size(640, 640), null).asImageBitmap() }.getOrNull() }
}

@Composable
private fun PlayMark(u: Units, m: Modifier) = Canvas(m) {
    drawCircle(Color(0x99101217))
    val s = size.width
    drawPath(Path().apply { moveTo(s * 0.40f, s * 0.30f); lineTo(s * 0.72f, s * 0.5f); lineTo(s * 0.40f, s * 0.70f); close() }, Color.White)
}

// ---------------------------------------------------------------- the edit page

/** Focus of Edit.row: three pictures in a row, then the button under them. */
internal val EDIT_KINDS = listOf(Art.BACK, Art.COVER, Art.VIDEO)

@Composable
internal fun EditPage(u: Units) {
    val ctx = LocalContext.current
    val m = Edit.item ?: return
    val v = Pics.version
    val dir = remember(m.def.id) { Edit.dir(ctx, m) }
    val files = remember(m.def.id, m.base, v) { EDIT_KINDS.map { fileOf(dir, it, m.base) } }
    val states = remember(m.def.id, m.base, v) { EDIT_KINDS.map { Edit.state(ctx, m, it) } }
    val facts = remember(m.def.id, m.base, v) { Art.readInfo(Art.infoFile(dir, m.base)).let { o ->
        listOf(m.def.name, o.optString("year"), o.optString("genre"), o.optString("developer")).filter { it.isNotBlank() }.joinToString("  •  ") } }
    // The game's own background, softly behind everything.
    val behind by rememberPic(files[0], u.px(SCREEN_W).roundToInt(), u.px(SCREEN_H).roundToInt(), dim = 0.6f)
    if (files[0] != null) behind?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.canvas.copy(alpha = 0.55f), 0.5f to C.canvas.copy(alpha = 0.35f), 1f to C.canvas.copy(alpha = 0.92f))))

    BasicText(m.game.name, Modifier.offset(u.dp(60f), u.dp(34f)).width(u.dp(620f)), style = style(u, 32f, FontWeight.Bold, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
    BasicText(facts, Modifier.offset(u.dp(60f), u.dp(80f)).width(u.dp(820f)), style = style(u, 19f, color = C.text2, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)

    val shape = RoundedCornerShape(u.dp(14f))
    val xs = listOf(60f, 398f, 580f); val ws = listOf(320f, 164f, 320f); val top = 144f; val h = 250f
    EDIT_KINDS.forEachIndexed { i, kind ->
        val on = Edit.row == i; val f = files[i]
        Box(Modifier.offset(u.dp(xs[i]), u.dp(top)).size(u.dp(ws[i]), u.dp(h)).clip(shape).background(if (on) C.focus else Color(0xCC191D25))
            .then(Modifier.border(u.dp(if (on) 4f else 1f), if (on) C.blue else Color(0x33FFFFFF), shape))
            .clickable(interactionSource = null, indication = null) { if (on) Edit.action(ctx as Activity, i) else Edit.row = i }, contentAlignment = Alignment.Center) {
            val inner = Modifier.offset(0.dpOf(), 0.dpOf()).size(u.dp(ws[i] - 8f), u.dp(h - 8f)).clip(RoundedCornerShape(u.dp(11f)))
            if (f == null) BasicText("No ${kindName(kind).lowercase()} yet", Modifier.width(u.dp(ws[i] - 30f)), style = style(u, 19f, color = C.text2).copy(textAlign = TextAlign.Center))
            else if (kind == Art.VIDEO) {
                val still by rememberStill(f)
                Box(inner.background(Color.Black), contentAlignment = Alignment.Center) {
                    still?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    if (on) Clip(u, f, ws[i] - 8f, h - 8f) else PlayMark(u, Modifier.size(u.dp(56f)))
                }
            } else {
                val pic by rememberPic(f, u.px(ws[i]).roundToInt(), u.px(h).roundToInt())
                pic?.let { Image(it, null, inner, contentScale = if (kind == Art.COVER) ContentScale.Fit else ContentScale.Crop) }
            }
        }
        BasicText(kindName(kind), Modifier.offset(u.dp(xs[i] + 4f), u.dp(top + h + 12f)), style = style(u, 22f, FontWeight.Bold, if (on) C.text else C.text2, shadow = true))
        BasicText(states[i], Modifier.offset(u.dp(xs[i] + 4f), u.dp(top + h + 42f)).width(u.dp(ws[i])), style = style(u, 17f, color = if (f == null) C.warn else C.text2, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    fun tap(i: Int) { if (Edit.row == i) Edit.action(ctx as Activity, i) else Edit.row = i }
    SettingRow(u, 500f, "Search by another name", if (Scraper.signedIn) "Type a simpler title and all its art is downloaded" else "Needs a ScreenScraper account", "", Edit.row == 3, x = 60f, w = 840f, h = 86f) { tap(3) }
    val a = if (Edit.row < 3) "A  " + (if (files[Edit.row] == null) "Add" else "Change") else "A  Search"
    BasicText(Scraper.looking ?: (a + (if (Edit.row < 3 && files[Edit.row] != null) "        X  Remove" else "") + "        B  Back"),
        Modifier.offset(u.dp(60f), u.dp(660f)).width(u.dp(820f)), style = style(u, 20f, color = C.text2))
}

private fun Int.dpOf() = androidx.compose.ui.unit.Dp(this.toFloat())

// ---------------------------------------------------------------- the gallery

/** Everything to choose from, as a strip to move through: what the game has now, ScreenScraper's, your own file. */
object Gallery {
    var item by mutableStateOf<Scraper.Item?>(null); private set
    var kind by mutableStateOf(Art.BACK); private set
    private var spots by mutableStateOf(mapOf<String, Int>())        // focus per kind
    val at get() = spots[kind] ?: 0

    /** One tile. file = what the game has now; offer = one of ScreenScraper's; neither = your own file. */
    class Tile(val file: File?, val offer: Scraper.Offer?, val now: Boolean = file != null)

    fun tiles(ctx: Context, m: Scraper.Item): List<Tile> = buildList {
        fileOf(Edit.dir(ctx, m), kind, m.base)?.let { add(Tile(it, null)) }
        for (o in Scraper.offers.list) if (o.kind == kind) add(Tile(null, o))
        add(Tile(null, null))
    }

    /** The focused offer at full size, once it is loaded. */
    var loaded by mutableStateOf<Pair<String, File?>?>(null)
    private var busy = false

    fun open(ctx: Context, m: Scraper.Item, kind: String) {
        item = m; this.kind = kind; spots = emptyMap(); loaded = null
        Scraper.loadOffers(ctx, m)
    }
    fun close() { item = null; loaded = null }
    fun focus(i: Int) { spots = spots + (kind to i) }
    fun turn(step: Int) { kind = EDIT_KINDS[Math.floorMod(EDIT_KINDS.indexOf(kind) + step, EDIT_KINDS.size)]; loaded = null }
    fun show(k: String) { kind = k; loaded = null }

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val m = item ?: return
        val tiles = tiles(act, m); val i = at.coerceIn(0, tiles.size - 1)
        when {
            code == KeyEvent.KEYCODE_DPAD_LEFT -> if (i > 0) focus(i - 1) else if (repeat == 0) focus(tiles.size - 1)
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (i < tiles.size - 1) focus(i + 1) else if (repeat == 0) focus(0)
            repeat != 0 -> {}
            code == KeyEvent.KEYCODE_BUTTON_L1 -> turn(-1)
            code == KeyEvent.KEYCODE_BUTTON_R1 -> turn(1)
            code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER -> use(act, tiles[i])
            code == KeyEvent.KEYCODE_BUTTON_Y -> position(act, tiles[i])
            code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE -> if (!busy) close()
        }
    }

    /** The whole picture file of a tile, if it is here already. */
    private fun ready(t: Tile): File? = t.file ?: t.offer?.let { o -> loaded?.takeIf { it.first == o.key }?.second }

    fun use(act: Activity, t: Tile) {
        val m = item ?: return
        if (busy) return
        val o = t.offer
        if (o == null) { if (t.file == null) Edit.ownFile(act, m, kind) else close(); return }       // own file / keep what is there
        val f = ready(t) ?: run { Nav.message = if (loaded?.first == o.key) "This one can't be used" else "Still loading…"; return }
        busy = true
        val k = kind
        Thread {
            val ok = Scraper.useOffer(Edit.dir(act, m), m.base, o, f)
            Art.onMain { busy = false; if (ok) close(); Nav.message = if (ok) "${kindName(k)} saved" else "Could not save it" }
        }.start()
    }

    /** Y on a background: move and zoom it before it is saved. */
    fun position(act: Activity, t: Tile) {
        val m = item ?: return
        if (kind != Art.BACK || (t.offer == null && t.file == null)) return
        val f = ready(t) ?: run { Nav.message = "Still loading…"; return }
        Crop.open(f, m.def, shade = 0.5f) { b -> if (Art.savePicture(Edit.dir(act, m), Art.BACK, m.base, b)) "Background saved" else "Could not save the picture" }
    }
}

internal const val STRIP_Y = 536f
internal const val STRIP_H = 104f

@Composable
internal fun GalleryPage(u: Units) {
    val ctx = LocalContext.current
    val m = Gallery.item ?: return
    val kind = Gallery.kind
    val v = Pics.version
    val offers = Scraper.offers
    val tiles = remember(m.base, m.def.id, kind, v, offers) { Gallery.tiles(ctx, m) }
    val at = Gallery.at.coerceIn(0, tiles.size - 1)
    val t = tiles[at]
    val o = t.offer
    val backNow = remember(m.def.id, m.base, v) { fileOf(Edit.dir(ctx, m), Art.BACK, m.base) }

    // The focused one: the small picture at once, the whole file as soon as it is here.
    val small by produceState<Pair<String, File?>?>(null, o?.key) { value = if (o == null) null else o.key to Scraper.small(ctx, o) }
    LaunchedEffect(o?.key, kind) {
        if (o == null) return@LaunchedEffect
        delay(220)                  // not while running along the strip
        val f = Scraper.full(ctx, o)
        Gallery.loaded = o.key to f
    }
    val whole = if (o == null) t.file else Gallery.loaded?.takeIf { it.first == o.key }?.second
    val failed = o != null && Gallery.loaded?.let { it.first == o.key && it.second == null } == true
    val smallNow = small?.takeIf { it.first == o?.key }?.second
    val still = LocalLook.current.motion == Motion.None

    // Behind: the background itself (that is what is being chosen), or the game's present one, dark.
    val bigW = u.px(SCREEN_W).roundToInt(); val bigH = u.px(SCREEN_H).roundToInt()
    if (kind == Art.BACK) {
        val big by rememberPic(whole ?: smallNow, bigW, bigH)
        if (o != null || t.file != null) big?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    } else {
        val big by rememberPic(backNow, bigW, bigH, dim = 0.6f)
        if (backNow != null) big?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.canvas.copy(alpha = 0.72f), 0.2f to Color.Transparent, 0.56f to Color.Transparent,
        0.72f to C.canvas.copy(alpha = 0.86f), 1f to C.canvas.copy(alpha = 0.97f))))

    // In the middle: the cover or the clip, big.
    Box(Modifier.offset(u.dp(180f), u.dp(96f)).size(u.dp(600f), u.dp(378f)), contentAlignment = Alignment.Center) {
        if (o == null && t.file == null) {
            BasicText("Use a ${if (kind == Art.VIDEO) "video" else "picture"} from your SD card\nor the internal storage", style = style(u, 24f, shadow = true).copy(textAlign = TextAlign.Center, lineHeight = u.sp(34f)))
        } else if (kind == Art.COVER) {
            val pic by rememberPic(whole ?: smallNow, u.px(600f).roundToInt(), u.px(378f).roundToInt())
            if (whole != null || smallNow != null) pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        } else if (kind == Art.VIDEO) {
            val pic by rememberPic(smallNow, u.px(504f).roundToInt(), u.px(378f).roundToInt())
            if (whole == null && smallNow != null) pic?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f }, contentScale = ContentScale.Fit) }
            if (whole != null) Clip(u, whole, 600f, 378f)
            else BasicText(if (failed) "This video doesn't play on this device" else "Loading the video…", style = style(u, 22f, FontWeight.SemiBold, shadow = true))
        }
        if (failed && kind != Art.VIDEO) BasicText("Could not load it", style = style(u, 22f, shadow = true))
    }

    // Top: which of the three, L1/R1.
    Row(Modifier.offset(u.dp(60f), u.dp(34f)), horizontalArrangement = Arrangement.spacedBy(u.dp(30f))) {
        for (k in EDIT_KINDS) Box(Modifier.clickable(interactionSource = null, indication = null) { Gallery.show(k) }) {
            BasicText(kindName(k), style = style(u, 24f, if (k == kind) FontWeight.Bold else FontWeight.Normal, if (k == kind) C.text else C.text2, shadow = true))
            if (k == kind) Box(Modifier.align(Alignment.BottomStart).offset(y = u.dp(8f)).size(u.dp(34f), u.dp(4f)).clip(RoundedCornerShape(u.dp(2f))).background(C.blue))
        }
    }

    // What the focused one is.
    val title = if (o != null) o.title else if (t.file != null) "What you have now" else "Your own file"
    val side = if (o != null) o.from else if (t.file != null) Edit.state(ctx, m, kind) else ""
    Row(Modifier.offset(u.dp(60f), u.dp(492f)), horizontalArrangement = Arrangement.spacedBy(u.dp(14f)), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, style = style(u, 24f, FontWeight.Bold, shadow = true))
        BasicText(side, style = style(u, 19f, color = C.text2, shadow = true))
    }
    val n = tiles.count { it.offer != null }
    BasicText(when { offers.loading -> "Asking ScreenScraper…"; offers.note != null -> offers.note; n == 0 -> "ScreenScraper has none"; else -> "${at + 1} / ${tiles.size}" },
        Modifier.offset(u.dp(440f), u.dp(495f)).width(u.dp(460f)), style = style(u, 18f, color = if (offers.note != null) C.warn else C.text2, shadow = true).copy(textAlign = TextAlign.End), maxLines = 1, overflow = TextOverflow.Ellipsis)

    // The strip.
    val w = if (kind == Art.COVER) 92f else 138f
    val pitch = w + 12f
    val fit = (840f / pitch).toInt()
    val first by animateFloatAsState((at - fit / 2).coerceIn(0, (tiles.size - fit).coerceAtLeast(0)).toFloat(), if (still) snap() else tween(220), label = "strip")
    for (i in (first.toInt() - 1).coerceAtLeast(0)..(first.toInt() + fit + 1).coerceAtMost(tiles.size - 1)) key(kind, tiles[i].offer?.key ?: if (tiles[i].file != null) "now" else "own") {
        StripTile(u, ctx, tiles[i], kind, w, i == at, Modifier.offset { IntOffset(u.px(60f + (i - first) * pitch).roundToInt(), u.px(STRIP_Y).roundToInt()) }) {
            if (Gallery.at == i) Gallery.use(ctx as Activity, tiles[i]) else Gallery.focus(i) }
    }
    val a = if (o != null) "A  Use this" else if (t.file != null) "A  Keep this" else "A  Choose a file"
    BasicText(a + (if (kind == Art.BACK && (o != null || t.file != null)) "        Y  Move and zoom" else "") + "        L1 R1  ${EDIT_KINDS.filter { it != kind }.joinToString(" / ") { kindName(it) }}        B  Back",
        Modifier.offset(u.dp(60f), u.dp(662f)).width(u.dp(860f)), style = style(u, 19f, color = C.text2))
}

@Composable
internal fun StripTile(u: Units, ctx: Context, t: Gallery.Tile, kind: String, w: Float, on: Boolean, m: Modifier, tap: () -> Unit) {
    val shape = RoundedCornerShape(u.dp(10f))
    val o = t.offer
    Box(m.size(u.dp(w), u.dp(STRIP_H)).graphicsLayer { val s = if (on) 1.06f else 1f; scaleX = s; scaleY = s }.clip(shape).background(C.panel)
        .clickable(interactionSource = null, indication = null) { tap() }, contentAlignment = Alignment.Center) {
        if (o == null && t.file == null) Canvas(Modifier.size(u.dp(34f))) {
            val s = size.width; val c = s / 2; val sw = u.px(4f)
            drawLine(Color.White, Offset(c, 0f), Offset(c, s), sw, StrokeCap.Round); drawLine(Color.White, Offset(0f, c), Offset(s, c), sw, StrokeCap.Round)
        } else {
            val small by produceState<File?>(null, o?.key) { if (o != null) value = Scraper.small(ctx, o) }
            val scale = if (kind == Art.COVER) ContentScale.Fit else ContentScale.Crop
            if (o == null && kind == Art.VIDEO) { val p by rememberStill(t.file); p?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = scale) } }
            else { val p by rememberPic(t.file ?: small, u.px(w).roundToInt(), u.px(STRIP_H).roundToInt()); p?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = scale) } }
            if (kind == Art.VIDEO) PlayMark(u, Modifier.size(u.dp(34f)))
            if (t.now) BasicText("NOW", Modifier.align(Alignment.TopStart).offset(u.dp(6f), u.dp(6f)).clip(RoundedCornerShape(u.dp(5f))).background(C.blue).width(u.dp(46f)),
                style = style(u, 13f, FontWeight.Bold).copy(textAlign = TextAlign.Center))
        }
        Box(Modifier.fillMaxSize().border(u.dp(if (on) 4f else 1f), if (on) C.blue else Color(0x33FFFFFF), shape))
    }
}

package org.stocklite.launcher

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.roundToInt

/**
 * Another picture for a system, as a strip like a game's gallery: the one it has now, frontBlue's own, a game searched by
 * name, the backgrounds of the user's own games (no Wi-Fi needed), ScreenScraper's photos of the machine, and + = a file.
 */
object SysGallery {
    var def by mutableStateOf<SystemDef?>(null); private set
    private var focus by mutableStateOf("now")                    // by name, not number: more tiles come in while one is chosen
    class Local(val game: Game, val file: File)
    var games by mutableStateOf<List<Local>>(emptyList()); private set
    var loaded by mutableStateOf<Pair<String, File?>?>(null)      // the focused offer at full size
    var busy by mutableStateOf(false); private set

    class Tile(val key: String, val title: String, val from: String, val pic: Gallery.Tile, val game: Game? = null)

    fun open(ctx: Context, d: SystemDef) {
        def = d; focus = "now"; loaded = null; games = emptyList(); busy = false
        Scraper.forgetSystemOffers()
        Scraper.loadSystemOffers(ctx, d)
        val dir = File(File(ctx.getExternalFilesDir("media"), d.media), Art.BACK)
        val all = Library.systems.firstOrNull { it.def.id == d.id }?.games ?: emptyList()
        Thread {
            // Real artwork only: a small one is a screenshot of the game, too rough to fill the screen.
            val l = all.mapNotNull { g -> Pics.find(dir, artBase(g.path))?.takeIf { wide(it) }?.let { Local(g, it) } }
            Art.onMain { if (def == d) games = l }
        }.start()
    }
    private fun wide(f: File): Boolean { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); return o.outWidth >= 900 }
    fun close() { if (def != null) Scraper.forgetSystemOffers(); def = null; loaded = null; games = emptyList() }
    fun focus(key: String) { focus = key }

    fun tiles(ctx: Context, d: SystemDef): List<Tile> = buildList {
        val dir = SystemPic.dir(ctx); val own = Art.isOwn(dir, d.id)
        Art.system(dir, d.id)?.let { add(Tile("now", "What you have now", if (own) "Your choice" else "frontBlue's picture", Gallery.Tile(it, null))) }
        if (own) Pics.find(dir, d.id)?.let { add(Tile("ours", if (d.app != null) "The app's icon" else "frontBlue's picture", "The original", Gallery.Tile(it, null, now = false))) }
        val o = Scraper.sysOffers
        for (x in o.found) add(Tile(x.key, x.title, x.from, Gallery.Tile(null, x)))
        for (g in games) add(Tile(g.file.path, g.game.name, "Your game's background", Gallery.Tile(g.file, null, now = false), g.game))
        for (x in o.list) add(Tile(x.key, x.title, x.from, Gallery.Tile(null, x)))
        add(Tile("own", "Your own picture", "", Gallery.Tile(null, null)))
    }.distinctBy { it.key }
    fun at(tiles: List<Tile>) = tiles.indexOfFirst { it.key == focus }.coerceAtLeast(0)

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val d = def ?: return
        val t = tiles(act, d); val i = at(t)
        when {
            code == KeyEvent.KEYCODE_DPAD_LEFT -> if (i > 0) focus = t[i - 1].key else if (repeat == 0) focus = t.last().key
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (i < t.size - 1) focus = t[i + 1].key else if (repeat == 0) focus = t[0].key
            code == KeyEvent.KEYCODE_BUTTON_L1 -> focus = t[(i - 5).coerceAtLeast(0)].key
            code == KeyEvent.KEYCODE_BUTTON_R1 -> focus = t[(i + 5).coerceAtMost(t.size - 1)].key
            repeat != 0 || busy -> {}
            code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER -> use(act, t[i])
            code == KeyEvent.KEYCODE_BUTTON_X -> Scraper.systemSearchDialog(act, d)
            code == KeyEvent.KEYCODE_BUTTON_Y -> SystemPic.askOurs(act, d, all = false)
            code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE -> close()
        }
    }

    fun use(act: Activity, t: Tile) {
        val d = def ?: return
        if (busy) return
        val o = t.pic.offer; val f = t.pic.file
        when {
            t.key == "now" -> SystemPic.adjust(act, d)
            t.key == "own" -> SystemPic.ownFile(act, d)
            t.key == "ours" -> SystemPic.askOurs(act, d, all = false)
            o != null -> {
                val l = loaded?.takeIf { it.first == o.key }
                val file = l?.second
                if (l == null) Nav.message = "Still loading…" else if (file == null) Nav.message = "This one can't be used" else SystemPic.place(act, d, file)
            }
            f != null && t.game != null -> {
                busy = true
                Thread {
                    val best = Scraper.bigger(act.applicationContext, d, t.game, f)
                    Art.onMain { busy = false; if (def == d) SystemPic.place(act, d, best) }
                }.start()
            }
        }
    }
}

@Composable
internal fun SysGalleryPage(u: Units) {
    val ctx = LocalContext.current
    val d = SysGallery.def ?: return
    val v = Pics.version; val offers = Scraper.sysOffers; val games = SysGallery.games
    val tiles = remember(d.id, v, offers, games) { SysGallery.tiles(ctx, d) }
    val at = SysGallery.at(tiles)
    val t = tiles[at]; val o = t.pic.offer
    val still = LocalLook.current.motion == Motion.None

    // The focused one fills the screen: the small picture at once, the whole file as soon as it is here.
    val small by produceState<Pair<String, File?>?>(null, o?.key) { value = if (o == null) null else o.key to Scraper.small(ctx, o) }
    LaunchedEffect(o?.key) {
        if (o == null) return@LaunchedEffect
        delay(220)                  // not while running along the strip
        val f = Scraper.fullSystem(ctx, o)
        SysGallery.loaded = o.key to f
    }
    val mine = SysGallery.loaded?.takeIf { it.first == o?.key }
    val show = if (o == null) t.pic.file else mine?.second ?: small?.takeIf { it.first == o.key }?.second
    val big by rememberPic(show, u.px(SCREEN_W).roundToInt(), u.px(SCREEN_H).roundToInt())
    if (show != null) big?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to C.canvas.copy(alpha = 0.72f), 0.2f to Color.Transparent, 0.56f to Color.Transparent,
        0.72f to C.canvas.copy(alpha = 0.86f), 1f to C.canvas.copy(alpha = 0.97f))))

    BasicText(d.name, Modifier.offset(u.dp(60f), u.dp(34f)).width(u.dp(600f)), style = style(u, 28f, FontWeight.Bold, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
    val middle = when {
        t.key == "own" -> "Use a picture from your SD card\nor the internal storage"
        mine != null && mine.second == null -> "Could not load it"
        SysGallery.busy -> "One moment…"
        else -> null
    }
    if (middle != null) Box(Modifier.offset(u.dp(180f), u.dp(246f)).width(u.dp(600f)), contentAlignment = Alignment.Center) {
        BasicText(middle, style = style(u, 24f, FontWeight.SemiBold, shadow = true).copy(textAlign = TextAlign.Center, lineHeight = u.sp(34f))) }

    Row(Modifier.offset(u.dp(60f), u.dp(492f)).width(u.dp(560f)), horizontalArrangement = Arrangement.spacedBy(u.dp(14f)), verticalAlignment = Alignment.CenterVertically) {
        BasicText(t.title, Modifier.weight(1f, fill = false), style = style(u, 24f, FontWeight.Bold, shadow = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText(t.from, style = style(u, 19f, color = C.text2, shadow = true), maxLines = 1)
    }
    BasicText(when { offers.loading -> "Asking ScreenScraper…"; offers.note != null -> offers.note; else -> "${at + 1} / ${tiles.size}" },
        Modifier.offset(u.dp(620f), u.dp(495f)).width(u.dp(280f)), style = style(u, 18f, color = if (offers.note != null) C.warn else C.text2, shadow = true).copy(textAlign = TextAlign.End), maxLines = 1, overflow = TextOverflow.Ellipsis)

    val w = 138f; val pitch = w + 12f; val fit = (840f / pitch).toInt()
    val first by animateFloatAsState((at - fit / 2).coerceIn(0, (tiles.size - fit).coerceAtLeast(0)).toFloat(), if (still) snap() else tween(220), label = "strip")
    for (i in (first.toInt() - 1).coerceAtLeast(0)..(first.toInt() + fit + 1).coerceAtMost(tiles.size - 1)) key(tiles[i].key) {
        StripTile(u, ctx, tiles[i].pic, Art.BACK, w, i == at, Modifier.offset { IntOffset(u.px(60f + (i - first) * pitch).roundToInt(), u.px(STRIP_Y).roundToInt()) }) {
            if (i == at) SysGallery.use(ctx as Activity, tiles[i]) else SysGallery.focus(tiles[i].key) }
    }
    val a = when (t.key) { "now" -> "A  Move and zoom"; "own" -> "A  Choose a file"; "ours" -> "A  Put it back"; else -> "A  Use this" }
    Row(Modifier.offset(u.dp(60f), u.dp(662f)), horizontalArrangement = Arrangement.spacedBy(u.dp(34f))) {
        BasicText(a, style = style(u, 19f, color = C.text2))
        BasicText("X  Search a game", Modifier.clickable(interactionSource = null, indication = null) { Scraper.systemSearchDialog(ctx as Activity, d) }, style = style(u, 19f, color = C.text2))
        if (tiles.any { it.key == "ours" }) BasicText(if (d.app != null) "Y  The app's icon" else "Y  frontBlue's picture", Modifier.clickable(interactionSource = null, indication = null) { SystemPic.askOurs(ctx as Activity, d, all = false) }, style = style(u, 19f, color = C.text2))
        BasicText("B  Back", style = style(u, 19f, color = C.text2))
    }
}

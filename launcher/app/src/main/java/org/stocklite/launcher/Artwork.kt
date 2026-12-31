package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.text.InputType
import android.util.Size
import android.view.KeyEvent
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

// Everything about pictures and videos: Settings > Artwork and its pages, the edit page of one game, the file
// picker and the positioning preview. Edit, Picker and Crop lie over the whole app (key handling: Overlay.onKey).

private fun isA(c: Int) = c == KeyEvent.KEYCODE_BUTTON_A || c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER
private fun isB(c: Int) = c == KeyEvent.KEYCODE_BACK || c == KeyEvent.KEYCODE_BUTTON_B || c == KeyEvent.KEYCODE_ESCAPE
private fun systemsDir(ctx: Context) = ctx.getExternalFilesDir("art")?.let { File(it, "systems") }

object Overlay {
    private val page get() = Edit.item != null || Gallery.item != null || SysGallery.def != null || Picker.open || Crop.src != null || Placer.def != null || Own.draft != null
    val open get() = page || LightAsk.title != null || CorePick.def != null || BiosAsk.miss != null || First.page != null
    val full get() = page
    /** Messages go to the top: the bottom holds the strip or the button hints. */
    val high get() = First.full || Gallery.item != null || SysGallery.def != null || Picker.open || Crop.src != null || Placer.def != null || Own.draft != null
    fun close() { LightAsk.close(); BiosAsk.close(); CorePick.close(); Placer.close(); Crop.close(); Picker.close(); Gallery.close(); SysGallery.close(); Edit.close(); Own.close() }
    /** The topmost one gets every key. */
    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        val act = ctx as? Activity ?: return true
        when {
            BiosAsk.miss != null -> BiosAsk.onKey(code, repeat)
            CorePick.def != null -> CorePick.onKey(act, code, repeat)
            LightAsk.title != null -> LightAsk.onKey(code, repeat)
            Placer.def != null -> Placer.onKey(act, code, repeat)
            Crop.src != null -> Crop.onKey(code, repeat)
            Picker.open -> Picker.onKey(code, repeat)
            First.page != null -> First.onKey(act, code, repeat)
            SysGallery.def != null -> SysGallery.onKey(act, code, repeat)
            Gallery.item != null -> Gallery.onKey(act, code, repeat)
            Edit.item == null && Own.draft != null -> Own.onKey(act, code, repeat)
            else -> Edit.onKey(act, code, repeat)
        }
        return true
    }
}

@Composable
fun Overlays(u: Units) {
    if (First.page != null) FirstPage(u)
    if (Overlay.full) Pages(u)
    if (emotionScreen) EmotionMenu() else { CorePopup(u); AskPopup(u) }
    BiosPopup(u)
}

@Composable
private fun Pages(u: Units) {
    Box(Modifier.fillMaxSize().background(C.canvas).pointerInput(Unit) { detectTapGestures { } }) {
        when {
            Placer.def != null -> { PlacerPage(u); Status(u) }
            Crop.src != null -> CropPage(u)
            Picker.open -> { PickerPage(u); Status(u) }
            SysGallery.def != null -> { SysGalleryPage(u); Status(u) }
            Gallery.item != null -> { GalleryPage(u); Status(u) }
            Edit.item == null && Own.draft != null -> { OwnPage(u); Status(u) }
            else -> { EditPage(u); Status(u) }
        }
    }
}

@Composable
private fun Head(u: Units, t: String) = Heading(u, 80f, 26f, t)

@Composable
private fun Foot(u: Units, t: String, w: Float = 620f) = BasicText(t, Modifier.offset(x = u.dp(80f), y = u.dp(660f)).width(u.dp(w)),
    style = style(u, 20f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)

/** Counts are read again when a page opens, a download ends or a picture changed. */
@Composable
private fun FreshReport(live: Boolean = false) {
    val ctx = LocalContext.current
    val running = Scraper.status.running
    LaunchedEffect(running, Pics.version, Library.systems) {
        do { withContext(Dispatchers.IO) { Scraper.report(ctx) }; delay(3000) } while (live && Scraper.status.running)
    }
}

private fun games(n: Int) = if (n == 1) "1 game" else "$n games"

// ---------------------------------------------------------------- Settings > Artwork

/** Every row the page can have. Which ones are there depends on how far the user is: [artRows]. */
enum class ArtRow { Account, Pictures, All, Running, New, Videos, Fix, Clear, Systems, Games }

/**
 * Step by step: sign in -> first download (pictures, or pictures and videos) -> only new games, and fixing what is missing. While a download runs
 * only its progress is there. The last two (system pictures, all games) are a section of their own, always there.
 */
fun artRows(): List<ArtRow> = buildList {
    if (!Scraper.known) return@buildList
    val scraped = Scraper.scraped
    if (Scraper.status.running) add(ArtRow.Running)
    else {
        add(ArtRow.Account)
        if (Scraper.signedIn) {
            if (!scraped) { add(ArtRow.Pictures); add(ArtRow.All) }
            else { if (Scraper.fresh > 0) add(ArtRow.New); if (!Scraper.wantVideos) add(ArtRow.Videos) }
        }
        if (scraped && Scraper.toFix.isNotEmpty()) add(ArtRow.Fix)
        if (Scraper.gotAny) add(ArtRow.Clear)
    }
    add(ArtRow.Systems); add(ArtRow.Games)
}

/** The focused row: the one the user went to while it is there, else the next thing to do. */
fun artFocus(rows: List<ArtRow> = artRows()): ArtRow? = Nav.artRow?.takeIf { it in rows }
    ?: (if (Scraper.signedIn) rows.firstOrNull { it != ArtRow.Account && it != ArtRow.Clear } else null) ?: rows.firstOrNull()

/** Two plain counters on top (not buttons): games with art, and games that miss some. */
@Composable
private fun Counter(u: Units, x: Float, n: Int, label: String, bg: Color, color: Color) {
    Box(Modifier.offset(x = u.dp(x), y = u.dp(80f)).size(u.dp(394f), u.dp(62f)).clip(RoundedCornerShape(u.dp(14f))).background(bg), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText("$n", style = style(u, 32f, FontWeight.Bold, color))
            BasicText("   $label", style = style(u, 20f, color = color))
        }
    }
}

@Composable
internal fun ArtworkPage(u: Units) {
    val ctx = LocalContext.current
    val st = Scraper.status
    FreshReport(live = true)
    Head(u, "Artwork")
    val rows = artRows()
    if (rows.isEmpty()) return
    val focus = artFocus(rows)
    val miss = Scraper.missing.size
    val counters = Scraper.scraped || st.running
    if (counters) {
        val ok = Scraper.items.size - miss
        Counter(u, 80f, ok, if (ok == 1) "game with art" else "games with art", Color(0xFF12305E), C.text)
        if (miss > 0) Counter(u, 486f, miss, if (miss == 1) "game missing art" else "games missing art", Color(0xFF3A1B20), C.warn)
        else Counter(u, 486f, 0, "missing", C.panel, C.text2)
    }
    fun tap(r: ArtRow) { if (focus == r) Nav.artworkAction(ctx, r) else Nav.artRow = r }
    val top = if (counters) 158f else 92f
    @Composable fun row(r: ArtRow, title: String, line: String, action: String, lineColor: Color = C.text2, lit: Boolean = false, fill: Float? = null) =
        SettingRow(u, top + rows.indexOf(r) * 78f, title, line, action, focus == r, lineColor = lineColor, lit = lit, h = 72f, fill = fill) { tap(r) }

    for (r in rows) androidx.compose.runtime.key(r) {
        when (r) {
            ArtRow.Account -> {
                val on = Scraper.signedIn; val note = Scraper.signInNote
                row(r, when { Scraper.signingIn -> "Signing in…"; on -> "Signed in as ${Scraper.user}"; else -> "Sign in to ScreenScraper" },
                    when {
                        Scraper.signingIn -> "Waiting for ScreenScraper…"
                        note != null -> note
                        on -> Scraper.quota.ifEmpty { "ScreenScraper account" }
                        else -> "Finds art for your games by itself (free account at screenscraper.fr)"
                    },
                    when { Scraper.signingIn -> ""; on -> "A  Sign out"; note != null -> "A  Try again"; else -> "A  Sign in" },
                    lineColor = if (on) C.text else if (note != null && !Scraper.signingIn) C.warn else C.text2, lit = on)
            }
            ArtRow.Pictures -> row(r, "Get pictures", "A cover and a background for ${games(Scraper.items.size)}", "A  Start")
            ArtRow.All -> row(r, "Get pictures and videos", "Also a short video of each game (takes longer and more space)", "A  Start")
            ArtRow.Running -> row(r, (if (Scraper.mode.video) "Getting pictures and videos" else "Getting pictures") + "   ${(st.part * 100).toInt()}%",
                st.line.ifEmpty { listOf(st.system, "${st.done} of ${st.total}", st.left).filter { it.isNotEmpty() }.joinToString("  •  ") },
                "A  Stop", lineColor = C.text, fill = st.part)
            ArtRow.New -> row(r, "Get art for new games", games(Scraper.fresh) + " not looked up yet", "A  Start")
            ArtRow.Videos -> row(r, "Get videos too", "You have pictures only so far", "A  Start")
            ArtRow.Fix -> row(r, "Fix missing art", games(Scraper.toFix.size) + "  •  search by another name, or add your own", "A  Open")
            ArtRow.Clear -> row(r, "Delete all downloaded art", if (Scraper.clearing) "One moment…" else "Removes it for every system, to free space or start over", "A  Delete")
            ArtRow.Systems, ArtRow.Games -> {}
        }
    }
    val y = top + (rows.size - 2) * 78f + 8f
    Box(Modifier.offset(x = u.dp(80f), y = u.dp(y)).size(u.dp(800f), u.dp(2f)).background(C.divider))
    SettingRow(u, y + 18f, "System pictures", "Choose another for any system", "", focus == ArtRow.Systems, w = 394f, h = 72f) { tap(ArtRow.Systems) }
    SettingRow(u, y + 18f, "All games by system", "See and edit any game", "", focus == ArtRow.Games, x = 486f, w = 394f, h = 72f) { tap(ArtRow.Games) }
    Foot(u, "B  Back" + if (st.running) "        You can play while it downloads" else if (Scraper.last.isNotEmpty()) "        ${Scraper.last}" else "")
}

// ---------------------------------------------------------------- all games by system

@Composable
internal fun OverviewPage(u: Units) {
    val st = Scraper.status
    FreshReport(live = true)
    val rows = Scraper.have
    val at = Nav.sysRow.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
    @Composable fun line(cells: List<String>, color: Color, bold: Boolean = false) {
        val w = if (bold) FontWeight.Bold else FontWeight.Normal
        BasicText(cells[0], Modifier.offset(x = u.dp(16f), y = u.dp(8f)).width(u.dp(300f)), style = style(u, 20f, w, color), maxLines = 1, overflow = TextOverflow.Ellipsis)
        for (i in 1..4) BasicText(cells[i], Modifier.offset(x = u.dp(184f + i * 120f), y = u.dp(8f)).width(u.dp(120f)),
            style = style(u, 20f, w, color).copy(textAlign = TextAlign.End), maxLines = 1)
    }
    Head(u, "All games by system")
    Box(Modifier.offset(x = u.dp(80f), y = u.dp(84f)).size(u.dp(800f), u.dp(42f))) { line(listOf("System", "Games", "Covers", "Backgrounds", "Videos"), C.text2) }
    val shown = 11; val h = 42f
    val first = (at - shown / 2).coerceIn(0, (rows.size - shown).coerceAtLeast(0))
    val shape = RoundedCornerShape(u.dp(10f))
    rows.drop(first).take(shown).forEachIndexed { k, r ->
        val i = first + k
        Box(Modifier.offset(x = u.dp(80f), y = u.dp(126f + k * h)).size(u.dp(800f), u.dp(h))
            .then(if (i == at) Modifier.clip(shape).background(C.focus).border(u.dp(2f), C.blue, shape) else Modifier)
            .clickable { if (Nav.sysRow == i) Nav.openSystemGames(i) else Nav.sysRow = i }) {
            line(listOf(r.name, "${r.games}", "${r.covers}", "${r.backs}", "${r.videos}"), C.text)
        }
    }
    Box(Modifier.offset(x = u.dp(80f), y = u.dp(600f)).size(u.dp(800f), u.dp(42f))) {
        line(listOf("All systems", "${rows.sumOf { it.games }}", "${rows.sumOf { it.covers }}", "${rows.sumOf { it.backs }}", "${rows.sumOf { it.videos }}"), C.text, bold = true)
    }
    if (st.running) Box(Modifier.offset(x = u.dp(80f), y = u.dp(644f)).size(u.dp(800f), u.dp(8f)).clip(RoundedCornerShape(u.dp(4f))).background(C.panel)) {
        Box(Modifier.size(u.dp(800f * st.part), u.dp(8f)).background(C.blue))
    }
    val mine = st.running && Scraper.onlySystem == rows.getOrNull(at)?.id
    Foot(u, "A  Games     " + when { mine -> "X  Stop     "; st.running -> ""; else -> "X  Get what is missing     " } + "B  Back" +
        if (st.running) "          ${st.line.ifEmpty { "${st.done} / ${st.total}" }}" else "")
}

// ---------------------------------------------------------------- a list of games (without a cover, or one system's)

@Composable
internal fun GamesPage(u: Units) {
    FreshReport()
    val sys = Nav.listSystem
    val list = Nav.artList()
    val at = Nav.missing.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    Head(u, if (sys == null) "Fix missing art" else list.firstOrNull()?.def?.name ?: "")
    if (list.isEmpty()) BasicText("Nothing is missing.", Modifier.offset(x = u.dp(80f), y = u.dp(110f)), style = style(u, 22f))
    val first = (at - 2).coerceIn(0, (list.size - 6).coerceAtLeast(0))
    list.drop(first).take(6).forEachIndexed { k, m ->
        val i = first + k
        SettingRow(u, 86f + k * 94f, m.game.name, if (sys == null) "${m.def.name}  •  ${m.line}" else m.line, if (sys == null) "A  Fix" else "A  Edit", i == at, h = 86f) {
            if (Nav.missing == i) Edit.open(m, find = sys == null) else Nav.missing = i }
    }
    Foot(u, "B  Back" + if (list.isNotEmpty()) "          ${at + 1} / ${list.size}" else "")
}

// ---------------------------------------------------------------- system pictures

private const val SYS_COLS = 5
private const val SYS_W = 152f
private const val SYS_H = 114f
private const val SYS_PITCH = 158f

@Composable
internal fun SystemPicturesPage(u: Units) {
    val ctx = LocalContext.current
    val dir = remember { systemsDir(ctx) }
    val list = SystemPic.list()
    val at = Nav.sysPic.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    Head(u, "System pictures")
    BasicText("Choose from ScreenScraper, your own games' backgrounds, or use your own picture. " +
        "You see it in every theme while you move and zoom it. Best size for your own: 1920 x 1440 or bigger.",
        Modifier.offset(x = u.dp(80f), y = u.dp(76f)).width(u.dp(800f)), style = style(u, 19f, color = C.text2).copy(lineHeight = u.sp(25f)))
    val rows = (list.size + SYS_COLS - 1) / SYS_COLS
    val top = (at / SYS_COLS - 1).coerceIn(0, (rows - 3).coerceAtLeast(0))
    val shape = RoundedCornerShape(u.dp(8f))
    for (i in top * SYS_COLS until minOf(list.size, (top + 3) * SYS_COLS)) androidx.compose.runtime.key(list[i].def.id) {
        val d = list[i].def
        val f = remember(d.id, Pics.version) { SystemPic.file(ctx, d) }
        val own = remember(d.id, Pics.version) { Art.isOwn(dir, d.id) }
        val pic by rememberPic(f, u.px(SYS_W).roundToInt(), u.px(SYS_H).roundToInt())
        val x = 80f + (i % SYS_COLS) * 162f; val y = 146f + (i / SYS_COLS - top) * SYS_PITCH
        Box(Modifier.offset(x = u.dp(x), y = u.dp(y)).size(u.dp(SYS_W), u.dp(SYS_H)).clip(shape).background(C.panel)
            .clickable { if (Nav.sysPic == i) SystemPic.change(ctx as Activity, d) else Nav.sysPic = i }) {
            pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (own && d.app == null) BasicText("YOURS", Modifier.align(Alignment.TopEnd).offset(x = u.dp(-6f), y = u.dp(6f)).clip(RoundedCornerShape(u.dp(5f)))
                .background(C.blue).width(u.dp(58f)), style = style(u, 13f, FontWeight.Bold).copy(textAlign = TextAlign.Center))
            if (i == at) Box(Modifier.fillMaxSize().border(u.dp(4f), C.blue, shape))
        }
        BasicText(d.name, Modifier.offset(x = u.dp(x), y = u.dp(y + SYS_H + 6f)).width(u.dp(SYS_W)),
            style = style(u, 16f, if (i == at) FontWeight.Bold else FontWeight.Normal, if (i == at) C.text else C.text2).copy(textAlign = TextAlign.Center),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val mine = remember(Pics.version) { list.any { it.def.app == null && Art.isOwn(dir, it.def.id) } }
    Foot(u, "A  Change" + (if (mine) "     Y  frontBlue's pictures" else "") + "     B  Back")
}

object SystemPic {
    const val COLS = SYS_COLS
    /** The systems whose picture can be changed: Android Games first (also while no game is in it), right behind it the apps the user added
     * (with a tile of their own or in Android Games), then the consoles. */
    fun list(): List<SystemEntry> { val l = Library.systems
        val group = l.firstOrNull { it.def.id == OwnApp.GROUP } ?: SystemEntry(OwnApp.groupDef, File(OwnApp.PRE), emptyList())
        return listOf(group) + Own.all() + l.filter { it.def.id != OwnApp.GROUP && it.def.app == null } }
    /** A game inside Android Games has a background, cover and video of its own, like every other game. */
    fun change(act: Activity, d: SystemDef) { val g = Own.inGroup(d.app); if (g != null) Edit.open(SystemEntry(OwnApp.groupDef, File(OwnApp.PRE), listOf(g)), g) else SysGallery.open(act, d) }
    fun file(ctx: Context, d: SystemDef): File? = (if (Own.inGroup(d.app) != null) Pics.find(File(File(ctx.getExternalFilesDir("media"), OwnApp.GROUP), Art.BACK), d.app!!) else null) ?: Art.system(systemsDir(ctx), d.id)
    fun dir(ctx: Context) = systemsDir(ctx)
    /** A picture from the SD card or the internal storage. */
    fun ownFile(act: Activity, d: SystemDef) = Picker.open("Picture for ${d.name}", video = false) { f -> place(act, d, f) }
    /** Move and zoom, seen in every theme, then save. */
    fun place(act: Activity, d: SystemDef, f: File) = Placer.open(d, f, null)
    /** The picture it has now, from where it was put. Ours starts where our own themes look. */
    fun adjust(act: Activity, d: SystemDef) {
        val dir = systemsDir(act)
        if (!Art.isOwn(dir, d.id)) Art.system(dir, d.id)?.let { Placer.open(d, it, listOf(ourSpot(d.id), 0.5f, if (d.id == "n64") 1.48f else 1f)) }
        else {
            val whole = Art.whole(dir, d.id)
            (whole ?: Art.system(dir, d.id))?.let { Placer.open(d, it, if (whole != null) Art.spotFile(dir, d.id)?.let(PicSpot::read) else null) }
        }
    }
    /** frontBlue's own picture back, for this system or (from the overview) for all of them. */
    fun askOurs(act: Activity, d: SystemDef, all: Boolean) {
        val dir = systemsDir(act)
        val mine = (list().map { it.def }.filter { it.id != d.id && it.app == null } + d).filter { Art.isOwn(dir, it.id) }      // the pictures of the user's apps only one by one
        fun back(l: List<SystemDef>, say: String) { l.forEach { Art.resetSystem(dir, it.id) }; Placer.close(); SysGallery.close(); Picker.close(); Nav.message = say }
        val items = buildList<Pair<String, () -> Unit>> {
            if (mine.any { it.id == d.id }) add("Yes, for ${d.name}" to { back(listOf(d), if (d.app != null) "${d.name}: the app's icon is back" else "${d.name}: frontBlue's picture is back") })
            if (all && mine.any { it.id != d.id }) add((if (mine.size == 1) "Yes, for ${mine[0].name}" else "Yes, for all ${mine.size} systems you changed") to { back(mine, "frontBlue's pictures are back") })
        }
        if (items.isEmpty()) Nav.message = if (Own.inGroup(d.app) != null) "Press A to change its pictures" else if (d.app != null) "This is the app's icon already" else "This is frontBlue's picture already" else ask(act, if (d.app != null) "Use the app's icon instead?" else "Put frontBlue's picture back?", items)
    }
}

// ---------------------------------------------------------------- one game

/** The edit page of one game: its three pictures to change one by one, and one button that finds them all by another name. */
object Edit {
    var item by mutableStateOf<Scraper.Item?>(null)
        private set
    var row by mutableIntStateOf(0)
    private var above = 0            // the picture to go back to from the button
    fun open(m: Scraper.Item, find: Boolean = false) { row = if (find) 3 else 0; item = m; Nav.page = 0; Nav.details = false }      // page 0: no clip playing underneath
    /** From a game list (Start). */
    fun open(e: SystemEntry, g: Game) = open(Scraper.Item(e.def, g, artBase(g.path), true, true, true, 1))
    fun close() { item = null; Scraper.forgetOffers() }

    fun dir(ctx: Context, m: Scraper.Item) = File(ctx.getExternalFilesDir("media"), m.def.media)

    fun onKey(act: Activity, code: Int, repeat: Int) {
        when {
            // Three pictures next to each other, one button under them.
            code == KeyEvent.KEYCODE_DPAD_LEFT -> if (row in 1..2) row--
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (row in 0..1) row++
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN -> if (repeat == 0) { if (row < 3) { above = row; row = 3 } else row = above }
            repeat != 0 -> {}
            isA(code) -> action(act, row)
            code == KeyEvent.KEYCODE_BUTTON_X -> if (row < 3) remove(act, EDIT_KINDS[row])
            isB(code) || code == KeyEvent.KEYCODE_BUTTON_START -> if (Scraper.looking == null) close()
        }
    }

    fun action(act: Activity, i: Int) {
        val m = item ?: return
        if (Scraper.looking != null) return
        when (i) {
            3 -> if (Scraper.user == null) Nav.message = "Sign in first: Settings > Artwork" else Scraper.searchDialog(act, m)
            else -> Gallery.open(act, m, EDIT_KINDS[i])
        }
    }

    private fun remove(act: Activity, kind: String) {
        val m = item ?: return
        val dir = dir(act, m); val what = kindName(kind)
        if (!has(dir, kind, m.base)) return
        ask(act, "Remove the ${what.lowercase()}?", listOf("Keep it" to {}, "Remove it" to { Art.removeFile(dir, kind, m.base); Nav.message = "$what removed" }))
    }

    /** A picture or video from the SD card or the internal storage. Saving it closes the gallery too. */
    fun ownFile(act: Activity, m: Scraper.Item, kind: String) {
        val dir = dir(act, m)
        when (kind) {
            Art.COVER -> Picker.open("Cover for ${m.game.name}", video = false) { f ->
                Thread {
                    val b = Art.decode(f, 1080)
                    val ok = b != null && Art.savePicture(dir, Art.COVER, m.base, b)
                    Art.onMain { if (ok) { Picker.close(); Gallery.close() }; Nav.message = if (ok) "Cover saved" else "frontBlue can't read that picture" }
                }.start()
            }
            Art.BACK -> Picker.open("Background for ${m.game.name}", video = false) { f ->
                Crop.open(f, m.def, shade = 0.5f) { b -> if (Art.savePicture(dir, Art.BACK, m.base, b)) "Background saved" else "Could not save the picture" }
            }
            else -> Picker.open("Video for ${m.game.name}", video = true) { f ->
                Nav.message = "Saving the video…"
                Thread {
                    val why = Art.saveVideo(dir, m.base, f)
                    Art.onMain { if (why == null) { Picker.close(); Gallery.close() }; Nav.message = why ?: "Video saved" }
                }.start()
            }
        }
    }

    private fun has(dir: File, kind: String, base: String) =
        if (kind == Art.VIDEO) File(File(dir, kind), "$base.mp4").isFile else Pics.find(File(dir, kind), base) != null

    fun state(ctx: Context, m: Scraper.Item, kind: String): String {
        val dir = dir(ctx, m)
        return when { !has(dir, kind, m.base) -> "Missing"; Art.own(dir, kind, m.base) -> "Your own"; else -> "From ScreenScraper" }
    }
}

// ---------------------------------------------------------------- file picker

/** Walks through the SD card and the internal storage with the D-pad; shows only folders and pictures (or videos). */
object Picker {
    class Entry(val file: File, val name: String, val isDir: Boolean)
    var open by mutableStateOf(false)
        private set
    var title by mutableStateOf(""); private set
    var dir by mutableStateOf<File?>(null); private set          // null = the list of places
    var entries by mutableStateOf<List<Entry>>(emptyList()); private set
    var at by mutableIntStateOf(0)
    var video = false; private set
    var folders = false; private set                             // a folder is wanted, not a file
    private var onPick: (File) -> Unit = {}
    private var last: File? = null                               // start where the last file was picked
    private var loads = 0

    fun open(title: String, video: Boolean, onPick: (File) -> Unit) {
        this.title = title; this.video = video; this.onPick = onPick; folders = false
        open = true
        go(last?.takeIf { it.isDirectory }, null)
    }
    fun openFolders(title: String, onPick: (File) -> Unit) {
        this.title = title; this.onPick = onPick; video = false; folders = true
        open = true
        go(null, null)
    }
    fun close() { open = false; entries = emptyList() }

    private fun places(): List<Entry> {
        val inner = Environment.getExternalStorageDirectory()
        val cards = File("/storage").listFiles().orEmpty().filter { it.isDirectory && it.canRead() && it.name != "emulated" && it.name != "self" && it.name != "sdcard0" }.sortedBy { it.name }
        return cards.mapIndexed { i, f -> Entry(f, if (cards.size == 1) "SD card" else "SD card ${i + 1}", true) } +
            (if (folders) emptyList() else listOf("Download" to "Downloads", "Pictures" to "Pictures", "DCIM" to "Camera and screenshots")).mapNotNull { (d, n) -> File(inner, d).takeIf { it.isDirectory }?.let { Entry(it, n, true) } } +
            Entry(inner, "Internal storage", true)
    }

    private fun go(to: File?, focus: String?) {
        val mine = ++loads
        Thread {
            val exts = if (video) Art.VIDEOS else Art.IMAGES
            val list = (if (to != null && folders) listOf(Entry(to, "Use this folder", false)) else emptyList()) + if (to == null) places() else to.listFiles().orEmpty().filter { !it.name.startsWith(".") }
                .map { Entry(it, it.name, it.isDirectory) }.filter { it.isDir || !folders && it.file.extension.lowercase() in exts }
                .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
            Art.onMain { if (mine == loads && open) { dir = to; entries = list; at = list.indexOfFirst { it.isDir && it.file.path == focus || !it.isDir && !folders && it.file.path == focus }.coerceAtLeast(0) } }
        }.start()
    }

    fun enter(i: Int) {
        val e = entries.getOrNull(i) ?: return
        if (e.isDir) go(e.file, null) else { if (!folders) last = e.file.parentFile; onPick(e.file) }
    }

    private fun up() {
        val d = dir
        if (d == null) { close(); return }
        go(if (places().any { it.file == d }) null else d.parentFile, d.path)
    }

    fun onKey(code: Int, repeat: Int) {
        val n = entries.size
        when {
            code == KeyEvent.KEYCODE_DPAD_UP -> if (at > 0) at-- else if (repeat == 0 && n > 0) at = n - 1
            code == KeyEvent.KEYCODE_DPAD_DOWN -> if (at < n - 1) at++ else if (repeat == 0) at = 0
            code == KeyEvent.KEYCODE_BUTTON_L1 -> at = (at - 9).coerceAtLeast(0)
            code == KeyEvent.KEYCODE_BUTTON_R1 -> at = (at + 9).coerceIn(0, (n - 1).coerceAtLeast(0))
            isA(code) && repeat == 0 -> enter(at)
            isB(code) && repeat == 0 -> up()
        }
    }
}

@Composable
private fun PickerPage(u: Units) {
    val list = Picker.entries
    val at = Picker.at.coerceIn(0, (list.size - 1).coerceAtLeast(0))
    Head(u, Picker.title)
    val dir = Picker.dir
    BasicText(dir?.path?.replaceFirst(Regex("^/storage/(emulated/0|[^/]+)"), "")?.trimStart('/')?.ifEmpty { "Top folder" } ?: "Where is it?",
        Modifier.offset(x = u.dp(80f), y = u.dp(76f)).width(u.dp(800f)), style = style(u, 22f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (list.isEmpty() && dir != null) BasicText(if (Picker.video) "No videos here" else "No pictures here",
        Modifier.offset(x = u.dp(80f), y = u.dp(130f)), style = style(u, 20f, color = C.text2))
    val shown = 9; val h = 56f
    val first = (at - shown / 2).coerceIn(0, (list.size - shown).coerceAtLeast(0))
    val shape = RoundedCornerShape(u.dp(10f))
    list.drop(first).take(shown).forEachIndexed { k, e ->
        val i = first + k
        Box(Modifier.offset(x = u.dp(80f), y = u.dp(124f + k * (h + 2f))).size(u.dp(440f), u.dp(h)).clip(shape)
            .background(if (i == at) C.focus else Color.Transparent).then(if (i == at) Modifier.border(u.dp(2f), C.blue, shape) else Modifier)
            .clickable { if (Picker.at == i) Picker.enter(i) else Picker.at = i }) {
            BasicText(if (e.isDir) e.name + "  ›" else e.name, Modifier.offset(x = u.dp(18f), y = u.dp(14f)).width(u.dp(404f)),
                style = style(u, 20f, if (e.isDir) FontWeight.Bold else FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    // Right: the focused file.
    val e = list.getOrNull(at)
    val seen by produceState<Pair<String, ImageBitmap?>?>(null, e?.file?.path) {
        value = null
        val f = e?.takeIf { !it.isDir && !Picker.folders }?.file ?: return@produceState
        delay(120)                  // not while running through the list
        val b: Bitmap? = withContext(Dispatchers.IO) {
            if (Picker.video) runCatching { android.media.ThumbnailUtils.createVideoThumbnail(f, Size(640, 640), null) }.getOrNull() else Art.decode(f, 640)
        }
        value = f.path to b?.asImageBitmap()
    }
    Box(Modifier.offset(x = u.dp(545f), y = u.dp(124f)).size(u.dp(335f), u.dp(400f)), contentAlignment = Alignment.Center) {
        val s = seen
        if (s != null && s.first == e?.file?.path) {
            val pic = s.second
            if (pic != null) Image(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else BasicText("Can't show this file", style = style(u, 18f, color = C.text2))
        }
    }
    if (e != null && !e.isDir && !Picker.folders) {
        val mb = remember(e.file.path) { e.file.length() / 1048576f }
        BasicText("%.1f MB".format(mb), Modifier.offset(x = u.dp(545f), y = u.dp(534f)).width(u.dp(335f)), style = style(u, 18f, color = C.text2).copy(textAlign = TextAlign.Center))
    }
    Foot(u, "A  ${if (e?.isDir != false) "Open" else if (Picker.folders) "Use it" else "Choose"}     B  Back     L1 R1  Page" + if (list.isNotEmpty()) "          ${at + 1} / ${list.size}" else "", 800f)
}

// ---------------------------------------------------------------- positioning preview

/**
 * The picture exactly as it will look: full screen, zoomed in by half (the part outside is only there for the 3D
 * turn), with the shade and the logo. D-pad moves, L1/R1 zooms. The saved picture is the 4:3 cut-out.
 */
object Crop {
    var src by mutableStateOf<ImageBitmap?>(null); private set
    var def: SystemDef? = null; private set
    var shade = 1f; private set
    var ox by mutableFloatStateOf(0.5f); private set
    var oy by mutableFloatStateOf(0.5f); private set
    var zoom by mutableFloatStateOf(1f); private set
    private var bitmap: Bitmap? = null
    private var done: (Bitmap) -> String = { "" }
    private var busy = false

    /** [done] saves the cut-out (worker thread) and returns the message to show. */
    fun open(f: File, def: SystemDef, shade: Float, done: (Bitmap) -> String) {
        if (busy) return
        busy = true
        Thread {
            val b = Art.decode(f, 2880)
            Art.onMain {
                busy = false
                if (b == null) Nav.message = "frontBlue can't read that picture"
                else if (Picker.open || Gallery.item != null || SysGallery.def != null) {
                    this.def = def; this.shade = shade; this.done = done
                    ox = 0.5f; oy = 0.5f; zoom = 1f; bitmap = b; src = b.asImageBitmap()
                    if (minOf(b.width * 3 / 4, b.height) < 720) Nav.message = "Small picture: it may look soft"
                }
            }
        }.start()
    }
    fun close() { src = null; bitmap = null }

    /** The 4:3 cut-out in picture pixels: x, y, width, height. */
    fun window(): IntArray {
        val b = src ?: return intArrayOf(0, 0, 1, 1)
        val wide = b.width * 3 > b.height * 4
        val w = (if (wide) b.height * 4 / 3f else b.width.toFloat()) / zoom
        val h = w * 3 / 4
        return intArrayOf(((b.width - w) * ox).toInt().coerceAtLeast(0), ((b.height - h) * oy).toInt().coerceAtLeast(0),
            w.toInt().coerceIn(1, b.width), h.toInt().coerceIn(1, b.height))
    }

    fun onKey(code: Int, repeat: Int) {
        val s = 0.03f
        when {
            code == KeyEvent.KEYCODE_DPAD_LEFT -> ox = (ox - s).coerceAtLeast(0f)
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> ox = (ox + s).coerceAtMost(1f)
            code == KeyEvent.KEYCODE_DPAD_UP -> oy = (oy - s).coerceAtLeast(0f)
            code == KeyEvent.KEYCODE_DPAD_DOWN -> oy = (oy + s).coerceAtMost(1f)
            code == KeyEvent.KEYCODE_BUTTON_R1 -> zoom = (zoom * 1.05f).coerceAtMost(3f)
            code == KeyEvent.KEYCODE_BUTTON_L1 -> zoom = (zoom / 1.05f).coerceAtLeast(1f)
            isA(code) && repeat == 0 -> use()
            isB(code) && repeat == 0 -> if (!busy) close()        // back to the files
        }
    }

    private fun use() {
        val b = bitmap ?: return
        if (busy) return
        busy = true
        val (x, y, w, h) = window()
        val save = done
        Thread {
            val msg = runCatching {
                val cut = Bitmap.createBitmap(b, x, y, minOf(w, b.width - x), minOf(h, b.height - y))
                save(if (cut.width > 2160) Bitmap.createScaledBitmap(cut, 2160, 2160 * cut.height / cut.width, true) else cut)
            }.getOrDefault("Could not save the picture")
            Art.onMain { busy = false; close(); Picker.close(); Gallery.close(); SysGallery.close(); Nav.message = msg }
        }.start()
    }
}

@Composable
private fun CropPage(u: Units) {
    val ctx = LocalContext.current
    val b = Crop.src ?: return
    val def = Crop.def ?: return
    val logoDir = remember { ctx.getExternalFilesDir("art")?.let { File(it, "logos") } }
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val (x, y, w, h) = Crop.window()
        // Seen at rest: the middle of the cut-out (1 / ART_OVERSCAN of it).
        val sw = w / ART_OVERSCAN; val sh = h / ART_OVERSCAN
        drawImage(b, IntOffset((x + (w - sw) / 2).toInt(), (y + (h - sh) / 2).toInt()), IntSize(sw.toInt().coerceAtLeast(1), sh.toInt().coerceAtLeast(1)),
            IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
        if (Crop.shade < 1f) drawRect(Color.Black.copy(alpha = BACK_DIM))        // game background: dimmed as in the list
    }
    Box(Modifier.fillMaxSize().shadeAt(Crop.shade))
    StillLogo(u, def, logoDir)
    Box(Modifier.offset(y = u.dp(640f)).size(u.dp(SCREEN_W), u.dp(80f)).background(C.canvas.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
        BasicText("D-pad  Move      L1 R1  Zoom      A  Use this picture      B  Back", style = style(u, 21f))
    }
}

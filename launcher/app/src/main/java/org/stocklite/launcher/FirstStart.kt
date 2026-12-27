package org.stocklite.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import java.io.File

/**
 * The first start without the liteBlue patch: frontBlue finds the games, the emulators, the cores and the BIOS files by itself, asks before it copies
 * anything, and says in plain words what is still missing. Settings > Games and emulators > "Check everything again" opens it later.
 */
object First {
    enum class Page { Welcome, Looking, Bios, Ready, Help, Art }
    enum class State { Wait, Busy, Ok, Bad }
    class Step(val name: String, val text: String, val state: State)
    enum class Need { None, RetroArch, Core, Bios, App, AppFolder }
    class Row(val def: SystemDef, val ok: Boolean, val text: String, val need: Need, val detail: String = "", val app: String = "")

    var page by mutableStateOf<Page?>(null); private set
    var steps by mutableStateOf<List<Step>>(emptyList()); private set
    var askCores by mutableStateOf(false); private set          // waiting for the user: Android's folder question
    var bios by mutableStateOf<List<Bios.Found>>(emptyList()); private set
    var copying by mutableStateOf(false); private set
    var rows by mutableStateOf<List<Row>>(emptyList()); private set
    var games by mutableIntStateOf(0); private set             // games that can be played right now
    var at by mutableIntStateOf(0); private set
    var help by mutableStateOf<Row?>(null); private set
    /** A full page, in front of everything (the art question is only a bar over the systems). */
    val full get() = page != null && page != Page.Art
    private var run = 0
    private var since = 0L                                      // a quick second press must not answer the next page unread

    private fun show(p: Page?) { page = p; since = SystemClock.uptimeMillis() }
    fun begin() { rows = emptyList(); bios = emptyList(); help = null; at = 0; show(Page.Welcome) }

    // ---- looking around

    private fun set(i: Int, text: String, s: State) { steps = steps.mapIndexed { k, x -> if (k == i) Step(x.name, text, s) else x } }

    fun look() {
        Setup.pictures()
        val mine = ++run
        askCores = false
        steps = listOf("Games", "Emulators", "Cores", "BIOS").map { Step(it, "", State.Wait) }
        set(0, "", State.Busy); show(Page.Looking)
        Thread {
            Thread.sleep(300)
            val found = Scan.quiet()
            Art.onMain { if (mine == run) {
                if (found.isNotEmpty()) Setup.addAll(found)
                // The list is read on the library's own thread; this comes back when it is done.
                Library.afterwards { if (mine == run) { games(); emulators(mine) } }
            } }
        }.start()
    }
    fun gamesText(n: Int) = count(n, "game")
    private fun games() {
        val list = Library.systems.filter { it.games.isNotEmpty() }; val n = list.sumOf { it.games.size }
        set(0, if (n == 0) "none found" else count(n, "game"), if (n == 0) State.Bad else State.Ok)
    }
    private fun emulators(mine: Int) {
        set(1, "", State.Busy)
        later(mine, 350) {
            val l = (if (Cores.retroArch) listOf("RetroArch") else emptyList()) + Cores.appNames()
            set(1, if (l.isEmpty()) "none found" else count(l.size, "app"), if (l.isEmpty()) State.Bad else State.Ok)
            cores(mine)
        }
    }
    private fun cores(mine: Int) {
        if (!Cores.retroArch) { set(2, "no RetroArch", State.Bad); biosFiles(mine); return }
        if (!Cores.allowed()) { set(2, "needs your OK", State.Busy); since = SystemClock.uptimeMillis(); askCores = true; return }
        set(2, "", State.Busy)
        Thread { val n = Cores.installed()?.size
            later(mine, 350) { set(2, if (n == null) "could not be read" else if (n == 0) "none yet" else count(n, "core"), if (n == null || n == 0) State.Bad else State.Ok); biosFiles(mine) } }.start()
    }
    private fun biosFiles(mine: Int) {
        set(3, "", State.Busy)
        Thread {
            val l = runCatching { Bios.find(null) { mine != run } }.onFailure { Log.w("LiteBlue", "BIOS scan", it) }.getOrDefault(emptyList())
            Log.i("LiteBlue", "BIOS scan: ${l.size} new"); Scan.quietNow()
            later(mine, 350) {
                bios = l; at = 0
                set(3, if (l.isEmpty()) "" else count(l.size, "new file"), State.Ok)
                later(mine, 700) { if (l.isEmpty()) ready() else show(Page.Bios) }
            }
        }.start()
    }
    private fun later(mine: Int, ms: Long, f: () -> Unit) { main.postDelayed({ if (mine == run && page != null) f() }, ms) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun allowCores(act: Activity) { Setup.askedCores = true; (act as? MainActivity)?.askForCores() }
    private fun skipCores() { askCores = false; set(2, "skipped", State.Bad); biosFiles(run) }
    /** Back from Android's folder question. */
    fun answered() { if (page == Page.Looking && askCores && Cores.allowed()) { askCores = false; cores(run) } }

    // ---- BIOS

    private fun copy() {
        if (copying) return
        copying = true
        val list = bios
        Thread {
            val n = list.count { Bios.put(it) }
            Art.onMain { copying = false; bios = emptyList()
                Nav.message = if (n == list.size) "${count(n, "BIOS file")} copied" else "$n of ${list.size} BIOS files copied"
                ready() }
        }.start()
    }
    /** The user points at a folder: everything in it is looked at. */
    private fun chooseBios() = Picker.openFolders("Where are your BIOS files?") { dir ->
        Picker.close()
        Thread {
            val l = runCatching { Bios.find(dir) { false } }.getOrDefault(emptyList())
            Art.onMain { if (l.isEmpty()) Nav.message = "No new BIOS files in that folder" else { bios = (bios + l).distinctBy { it.name }; at = 0; show(Page.Bios) } }
        }.start()
    }
    private fun chooseGames(act: Activity) = Setup.add(act) { Library.afterwards { look() } }

    // ---- what is ready

    private fun ready(solved: SystemDef? = null) {
        val mine = ++run
        Thread {
            val have = if (Cores.allowed()) Cores.installed() else null
            val l = Library.systems.filter { it.games.isNotEmpty() }.map { check(it, have) }
            Art.onMain { if (mine == run && page != null) {
                rows = l.filter { !it.ok }
                games = l.filter { it.ok }.sumOf { r -> Library.systems.firstOrNull { it.def.id == r.def.id }?.games?.size ?: 0 }
                val now = solved?.let { s -> l.firstOrNull { it.def.id == s.id } }
                if (now != null && !now.ok && help?.need == now.need) return@onMain          // still the same thing missing: the help stays
                if (now?.ok == true) Nav.message = "${now.def.name} is ready"
                at = rows.indexOfFirst { it.def.id == solved?.id }.coerceAtLeast(0); help = null
                show(Page.Ready)
            } }
        }.start()
    }
    private fun check(e: SystemEntry, have: Set<String>?): Row {
        val d = e.def; val id = Cores.current(d); val n = count(e.games.size, "game")
        if (id.startsWith("app:")) {
            val name = Cores.name(id)
            if (!Cores.isThere(id)) return Row(d, false, "app missing", Need.App, name, id)
            val dir = Cores.folderFor(d, id, e.games[0])
            return if (dir != null) Row(d, false, "games folder", Need.AppFolder, dir, id) else Row(d, true, "$n, plays in $name", Need.None)
        }
        if (id.isEmpty()) return Row(d, false, "no emulator yet", Need.App, "an emulator for ${d.name}")
        if (!Cores.retroArch) return Row(d, false, "RetroArch missing", Need.RetroArch)
        if (have != null && id !in have) return Row(d, false, "core missing", Need.Core, id)
        Bios.wants(d, e.games)?.let { return Row(d, false, "BIOS missing", Need.Bios, it.file) }
        return Row(d, true, "$n, plays in RetroArch", Need.None)
    }
    /** Back in front (from RetroArch, a website, an app): did it help? */
    fun back() { if (page == Page.Help) help?.let { ready(it.def) } else if (page == Page.Ready) ready() }

    private fun open(act: Activity, i: Intent?) { try { act.startActivity(i!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Nav.message = "Android could not open that" } }
    private fun web(act: Activity, url: String) = open(act, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    private fun app(act: Activity, pkg: String) = open(act, act.packageManager.getLaunchIntentForPackage(pkg))

    /** Three short steps, one button. */
    class Guide(val title: String, val steps: List<String>, val action: String, val run: (Activity) -> Unit, val x: String? = null)
    fun guide(r: Row): Guide {
        val name = r.def.name; val app = if (r.app.isEmpty()) r.detail else Cores.name(r.app)
        return when (r.need) {
            Need.RetroArch -> Guide("$name needs RetroArch", listOf("Open its website", "Download the AArch64 version", "Install it, open it once"), "Website", { web(it, "https://www.retroarch.com/?page=platforms") })
            Need.Core -> Guide("$name needs a core", listOf("Open RetroArch", "Load Core  >  Download a Core", Cores.downloadName(r.detail)), "Open RetroArch", { app(it, Cores.RA) })
            Need.Bios -> Guide("$name needs a BIOS file", listOf("Get ${r.detail}", "Put it in a folder called BIOS", "Press A"), "Look again", { look() }, "Choose folder")
            Need.AppFolder -> Guide("$app needs your games folder", listOf("Open $app", "Add  ${r.detail}", "Come back, press X"), "Open $app", { app(it, Cores.packageOf(r.app)) }, "Done")
            else -> Guide("$name needs $app", listOf("Install $app", "Open it once"), if (r.app == Cores.ARMSX2) "Website" else "Back", { if (r.app == Cores.ARMSX2) web(it, "https://armsx2.net") else show(Page.Ready) })
        }
    }

    // ---- the end

    fun finish() {
        run++; Setup.seen()
        Nav.goHome(); Nav.sys = 0
        show(if (Library.systems.any { it.games.isNotEmpty() } && !Scraper.signedIn) Page.Art else null)
    }
    private fun art(act: Activity) { show(null); Nav.openArtwork(); Scraper.signInDialog(act) }

    // ---- buttons

    class Key(val key: String, val text: String, val run: (Activity) -> Unit)
    /** What A, X and B do right now. The first one is the blue button. */
    fun keys(): List<Key> = when (page) {
        Page.Welcome -> listOf(Key("A", "Start") { if (Environment.isExternalStorageManager()) look() else (it as? MainActivity)?.askForFiles() }, // Without access to the files there is nothing to show yet: frontBlue closes, and asks again next time.
            Key("B", "Not now") { if (Environment.isExternalStorageManager()) finish() else it.moveTaskToBack(true) })
        Page.Looking -> if (askCores) listOf(Key("A", "OK") { allowCores(it) }, Key("B", "Skip") { skipCores() }) else emptyList()
        Page.Bios -> if (copying) emptyList() else listOf(Key("A", "Copy") { copy() }, Key("X", "Choose folder") { chooseBios() }, Key("B", "Skip") { bios = emptyList(); ready() })
        Page.Ready -> if (rows.isEmpty() && games == 0) listOf(Key("A", "Look again") { look() }, Key("X", "Choose folder") { chooseGames(it) }, Key("B", "Later") { finish() })
            else listOf(Key("A", "Play") { finish() }) + if (rows.isNotEmpty()) listOf(Key("X", "Fix") { openHelp(at) }) else emptyList()
        Page.Help -> help?.let { h -> val g = guide(h); listOfNotNull(Key("A", g.action, g.run),
            g.x?.let { x -> Key("X", x) { if (h.need == Need.Bios) chooseBios() else { Setup.tell(Cores.packageOf(h.app)); ready(h.def) } } }, Key("B", "Later") { help = null; show(Page.Ready) }) } ?: emptyList()
        Page.Art -> listOf(Key("A", "Yes") { art(it) }, Key("B", "Later") { show(null) })
        null -> emptyList()
    }
    private fun openHelp(i: Int) { rows.getOrNull(i)?.takeIf { it.need != Need.None }?.let { at = i; help = it; show(Page.Help) } }
    fun tapRow(i: Int) { if (page == Page.Ready) { if (at == i) openHelp(i) else at = i } }

    fun onKey(act: Activity, code: Int, repeat: Int) {
        val n = if (page == Page.Ready) rows.size else if (page == Page.Bios) biosRows().size - SHOWN + 1 else 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (at > 0) at--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (at < n - 1) at++
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> press(act, "A", repeat)
            KeyEvent.KEYCODE_BUTTON_X -> press(act, "X", repeat)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> press(act, "B", repeat)
        }
    }
    private fun press(act: Activity, k: String, repeat: Int) { if (repeat == 0 && SystemClock.uptimeMillis() - since > 350) keys().firstOrNull { it.key == k }?.run?.invoke(act) }

    /** One line per system: "Sega Saturn - mpr-17933.bin, sega_101.bin". */
    fun biosRows(): List<Pair<String, String>> = bios.groupBy { it.system }.map { (id, l) ->
        (Library.allSystems().firstOrNull { it.id == id }?.name ?: id) to l.joinToString(", ") { it.name.substringAfterLast('/') } }

    private fun count(n: Int, what: String) = if (n == 1) "1 $what" else "$n ${what}s"
    const val SHOWN = 5
}

@Composable
internal fun FirstPage(u: Units) {
    val act = LocalContext.current as? Activity
    val page = First.page ?: return
    if (page == First.Page.Art) { ArtBar(u, act); return }
    Box(Modifier.fillMaxSize().background(Color(0xFF050812)).pointerInput(Unit) { detectTapGestures { } }) {
        Aurora(u)
        when (page) {
            First.Page.Welcome -> {
                Middle(u, 262f) { Logo(u, 560f) }
                if (!Environment.isExternalStorageManager()) Middle(u, 440f) { BasicText("First, allow file access. Then go back.", style = style(u, 26f, color = C.text2)) }
            }
            First.Page.Looking -> {
                Head(u, if (First.askCores) "One OK from you" else "Finding your games", if (First.askCores) "Tap \"Use this folder\", then \"Allow\"." else Scan.where)
                First.steps.forEachIndexed { i, s -> Line(u, 178f + i * 88f, s.name, if (i == 0 && s.state == First.State.Busy && Scan.games > 0) First.gamesText(Scan.games) else s.text, when (s.state) { First.State.Ok -> "✓"; First.State.Bad -> "!"; First.State.Busy -> "●"; else -> "" }, s.state == First.State.Bad, s.state == First.State.Busy && First.askCores) }
            }
            First.Page.Bios -> {
                val n = First.bios.size
                Head(u, if (First.copying) "Copying" else if (n == 1) "Copy 1 BIOS file?" else "Copy $n BIOS files?", "Some games need them to start.")
                val l = First.biosRows(); val from = First.at.coerceIn(0, (l.size - First.SHOWN).coerceAtLeast(0))
                l.drop(from).take(First.SHOWN).forEachIndexed { k, r -> Line(u, 178f + k * 84f, r.first, r.second, "✓", false, false) }
            }
            First.Page.Ready -> {
                val r = First.rows; val n = First.games
                val ready = if (n == 1) "1 game ready" else "$n games ready"
                if (r.isEmpty()) {
                    Middle(u, 262f) { Logo(u, 420f) }
                    Middle(u, 420f) { BasicText(if (n == 0) "No games found" else ready, style = style(u, 40f, FontWeight.Bold)) }
                    if (n == 0) Middle(u, 482f) { BasicText("Put them in ROMs / SNES, ROMs / PS1 ...", style = style(u, 24f, color = C.text2)) }
                } else {
                    Head(u, ready, if (r.size == 1) "One system needs a fix. Now or later." else "${r.size} systems need a fix. Now or later.")
                    val from = (First.at - 2).coerceIn(0, (r.size - First.SHOWN).coerceAtLeast(0))
                    r.drop(from).take(First.SHOWN).forEachIndexed { k, x -> Line(u, 178f + k * 84f, x.def.name, x.text, "!", true, from + k == First.at) { First.tapRow(from + k) } }
                }
            }
            First.Page.Help -> First.help?.let { h ->
                val g = First.guide(h)
                Head(u, g.title, "")
                g.steps.forEachIndexed { i, s -> Line(u, 178f + i * 88f, s, "", "${i + 1}", false, false) }
            }
            First.Page.Art -> {}
        }
        Keys(u, act, page == First.Page.Welcome || page == First.Page.Ready && First.rows.isEmpty())
    }
}

/** DESIGN/frontblue-logo.svg */
@Composable
private fun Logo(u: Units, w: Float) = androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.frontblue_logo), "frontBlue", Modifier.width(u.dp(w)), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth)

@Composable
private fun Middle(u: Units, y: Float, what: @Composable () -> Unit) = Box(Modifier.offset(y = u.dp(y)).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { what() }

@Composable
private fun Head(u: Units, title: String, line: String) {
    BasicText(title, Modifier.offset(u.dp(72f), u.dp(50f)).width(u.dp(816f)), style = style(u, 44f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (line.isNotEmpty()) BasicText(line, Modifier.offset(u.dp(72f), u.dp(110f)).width(u.dp(816f)), style = style(u, 23f, color = C.text2).copy(lineHeight = u.sp(31f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Line(u: Units, y: Float, name: String, text: String, mark: String, bad: Boolean, on: Boolean, tap: () -> Unit = {}) {
    val shape = RoundedCornerShape(u.dp(14f))
    val click = remember { mutableStateOf(tap) }.also { it.value = tap }
    Row(Modifier.offset(u.dp(72f), u.dp(y)).size(u.dp(816f), u.dp(74f)).clip(shape).background(if (on) C.focus else Color(0xD1181E2A)).then(if (on) Modifier.border(u.dp(3f), C.blue, shape) else Modifier)
        .pointerInput(Unit) { detectTapGestures { click.value() } }.padding(horizontal = u.dp(24f)), verticalAlignment = Alignment.CenterVertically) {
        BasicText(mark, Modifier.width(u.dp(42f)), style = style(u, 26f, FontWeight.Bold, color = if (bad) C.warn else Color(0xFF4AA3FF)))
        BasicText(name, style = style(u, 26f, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (text.isNotEmpty()) BasicText(text, Modifier.weight(1f).padding(start = u.dp(20f)), style = style(u, 21f, color = C.text2).copy(textAlign = TextAlign.End), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The blue button and what the other buttons do; every one can be tapped as well. */
@Composable
private fun Keys(u: Units, act: Activity?, middle: Boolean) {
    val k = First.keys()
    if (k.isEmpty()) return
    fun tap(x: First.Key) = Modifier.pointerInput(x.text) { detectTapGestures { act?.let { a -> First.keys().firstOrNull { it.key == x.key }?.run?.invoke(a) } } }
    Row(Modifier.offset(u.dp(72f), u.dp(618f)).size(u.dp(816f), u.dp(64f)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (middle) Arrangement.Center else Arrangement.Start) {
        Box(tap(k[0]).fillMaxHeight().clip(RoundedCornerShape(u.dp(14f))).background(C.blue).padding(horizontal = u.dp(32f)), contentAlignment = Alignment.Center) { BasicText("${k[0].key}   ${k[0].text}", style = style(u, 26f, FontWeight.SemiBold), maxLines = 1) }
        if (!middle) Spacer(Modifier.weight(1f))
        for (x in k.drop(1)) BasicText("${x.key}   ${x.text}", tap(x).padding(start = u.dp(34f), top = u.dp(14f), bottom = u.dp(14f)), style = style(u, 23f, color = C.text2), maxLines = 1)
    }
}

@Composable
private fun ArtBar(u: Units, act: Activity?) {
    val shape = RoundedCornerShape(u.dp(16f))
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {
        Row(Modifier.offset(u.dp(72f), u.dp(556f)).size(u.dp(816f), u.dp(92f)).clip(shape).background(Color(0xF2181E2A)).border(u.dp(2f), C.divider, shape).padding(horizontal = u.dp(26f)), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText("Get covers and videos?", style = style(u, 25f, FontWeight.SemiBold), maxLines = 1)
                BasicText("Free ScreenScraper account and Wi-Fi", Modifier.padding(top = u.dp(2f)), style = style(u, 19f, color = C.text2), maxLines = 1)
            }
            for (x in First.keys()) BasicText("${x.key}   ${x.text}", Modifier.pointerInput(x.text) { detectTapGestures { act?.let { x.run(it) } } }.padding(start = u.dp(26f), top = u.dp(14f), bottom = u.dp(14f)), style = style(u, 22f, color = if (x.key == "A") C.text else C.text2), maxLines = 1)
        }
    }
}

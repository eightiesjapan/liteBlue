package org.stocklite.launcher

import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import java.io.File
import java.util.Locale

/**
 * BIOS files. RetroArch goes black and closes when a core's BIOS is not there, so liteBlue looks before it starts a
 * game. Only for RetroArch cores known to need one: emulator apps look after their own, and a core that isn't listed
 * here is simply started. A file waiting in ROMs/BIOS is copied to RetroArch by itself.
 */
object Bios {
    /** One BIOS that would do: any of [names] (in RetroArch's system folder), for the games [label] says. */
    class Need(val label: String, val names: List<String>) { val file get() = names[0].substringAfterLast('/') }
    /** A game that can't start: one of [needs] has to be there. [beside] = it belongs next to the game, not in ROMs/BIOS. */
    class Miss(val def: SystemDef, val game: Game, val needs: List<Need>, val beside: Boolean = false)

    private val SEGA = setOf("genesis_plus_gx", "genesis_plus_gx_wide", "picodrive")
    private val PCE = setOf("mednafen_pce_fast", "mednafen_pce", "mednafen_supergrafx", "geargrafx")
    private val NES = setOf("mesen", "nestopia", "fceumm")
    private val DISC = setOf("chd", "cue", "iso", "ccd", "toc", "m3u")
    private val PANA = listOf("panafz1.bin", "panafz10.bin", "panafz10-norsa.bin", "panafz10e-anvil.bin", "panafz10e-anvil-norsa.bin", "panafz1j.bin", "panafz1j-norsa.bin", "goldstar.bin", "sanyotry.bin")

    private val BRACKETS = Regex("[(\\[]([^)\\]]*)[)\\]]")
    private val JAPAN = setOf("japan", "jp", "jpn", "j")
    private val USA = setOf("usa", "us", "u")
    private val EUROPE = setOf("europe", "eu", "e", "uk", "germany", "france", "spain", "italy", "australia", "netherlands", "sweden")
    /** Regions in the file name, "Dune (USA, Europe)" = U and E. Empty = it doesn't say. */
    private fun regions(path: String): Set<Char> = buildSet {
        for (m in BRACKETS.findAll(File(path).nameWithoutExtension)) for (w in m.groupValues[1].lowercase(Locale.ROOT).split(',', '-', ' ').map { it.trim() }) when (w) {
            in JAPAN -> add('J'); in USA -> add('U'); in EUROPE -> add('E')
        }
    }

    /** The BIOS files that would do for this game: one of them is enough, empty = it needs none. */
    private fun needs(path: String, core: String): List<Need> {
        val ext = path.substringAfterLast('.').lowercase(Locale.ROOT)
        fun pick(all: Map<Char, Need>): List<Need> { val r = regions(path); return all.filterKeys { r.isEmpty() || it in r }.values.distinct() }
        return when {
            core == "mednafen_saturn" && ext != "zip" -> Need("US and European games", listOf("mpr-17933.bin")).let { w -> pick(linkedMapOf('J' to Need("Japanese games", listOf("sega_101.bin")), 'U' to w, 'E' to w)) }
            core in SEGA && ext in DISC -> {
                // PicoDrive also knows these files by their original names.
                fun n(label: String, name: String, vararg other: String) = Need(label, listOf("$name.bin") + if (core == "picodrive") other.map { "$it.bin" } else emptyList())
                pick(linkedMapOf('U' to n("US games", "bios_CD_U", "us_scd2_9306", "SegaCDBIOS9303", "us_scd1_9210"),
                    'E' to n("European games", "bios_CD_E", "eu_mcd2_9306", "eu_mcd2_9303", "eu_mcd1_9210"),
                    'J' to n("Japanese games", "bios_CD_J", "jp_mcd2_921222", "jp_mcd1_9112", "jp_mcd1_9111")))
            }
            core in PCE && ext in DISC -> listOf(Need("CD games", listOf("syscard3.pce")))
            core == "gearcoleco" && ext !in setOf("ddp", "dsk") -> listOf(Need("ColecoVision games", listOf("colecovision.rom")))
            core == "opera" -> listOf(Need("3DO games", PANA))
            core in NES && ext == "fds" -> listOf(Need("Disk System games", listOf("disksys.rom")))
            else -> emptyList()
        }
    }

    private val system get() = File(Environment.getExternalStorageDirectory(), "RetroArch/system")
    private fun there(name: String) = File(system, name).let { it.isFile && it.length() > 0 }
    /** Only the liteBlue patch copies BIOS files. Without it people have their own places for them. */
    private fun folders(): List<File> = if (!Setup.patched) emptyList() else Library.romRoots().mapNotNull { r -> r.listFiles()?.firstOrNull { it.isDirectory && it.name.equals("bios", true) } }
    /** In the user's BIOS folder: in the right subfolder, or just loose. */
    private fun waiting(name: String, dirs: List<File>): File? =
        dirs.firstNotNullOfOrNull { d -> listOf(File(d, name), File(d, name.substringAfterLast('/'))).firstOrNull { it.isFile && it.length() > 0 } }

    /** Into RetroArch's system folder; only ever called for a file that is not there. */
    private fun copy(from: File, name: String): Boolean = runCatching {
        val to = File(system, name); to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        from.copyTo(part, overwrite = true)
        (part.length() == from.length() && part.renameTo(to)).also { if (!it) part.delete(); Log.i("LiteBlue", "BIOS copied: $name $it") }
    }.onFailure { Log.w("LiteBlue", "BIOS copy", it) }.getOrDefault(false)

    /** Could this core need a BIOS at all? Cheap, for the main thread. */
    fun concerns(d: SystemDef, g: Game, core: String) = !core.startsWith("app:") && core.isNotEmpty() && known() && (Arcade.has(d) || needs(g.path, core).isNotEmpty())

    /** Without the patch RetroArch may keep its BIOS files somewhere else: then frontBlue can't say anything about them. */
    private fun known() = Setup.patched || system.isDirectory

    /** null = start the game. Copies what it can from ROMs/BIOS first. Not on the main thread. */
    fun missing(ctx: Context, d: SystemDef, g: Game, core: String): Miss? {
        if (Arcade.has(d)) {
            val zip = Arcade.missingBios(ctx, File(g.path), core) ?: return null
            val need = listOf(Need("", listOf(if (core == "fbneo") "fbneo/$zip" else zip)))
            if (core != "fbneo") return Miss(d, g, need, beside = true)          // the MAME cores only look next to the game
            return if (waiting("fbneo/$zip", folders())?.let { copy(it, "fbneo/$zip") } == true) null else Miss(d, g, need)
        }
        val list = needs(g.path, core)
        if (list.isEmpty() || list.any { n -> n.names.any { there(it) } }) return null
        val dirs = folders()
        for (n in list) for (name in n.names) if (waiting(name, dirs)?.let { copy(it, name) } == true) return null
        return Miss(d, g, list)
    }

    // ---- without the patch: frontBlue looks for BIOS files itself (First), and copies them when the user says so

    /** A BIOS file found somewhere; [name] = where it belongs in RetroArch/system. */
    class Found(val system: String, val name: String, val file: File)
    private class Known(val system: String, val name: String, val md5: String)
    private val all: List<Known> by lazy { Cores.context.assets.open("bios.txt").bufferedReader().readLines().filter { it.isNotEmpty() && it[0] != '#' }.map { l -> l.split('|').let { Known(it[0], it[1], it[2]) } } }

    /**
     * BIOS files RetroArch doesn't have yet: by their name anywhere on the card and the internal storage, and by their content (whatever they are called)
     * in folders that look like BIOS folders. [only] = just this folder, everything in it. Only reads.
     */
    fun find(only: File?, stop: () -> Boolean): List<Found> {
        val open = all.filter { !there(it.name) }
        if (open.isEmpty()) return emptyList()
        val byName = open.groupBy { it.name.substringAfterLast('/').lowercase(Locale.ROOT) }; val byMd5 = open.filter { it.md5.isNotEmpty() }.associateBy { it.md5 }
        val out = LinkedHashMap<String, Found>(); val sure = HashSet<String>(); var hashed = 0
        fun walk(dir: File, depth: Int, biosDir: Boolean) {
            val names = dir.list() ?: return
            for (n in names) {
                if (stop()) return
                if (n.startsWith(".")) continue
                val low = n.lowercase(Locale.ROOT); val f = File(dir, n)
                val hits = byName[low]
                if (hits != null || biosDir && hashed < 400 && !low.endsWith(".zip")) {
                    val size = f.length()
                    if (size in 1024..(4L shl 20) && f.isFile) {
                        val md5 = if (low.endsWith(".zip")) "" else { hashed++; md5(f) }
                        // By content it is certain; by name alone another version of the same file will do too.
                        byMd5[md5]?.let { k -> if (sure.add(k.name)) out[k.name] = Found(k.system, k.name, f) }
                            ?: hits?.forEach { k -> out.putIfAbsent(k.name, Found(k.system, k.name, f)) }
                        continue
                    }
                }
                // Folders only: a name with a normal file ending is not even looked at (cards with thousands of games).
                val end = low.substringAfterLast('.', "")
                if (depth >= 5 || end.length in 2..4 && end.all { it.isLetterOrDigit() } || low == "android" || low == "lost.dir" || !f.isDirectory || f == system) continue
                if (only == null) Scan.at(n)
                walk(f, depth + 1, only != null || "bios" in low || low == "system" || low == "firmware")
            }
        }
        if (only != null) walk(only, 1, true) else {
            for (v in File("/storage").listFiles().orEmpty().filter { it.isDirectory && it.canRead() && it.name != "emulated" && it.name != "self" && it.name != "sdcard0" } + Environment.getExternalStorageDirectory()) walk(v, 1, false)
        }
        return all.mapNotNull { out[it.name] }
    }
    private fun md5(f: File): String = runCatching { java.security.MessageDigest.getInstance("MD5").digest(f.readBytes()).joinToString("") { "%02x".format(it) } }.getOrDefault("")
    /** Never over a file that is there. */
    fun put(f: Found): Boolean = there(f.name) || copy(f.file, f.name)
    /** The first file missing when none of these games can start, null = fine (arcade: only said when a game is started). */
    fun wants(d: SystemDef, games: List<Game>): Need? {
        if (Arcade.has(d) || games.isEmpty()) return null
        val std = Cores.current(d); var first: Need? = null
        for (g in games) { val l = needs(g.path, Cores.own(d, g) ?: std); if (l.isEmpty() || l.any { n -> n.names.any { there(it) } }) return null; if (first == null) first = l[0] }
        return first
    }

    /** Systems none of whose games can start without a BIOS the user doesn't have (the note under the system's name). */
    var without by mutableStateOf<Set<String>>(emptySet()); private set
    /** Looked at again with every folder check (start, back from a game, card put in). Not on the main thread. */
    fun look(systems: List<SystemEntry>) {
        val dirs by lazy { folders() }
        val known = HashMap<String, Boolean>()
        fun ok(name: String) = known.getOrPut(name) { there(name) || waiting(name, dirs) != null }
        val out = HashSet<String>()
        if (known()) for (s in systems) {
            if (s.games.isEmpty() || Arcade.has(s.def)) continue                // arcade: every game has its own, so only when it is started
            val std = Cores.current(s.def)
            if (s.games.all { g ->
                val core = Cores.own(s.def, g) ?: std
                !core.startsWith("app:") && needs(g.path, core).let { l -> l.isNotEmpty() && l.none { n -> n.names.any { ok(it) } } }
            }) out += s.def.id
        }
        if (out != without) without = out
    }
}

/** The window that says which BIOS file a game needs, instead of a black screen. */
object BiosAsk {
    var miss by mutableStateOf<Bios.Miss?>(null); private set
    var shown: Bios.Miss? = null; private set           // stays while the window fades out
    private var since = 0L
    fun open(m: Bios.Miss) { shown = m; miss = m; since = SystemClock.uptimeMillis() }
    fun close() { miss = null }
    /** Only without the patch: the BIOS may be in a folder frontBlue doesn't know. */
    fun anyway() { val m = miss ?: return; close(); Launch.play(Cores.context, m.def, m.game)?.let { Nav.message = it } }
    fun onKey(code: Int, repeat: Int) {
        if (repeat != 0) return
        when (code) {
            // A started the game a moment ago: a quick second press must not close the window unread.
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (SystemClock.uptimeMillis() - since > 600) { if (Setup.patched) close() else anyway() }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> close()
        }
    }
}

@Composable
internal fun BiosPopup(u: Units) {
    val look = LocalLook.current
    val open = BiosAsk.miss != null
    val p by animateFloatAsState(if (open) 1f else 0f, if (look.motion == Motion.None) snap() else tween(if (open) 240 else 160, easing = FastOutSlowInEasing), label = "bios")
    if (!open && p == 0f) return
    val m = BiosAsk.shown ?: return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = p }.background(Color(0xB3080A0E)).pointerInput(Unit) { detectTapGestures { BiosAsk.close() } }, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(u.dp(20f))
        Column(Modifier.width(u.dp(620f)).graphicsLayer { if (look.full) { val s = 0.94f + 0.06f * p; scaleX = s; scaleY = s } }
            .clip(shape).background(C.bar).border(u.dp(1f), C.divider, shape).pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = u.dp(28f), vertical = u.dp(24f))) {
            BasicText(m.def.name.uppercase(), style = style(u, 18f, color = C.text2), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText("This game needs a BIOS file", Modifier.padding(top = u.dp(4f), bottom = u.dp(18f)), style = style(u, 28f, FontWeight.Bold), maxLines = 1)
            for (n in m.needs) Row(Modifier.padding(bottom = u.dp(8f)).fillMaxWidth().height(u.dp(60f)).clip(RoundedCornerShape(u.dp(12f))).background(C.panel).padding(horizontal = u.dp(20f)), verticalAlignment = Alignment.CenterVertically) {
                BasicText(n.file, Modifier.weight(1f), style = style(u, 24f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (m.needs.size > 1) BasicText(n.label, style = style(u, 18f, color = C.text2), maxLines = 1)
            }
            val sub = m.needs.first().names[0].substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "/$it" }
            val where = if (m.beside) "next to the game" + (if (Setup.patched) " in ROMs/${m.def.folder}" else "") else if (Setup.patched) "in ROMs/BIOS" else "in RetroArch/system$sub on the internal storage"
            BasicText("Put ${if (m.needs.size > 1) "the one for your game" else "it"} $where, with exactly this name. Then start the game again" + if (Setup.patched) ", frontBlue does the rest." else ".",
                Modifier.padding(top = u.dp(10f)), style = style(u, 18f, color = C.text2).copy(lineHeight = u.sp(25f)), maxLines = 3)
            Row(Modifier.padding(top = u.dp(18f))) {
                if (!Setup.patched) BasicText("A  Start anyway     ", Modifier.pointerInput(Unit) { detectTapGestures { BiosAsk.anyway() } }, style = style(u, 20f))
                BasicText("B  Back", Modifier.pointerInput(Unit) { detectTapGestures { BiosAsk.close() } }, style = style(u, 20f))
            }
        }
    }
}
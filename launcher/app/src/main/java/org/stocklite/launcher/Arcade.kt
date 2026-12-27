package org.stocklite.launcher

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Finds the core that fits an arcade game. Every arcade core expects its own version of a game's files, so the
 * fingerprints (CRC) in the zip's table of contents are compared with the core's public game list (assets/arcade).
 * Only reads; the user's own choice for a game always wins over what is found here.
 */
object Arcade {
    /** The cores with a list, best first. */
    private val CORES = listOf("fbneo", "mame2003_plus", "mame2003", "mame2010")
    private val SYSTEMS = setOf("fbneo", "mame", "model2")
    /** The cores a folder's games may get: MAME games stay with MAME, whatever version it takes. */
    private fun cores(d: SystemDef) = if (d.id == "mame") CORES - "fbneo" else CORES
    fun has(d: SystemDef) = d.id in SYSTEMS
    /** Zips other games need, not games themselves (BIOS and board files, from the cores' own lists): never shown as games. */
    private val EXTRA = ("3dobios acpsx airlbios aleck64 alg_bios ar_bios atarisy1 atluspsx atpsx awbios bctvidbs bios bubsys cchip cd32 " +
        "cdi chihiro cpzn1 cpzn2 crysbios cvs decocass f355bios fdsbios galgbios gq863 hikaru hng64 hod2bios isgsm " +
        "k573dio konamigv konamigx kviper m68705 mac2bios macsbios maxaflex megaplay megatech midssio model1io " +
        "model1io2 naomi naomi2 naomigd neocd neocdz neogeo nmk004 nss pgm playch10 psarc95 psx qsound qsound_hle " +
        "segabill sfcbox skns stvbios sys246 sys256 sys573 system22 systemy2 taitofx1 taitogn taitotz tps triforce " +
        "vspsx ym2413 ym2608 ym3812").split(' ').toSet()
    private val BOARD = Regex("coh\\d{3,4}[a-z]?|namcoc\\d\\d")
    fun extra(name: String) = name.lowercase(Locale.ROOT).let { it in EXTRA || BOARD.matches(it) }

    private class Entry(val parent: String, val bios: String, val flags: Int, val own: IntArray, val merged: IntArray)
    /** One core's list: the file as it is, plus where each game starts. */
    private class Roms(private val b: ByteArray) {
        private val at = HashMap<String, Int>(20000)
        private var p = 0
        private fun byte() = b[p++].toInt() and 255
        private fun short() = byte() shl 8 or byte()
        private fun text(): String { val n = byte(); return String(b, p, n, Charsets.US_ASCII).also { p += n } }
        private fun list() = IntArray(short()) { short() }
        init {
            val n = short() shl 16 or short()
            repeat(n) { val name = text(); at[name] = p; repeat(2) { val k = byte(); p += k }; p++; repeat(2) { val k = short(); p += 2 * k } }
        }
        fun find(name: String): Entry? { p = at[name] ?: return null; return Entry(text(), text(), byte(), list(), list()) }
    }
    private fun lists(ctx: Context): Map<String, Roms> = CORES.associateWith { c -> Roms(ctx.assets.open("arcade/$c.bin").use { it.readBytes() }) }

    /** How a game fits a core. good = plays; else [why]. */
    private class Fit(val good: Boolean, val why: String, val missing: Int = 0, val bios: Boolean = false)

    private class Look(val lists: Map<String, Roms>) {
        private val zips = HashMap<String, Set<Int>?>()
        private fun crcs(f: File): Set<Int>? = zips.getOrPut(f.path) {
            runCatching { ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory && it.crc >= 0 }.map { e -> (e.crc shr 16 xor e.crc).toInt() and 0xFFFF }.toHashSet() } }.getOrNull()
        }
        private val system = File(Environment.getExternalStorageDirectory(), "RetroArch/system")

        /** The BIOS zip this game needs and can't find, null = it has what it needs. */
        private fun noBios(list: Roms, e: Entry, dir: File, core: String, there: (Int) -> Boolean): String? {
            if (e.bios.isEmpty() || list.find(e.bios)?.own?.any { there(it) } == true) return null
            val z = e.bios + ".zip"
            return z.takeIf { !File(dir, z).isFile && !(core == "fbneo" && (File(system, "fbneo/$z").isFile || File(system, z).isFile)) }
        }
        fun noBios(game: File, core: String): String? {
            val list = lists[core] ?: return null
            val e = list.find(game.nameWithoutExtension.lowercase(Locale.ROOT)) ?: return null
            if (e.flags and 8 != 0) return null
            val dir = game.parentFile ?: return null
            val have = crcs(game) ?: return null
            val parent = if (e.parent.isEmpty()) null else crcs(File(dir, e.parent + ".zip"))
            return noBios(list, e, dir, core) { it in have || parent?.contains(it) == true }
        }

        /** null = the core's list doesn't have this game. */
        fun fit(game: File, core: String): Fit? {
            val list = lists[core] ?: return null
            val name = game.nameWithoutExtension.lowercase(Locale.ROOT)
            val e = list.find(name) ?: return null
            if (e.flags and 8 != 0) return Fit(true, "", bios = true)
            val dir = game.parentFile ?: return null
            val have = crcs(game) ?: return Fit(false, "The zip can't be read")
            val parent = if (e.parent.isEmpty()) null else crcs(File(dir, e.parent + ".zip"))
            fun there(c: Int) = c in have || parent?.contains(c) == true
            val lost = e.own.count { !there(it) }
            if (lost > 0) return Fit(false, if (lost == 1) "1 file is missing or different" else "$lost files are missing or different", lost)
            if (e.merged.any { !there(it) }) return Fit(false, "Needs ${e.parent}.zip in the same folder")
            noBios(list, e, dir, core, ::there)?.let { return Fit(false, if (core == "fbneo") "Needs $it in " + if (Setup.patched) "ROMs/BIOS" else "RetroArch/system/fbneo" else "Needs $it in the same folder") }
            if (e.flags and 4 != 0 && listOf(name, e.parent).none { d -> d.isNotEmpty() && File(dir, d).list().orEmpty().any { it.endsWith(".chd", true) } }) return Fit(false, "Needs its CHD file in a folder called $name")
            return if (e.flags and 3 == 2) Fit(false, "Doesn't work in ${Cores.name(core)}") else Fit(true, "")
        }
    }

    private val BRACKET = Regex("\\s*[(\\[][^()\\[\\]]*[)\\]]")
    /**
     * Real titles for arcade files: "dino" = "Cadillacs and Dinosaurs" (assets/arcade/titles.txt). Two versions of one game
     * in the same folder keep their version. Files the lists don't know are left out. Not on the main thread.
     */
    fun titles(ctx: Context, files: List<File>): Map<File, String> = runCatching {
        val names = files.associateWith { it.nameWithoutExtension.lowercase(Locale.ROOT) }
        val want = names.values.toHashSet(); val full = HashMap<String, String>()
        if (want.isNotEmpty()) ctx.assets.open("arcade/titles.txt").bufferedReader().useLines { all ->
            for (l in all) { val t = l.indexOf('\t'); if (t > 0) { val n = l.substring(0, t); if (n in want) full[n] = l.substring(t + 1) } }
        }
        fun short(s: String): String {
            var t = s
            while (true) { val n = BRACKET.replace(t, ""); if (n == t) break; t = n }
            return t.substringBefore(" / ").trim().ifEmpty { s }
        }
        val many = full.values.groupingBy { short(it).lowercase(Locale.ROOT) }.eachCount()
        val out = HashMap<File, String>()
        for ((f, n) in names) full[n]?.let { t -> val s = short(t); out[f] = if (many[s.lowercase(Locale.ROOT)] == 1) s else t }
        out
    }.onFailure { Log.w("LiteBlue", "arcade titles", it) }.getOrDefault(emptyMap())

    /** Just before a game starts: the BIOS zip it needs and can't find. Not on the main thread. */
    fun missingBios(ctx: Context, game: File, core: String): String? {
        if (core !in CORES || !game.extension.equals("zip", true)) return null
        return Look(mapOf(core to Roms(ctx.assets.open("arcade/$core.bin").use { it.readBytes() }))).noBios(game, core)
    }

    /** One game from the check's result: what each core's list says. Not on the main thread. */
    fun fits(ctx: Context, d: SystemDef, g: Game): Map<String, String> {
        val f = File(g.path)
        if (!f.extension.equals("zip", true)) return emptyMap()
        val look = Look(lists(ctx))
        return cores(d).associateWith { c -> look.fit(f, c).let { if (it == null) "doesn't know this game" else if (it.good) "fits this game" else it.why } }
    }

    /** A game that needs a hand. */
    class Problem(val def: SystemDef, val game: Game, val why: String)
    /** picked = games whose core the user chose. */
    class Result(val total: Int, val plays: List<Pair<String, Int>>, val moved: Int, val problems: List<Problem>, val picked: List<Problem>)

    /** Goes through all arcade games and gives each one the core that fits; the result tells about [only]'s games. Not on the main thread. */
    fun check(ctx: Context, systems: List<SystemEntry>, only: SystemDef? = null): Result {
        val t0 = System.nanoTime()
        val look = Look(lists(ctx))
        val have = Cores.installed() ?: setOf("fbneo", "mame2003_plus")      // not allowed to look: liteBlue's own two
        val plays = LinkedHashMap<String, Int>(); val problems = ArrayList<Problem>(); val picked = ArrayList<Problem>(); val found = HashMap<String, String?>()
        var total = 0; var moved = 0
        for (s in systems) if (has(s.def)) {
            val std = Cores.current(s.def); val cores = cores(s.def); val tell = only == null || only.id == s.def.id
            for (g in s.games) {
                val f = File(g.path)
                fun count() { if (tell) total++ }
                fun ready(core: String) { if (tell) plays[core] = (plays[core] ?: 0) + 1 }
                val own = Cores.chosen(g)
                if (own != null) {
                    count(); ready(if (own == Cores.SAME) std else own)
                    if (tell) picked += Problem(s.def, g, "You chose " + if (own == Cores.SAME) "the same core as all ${s.def.name} games" else Cores.name(own))
                    continue
                }         // the user's choice is never touched
                if (std !in CORES || !f.extension.equals("zip", true)) { count(); found[g.path] = null; ready(std); continue }      // can't be checked: stays as it is
                val now = look.fit(f, std)
                if (now?.bios == true || (now == null && CORES.any { look.fit(f, it)?.bios == true })) continue          // a BIOS file, not a game
                count()
                if (now?.good == true) { found[g.path] = null; ready(std); continue }
                val others = (cores - std).filter { look.fit(f, it)?.good == true }
                val core = others.firstOrNull { it in have }
                found[g.path] = core
                if (core != null) { if (tell) moved++; ready(core) }
                else if (tell) problems += Problem(s.def, g, others.firstOrNull()?.let { "Needs the ${Cores.name(it)} core" } ?: now?.why
                    ?: cores.mapNotNull { look.fit(f, it) }.minByOrNull { if (it.missing == 0) 1 else it.missing }?.why ?: if (s.def.id == "mame") "No MAME core knows this game" else "Not in any game list")
            }
        }
        Cores.found(found)
        Log.i("LiteBlue", "arcade check: $total games, $moved with another core, ${problems.size} problems, ${(System.nanoTime() - t0) / 1_000_000} ms")
        return Result(total, plays.toList().sortedByDescending { it.second }, moved, problems, picked)
    }

    /** After the first check, new games and another core for the whole system are looked after by themselves. */
    fun again(ctx: Context, systems: List<SystemEntry>) {
        if (!Cores.checked || systems.none { has(it.def) && it.games.isNotEmpty() }) return
        Thread { runCatching { check(ctx, systems) }.onFailure { Log.w("LiteBlue", "arcade check", it) } }.apply { priority = Thread.MIN_PRIORITY }.start()
    }
}
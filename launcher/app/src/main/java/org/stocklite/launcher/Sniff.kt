package org.stocklite.launcher

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.zip.ZipFile

/**
 * What a loose file is, wherever it lies: by an ending only one system uses (.sfc), by what is inside a zip, or by the first bytes of a disc image
 * (every console writes its name on its discs). Null = not sure, and then frontBlue leaves it alone. Only reads.
 */
object Sniff {
    // Endings that belong to one system only.
    val SURE = listOf("nes" to "nes fds", "snes" to "sfc smc", "n64" to "z64 n64 v64", "gb" to "gb", "gbc" to "gbc", "gba" to "gba", "ds" to "nds", "sms" to "sms",
        "gg" to "gg", "md" to "smd gen", "32x" to "32x", "dc" to "gdi cdi", "pce" to "pce", "ngpc" to "ngp ngc", "2600" to "a26", "5200" to "a52", "7800" to "a78", "coleco" to "col", "vectrex" to "vec", "c64" to "d64 t64 g64", "amiga" to "adf", "atari800" to "xex atr",
        "psp" to "cso", "gc" to "gcm", "wii" to "wbfs")
        .flatMap { (id, e) -> e.split(' ').map { it to id } }.toMap()
    private const val DISC_MIN = 8L shl 20            // smaller .bin / .img files are no discs

    /** Could it be a game, by its name? (Asked before a file is touched: a card with PC games has tens of thousands of others.) */
    fun maybe(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT).let { it in SURE || it in LOOK }
    private val LOOK = setOf("zip", "cue", "m3u", "iso", "bin", "img", "rvz", "wia", "gcz", "ciso")

    /** The system's id, or null. [f] = the file itself, or the list of a disc (.cue, .m3u). */
    fun system(f: File): String? {
        val e = f.extension.lowercase(Locale.ROOT)
        SURE[e]?.let { return it }
        return when (e) {
            "zip" -> zip(f)
            "cue" -> pointed(f, "cue")?.let { disc(it) }
            "m3u" -> pointed(f, "m3u")?.let { system(it) }
            "rvz", "wia", "gcz", "ciso" -> nintendo(f)
            "iso", "bin", "img" -> if (f.length() >= DISC_MIN) disc(f) else null
            else -> null
        }
    }

    /** One game in a zip: its biggest file says which system. Zips with many files are something else (PC games, arcade sets). */
    private fun zip(f: File): String? = runCatching {
        ZipFile(f).use { z ->
            if (z.size() > 6) return null
            z.entries().asSequence().filter { !it.isDirectory }.maxByOrNull { it.size }?.let { SURE[it.name.substringAfterLast('.', "").lowercase(Locale.ROOT)] }
        }
    }.getOrNull()

    private fun pointed(list: File, e: String): File? = runCatching {
        list.useLines { l -> l.map { it.trim() }.firstNotNullOfOrNull { t ->
            if (e == "cue") { if (t.startsWith("FILE", true)) t.substringAfter('"', "").substringBefore('"', "").ifEmpty { null } else null } else t.takeIf { it.isNotEmpty() && it[0] != '#' }
        } }?.let { File(list.parentFile, File(it.replace('\\', '/')).name) }?.takeIf { it.isFile && it.path != list.path }
    }.getOrNull()

    /** GameCube and Wii discs: a number of their own in the first bytes, in packed files behind the header. */
    private fun nintendo(f: File): String? = runCatching {
        val b = ByteArray(0x8020); val n = RandomAccessFile(f, "r").use { it.read(b) }
        fun word(at: Int) = if (at + 4 <= n) (b[at].toInt() and 255 shl 24) or (b[at + 1].toInt() and 255 shl 16) or (b[at + 2].toInt() and 255 shl 8) or (b[at + 3].toInt() and 255) else 0
        when (word(0)) {
            0x52565A01, 0x57494101 -> when (word(0x48)) { 1 -> "gc"; 2 -> "wii"; else -> null }          // RVZ, WIA
            0x01C00BB1 -> if (b[4].toInt() == 0) "gc" else "wii"                                         // GCZ
            else -> (if (word(0) == 0x4349534F) 0x8000 else 0).let { o -> if (word(o + 0x18) == 0x5D1C9EA3) "wii" else if (word(o + 0x1C) == 0xC2339F3D.toInt()) "gc" else null }
        }
    }.getOrNull()

    private fun disc(f: File): String? = runCatching {
        nintendo(f)?.let { return it }
        val b = ByteArray(minOf(f.length(), 2L shl 20).toInt())
        RandomAccessFile(f, "r").use { it.readFully(b) }
        fun text(at: Int, n: Int) = if (at + n <= b.size) String(b, at, n, Charsets.ISO_8859_1) else ""
        val head = text(0, 64)
        when {
            "SEGA SEGASATURN" in head -> return "sat"
            "SEGADISCSYSTEM" in head -> return "mcd"
            "SEGA SEGAKATANA" in head -> return "dc"
        }
        // 3DO: a volume header of its own, at the start of the first sector (raw images have 16 bytes before it).
        for (o in intArrayOf(0, 16)) if (b[o].toInt() == 1 && (1..5).all { b[o + it].toInt() == 0x5A }) return "3do"
        // The ISO header is in sector 16: plain (2048), raw mode 1 (+16) or raw mode 2 (+24).
        for (at in intArrayOf(16 * 2048, 16 * 2352 + 16, 16 * 2352 + 24)) if (text(at + 1, 5) == "CD001") {
            val sys = text(at + 8, 32)
            if (sys.startsWith("PSP GAME")) return "psp"
            // PlayStation 1 and 2 write the same name; the start-up file says BOOT2 on a PS2 disc.
            if (sys.startsWith("PLAYSTATION")) return if (f.length() > 900L shl 20 || find(b, "BOOT2")) "ps2" else "ps1"
            return null
        }
        if (find(b, "PC Engine CD-ROM SYSTEM")) "pccd" else null
    }.getOrNull()

    private fun find(b: ByteArray, s: String): Boolean {
        val t = s.toByteArray(Charsets.ISO_8859_1); val first = t[0]
        var i = 0; val end = b.size - t.size
        while (i <= end) { if (b[i] == first && t.indices.all { b[i + it] == t[it] }) return true; i++ }
        return false
    }
}

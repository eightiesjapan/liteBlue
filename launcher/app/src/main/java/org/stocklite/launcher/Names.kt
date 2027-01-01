package org.stocklite.launcher

import java.util.Locale

/**
 * Which system is a folder for, by its name? Capitals, spaces, dashes and dots never matter ("PS 2" = "ps2"). Then, in this order:
 * the name as it is, without words like "games" or "roms", without the maker ("Sony PS2"), and the parts of "Sega - Mega Drive - Genesis".
 */
class FolderNames(defs: List<SystemDef>) {
    private val keys = HashMap<String, SystemDef>().apply { for (d in defs) for (k in d.keys) putIfAbsent(k, d) }
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun find(name: String): SystemDef? = seen.getOrPut(name) { look(name) ?: NONE } as? SystemDef

    private fun look(name: String): SystemDef? {
        whole(name)?.let { return it }
        // "Sega - Mega Drive - Genesis", "Mega Drive (Genesis)", "GB & GBC": the parts that say something must all mean the same system.
        val parts = name.split(PARTS).map { it.trim() }.filter { p -> p.isNotEmpty() && words(p).any { it !in MAKERS } }
        return if (parts.size < 2 && parts.firstOrNull() == name.trim()) null else parts.mapNotNull { whole(it) }.distinct().singleOrNull()
    }

    private fun whole(name: String): SystemDef? {
        keys[norm(name)]?.let { return it }
        val w = words(name).filter { it !in FILLER }
        val short = w.joinToString("")
        if (short.isEmpty() || short == "pc") return null          // "PC Games" are Windows games, not DOS
        return keys[short] ?: w.filter { it !in MAKERS }.joinToString("").takeIf { it.isNotEmpty() && it != "pc" && it != short }?.let { keys[it] }
    }

    private fun words(s: String) = s.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    private companion object {
        val NONE = Any()
        val PARTS = Regex("\\s+-\\s+|[()\\[\\]&+,;]|\\s+and\\s+", RegexOption.IGNORE_CASE)
        val FILLER = ("games game roms rom iso isos chd chds collection romset romsets set sets pack full best my all the console system files backup backups " +
            "usa eur europe japan jp us eu pal ntsc world english en no intro nointro redump").split(' ').toSet()
        val MAKERS = "sega sony nintendo nec snk atari commodore panasonic microsoft coleco gce".split(' ').toSet()
    }
}
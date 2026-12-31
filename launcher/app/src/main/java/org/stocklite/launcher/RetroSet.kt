package org.stocklite.launcher

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import java.io.File

/**
 * Settings > RetroArch settings (only with the liteBlue patch: its controller profile and helper are needed).
 *
 * Other apps may not write RetroArch's own settings file, but RetroArch also reads RetroArch/config/<core>/<core>.cfg when a core
 * starts, and what is in there wins. So the choices are kept in RetroArch/liteblue/frontblue.txt (the installer reads them there
 * too), and just before a game starts [ready] puts them into the file of its core. Everything else in that file stays, and what
 * was put there is noted in liteblue/frontblue/<core>.cfg, so it can be taken out again.
 */
object RetroSet {
    enum class Row { Look, Speed, Resume, Back }

    /** The same layouts as in scripts/common.ps1 (HotkeyLayouts): keep both in step. L3 = hold, in all of them. */
    class Layout(val name: String, val save: String, val load: String, val ff: String, val shot: String, val slots: Boolean)
    val LAYOUTS = listOf(
        Layout("liteBlue", "103", "102", "105", "nul", true),
        Layout("Triggers", "105", "104", "103", "nul", true),
        Layout("Face buttons", "99", "100", "103", "97", true),
        Layout("Minimal", "103", "102", "nul", "nul", false))
    val SPEEDS = listOf("2x" to "2.000000", "3x" to "3.000000", "4x" to "4.000000", "6x" to "6.000000", "As fast as it can" to "0.000000")

    var row by mutableStateOf(Row.Look)
    /** What the user chose here; a missing name = as liteBlue was installed. */
    private var mine by mutableStateOf<Map<String, String>?>(null)
    private var keysInstalled = 0
    private var lookInstalled = false

    private val base get() = File(Environment.getExternalStorageDirectory(), "RetroArch")
    private val choices get() = File(base, "liteblue/frontblue.txt")

    private fun load(ctx: Context): Map<String, String> {
        keysInstalled = ((Launch.global(ctx, "liteblue_hotkeys")?.toIntOrNull() ?: 1) - 1).coerceIn(0, LAYOUTS.size - 1)
        lookInstalled = Launch.global(ctx, "liteblue_look") == "retro"
        val m = runCatching { choices.readLines().mapNotNull { l -> l.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap() }.getOrDefault(emptyMap())
        mine = m
        return m
    }

    fun open(ctx: Context) { row = Row.Look; load(ctx) }

    val keys get() = mine?.get("hotkeys")?.toIntOrNull()?.minus(1)?.takeIf { it in LAYOUTS.indices } ?: keysInstalled
    val look get() = when (mine?.get("look")) { "retro" -> true; "pixel" -> false; else -> lookInstalled }
    val speed get() = SPEEDS.indexOfFirst { it.second == mine?.get("speed") }.let { if (it < 0) 1 else it }
    val resume get() = mine?.get("resume") == "1"
    val changed get() = !mine.isNullOrEmpty()

    private fun choose(ctx: Context, name: String, value: String) = save(ctx, mine.orEmpty() + (name to value))
    private fun save(ctx: Context, m: Map<String, String>) {
        val before = look
        try {
            if (m.isEmpty()) choices.delete() else { choices.parentFile?.mkdirs(); write(choices, m.map { "${it.key}=${it.value}" }) }
            mine = m
        } catch (e: Exception) { Log.w("LiteBlue", "RetroArch choices", e); Nav.message = "Could not save that"; return }
        if (look != before) { val app = ctx.applicationContext; Thread { runCatching { shaders(app) }.onFailure { Log.w("LiteBlue", "retro look", it) } }.start() }
    }

    // ---- before a game --------------------------------------------------------------------------------

    private fun wanted(ctx: Context, resume: Boolean): Map<String, String> = LinkedHashMap<String, String>().apply {
        val m = load(ctx)                        // the installer may have changed the file
        if ("hotkeys" in m) LAYOUTS[this@RetroSet.keys].let { l ->
            put("input_enable_hotkey_btn", "106"); put("input_save_state_btn", l.save); put("input_load_state_btn", l.load)
            put("input_hold_fast_forward_btn", l.ff); put("input_toggle_fast_forward_btn", "nul"); put("input_hold_slowmotion_btn", "nul")
            put("input_screenshot_btn", l.shot)
            put("input_state_slot_increase_btn", if (l.slots) "h0right" else "nul"); put("input_state_slot_decrease_btn", if (l.slots) "h0left" else "nul")
        }
        if (m["look"] == "retro") put("video_shader_enable", "true")
        m["speed"]?.let { put("fastforward_ratio", it) }
        if (resume) {
            put("savestate_auto_save", "true"); put("savestate_auto_load", "true")
            // RetroArch only saves the place when it quits by itself. A tiny, invisible spot at the left edge does that, and the helper
            // presses it on a double tap of Home (KeyService.quitRetroArch: the same place).
            put("quit_press_twice", "false"); put("input_overlay_enable", "true"); put("input_overlay", File(base, "liteblue/quit.cfg").path)
            put("input_overlay_opacity", "0.000000"); put("input_overlay_hide_in_menu", "false"); put("input_overlay_hide_when_gamepad_connected", "false")
        }
    }

    private val NO_RESUME = setOf("mupen64plus_next_gles3", "mupen64plus_next")

    private val LINE = Regex("^\\s*([A-Za-z0-9_.-]+)\\s*=\\s*\"?(.*?)\"?\\s*$")
    private fun part(l: String) = LINE.find(l)?.let { it.groupValues[1] to it.groupValues[2] }

    /** Puts the choices into the settings of this core. A file that can't be read is left alone. */
    fun ready(ctx: Context, core: String) {
        if (!Setup.patched) return
        try {
            val folder = folders(ctx)[core]
            load(ctx)
            // Mupen64Plus-Next hangs for good when it saves its place while RetroArch's menu is open (the first tap of a double tap opens it).
            val resume = resume && core !in NO_RESUME
            val want = wanted(ctx, resume)
            tell(ctx, resume && folder != null)
            if (folder == null) return
            val f = File(base, "config/$folder/$folder.cfg"); val note = File(base, "liteblue/frontblue/$folder.cfg")
            val noted = if (note.isFile) note.readLines().mapNotNull(::part).toMap() else emptyMap()
            if (want.isEmpty() && noted.isEmpty()) return
            if (resume) File(base, "liteblue/quit.cfg").let { q -> if (!q.isFile || q.readLines() != SPOT) write(q, SPOT) }
            val old = if (f.exists()) f.readLines() else emptyList()
            val new = old.filter { l -> val (k, v) = part(l) ?: return@filter true; k !in want && noted[k] != v } + want.map { "${it.key} = \"${it.value}\"" }
            if (want.isNotEmpty() && noted != want) { note.parentFile?.mkdirs(); write(note, want.map { "${it.key} = \"${it.value}\"" }) }
            if (new.toSet() != old.toSet()) { if (new.all { it.isBlank() }) f.delete() else { f.parentFile?.mkdirs(); write(f, new) } }
            if (want.isEmpty()) note.delete()
        } catch (e: Exception) { Log.w("LiteBlue", "RetroArch settings for $core", e) }
    }

    private val SPOT = listOf("overlays = 1", "overlay0_full_screen = true", "overlay0_normalized = true", "overlay0_descs = 1",
        "overlay0_desc0 = \"exit_emulator,0.03,0.5,rect,0.003,0.003\"")

    private fun tell(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        Thread { runCatching { app.contentResolver.call(Uri.parse("content://org.stocklite.helper.lights"), "resume", null, Bundle().apply { putBoolean("on", on) }) } }.start()
    }

    /** Whole file or nothing: written next to it first. */
    private fun write(f: File, lines: List<String>) {
        val t = File(f.path + ".new"); t.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!t.renameTo(f)) { t.delete(); throw java.io.IOException("rename ${f.name}") }
    }

    private var folderMap: Map<String, String>? = null
    private fun folders(ctx: Context) = folderMap ?: ctx.assets.open("core-folders.txt").bufferedReader().readLines().filter { '=' in it && !it.startsWith("#") }
        .associate { it.substringBefore('=') to it.substringAfter('=').trim() }.also { folderMap = it }

    // ---- retro look -----------------------------------------------------------------------------------

    private val OURS = Regex("liteBlue|LightBlue|shaders_slang/handheld/", RegexOption.IGNORE_CASE)
    /** Off: our shaders are set aside (.off), the user's own stay. On: they come back, or are made like the installer does. */
    @Synchronized private fun shaders(ctx: Context) {
        val on = look
        val dir = File(base, "shaders/liteBlue")
        if (on) for (n in listOf("liteBlue.slangp", "shaders/liteBlue.slang")) File(dir, n).let { t ->
            if (!t.isFile) { t.parentFile?.mkdirs(); ctx.assets.open("shaders/$n").use { i -> t.outputStream().use { i.copyTo(it) } } }
        }
        val list = ctx.assets.open("retro-look.txt").bufferedReader().readLines().filter { !it.startsWith("#") }.flatMap { it.split('|').getOrNull(2).orEmpty().split(" + ") }.map { it.trim() }.filter { '=' in it }
            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        for ((core, pick) in list) runCatching {
            // "<core>/<games folder>": RetroArch uses that preset only for games in a folder of that name (Game Gear)
            val f = File(base, if ('/' in core) "config/$core.slangp" else "config/$core/$core.slangp"); val off = File(f.path + ".off")
            if (!on) { if (f.isFile && OURS.containsMatchIn(f.readText())) { off.delete(); f.renameTo(off) }; return@runCatching }
            if (f.isFile) return@runCatching                             // the user's own, or ours already
            if (off.isFile && off.renameTo(f)) return@runCatching
            val path = pick.split(';').firstNotNullOf { p -> when {
                p == "liteblue" -> File(dir, "liteBlue.slangp").path
                p.startsWith("slang-shaders:") -> File(dir, "slang-shaders/" + p.removePrefix("slang-shaders:")).takeIf { it.isFile }?.path
                else -> "/data/user/0/${Cores.RA}/shaders/shaders_slang/$p"
            } }
            f.parentFile?.mkdirs(); write(f, listOf("#reference \"$path\""))
        }.onFailure { Log.w("LiteBlue", "shader for $core", it) }
    }

    // ---- buttons --------------------------------------------------------------------------------------

    private var last = 0L
    fun onKey(ctx: Context, code: Int, repeat: Int): Boolean {
        val way = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else 0
        val now = SystemClock.uptimeMillis()
        if (way != 0 || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) { if (repeat > 0 && now - last < 230) return true; last = now }
        val n = Row.entries.size
        when {
            code == KeyEvent.KEYCODE_DPAD_UP -> if (row.ordinal > 0 || repeat == 0) row = Row.entries[Math.floorMod(row.ordinal - 1, n)]
            code == KeyEvent.KEYCODE_DPAD_DOWN -> if (row.ordinal < n - 1 || repeat == 0) row = Row.entries[(row.ordinal + 1) % n]
            way != 0 -> turn(ctx, row, way)
            code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER -> if (repeat == 0) press(ctx, row)
            else -> return false
        }
        return true
    }

    fun press(ctx: Context, r: Row) {
        if (r != Row.Back) turn(ctx, r, 1)
        else if (changed) { save(ctx, emptyMap()); if (!changed) Nav.message = "RetroArch is back to how it was installed" }
    }

    /** Settings > Hotkeys: this layout from now on. */
    fun chooseKeys(ctx: Context, i: Int) = choose(ctx, "hotkeys", "${i + 1}")

    fun turn(ctx: Context, r: Row, way: Int) {
        when (r) {
            Row.Look -> choose(ctx, "look", if (look) "pixel" else "retro")
            Row.Speed -> choose(ctx, "speed", SPEEDS[(speed + way).coerceIn(0, SPEEDS.size - 1)].second)
            Row.Resume -> choose(ctx, "resume", if (resume) "0" else "1")
            Row.Back -> {}
        }
    }
}

@Composable
internal fun RetroSetPage(u: Units) {
    val ctx = LocalContext.current
    val p = RetroSet
    Heading(u, 60f, 26f, "RetroArch settings")
    val h = 72f; val gap = 8f
    RetroSet.Row.entries.forEachIndexed { i, r ->
        val on = p.row == r; val back = r == RetroSet.Row.Back
        Line(u, 84f + i * (h + gap), h, on, greyed = back && !p.changed, onTap = { if (on || back) p.press(ctx, r); p.row = r }) {
            BasicText(when (r) { RetroSet.Row.Look -> "Retro look"; RetroSet.Row.Speed -> "Fast-forward"; RetroSet.Row.Resume -> "Games start"
                RetroSet.Row.Back -> if (p.changed) "Back to how it was installed" else "Everything is as it was installed" },
                Modifier.align(Alignment.CenterStart).offset(x = u.dp(28f)), style = style(u, 28f, FontWeight.Bold))
            if (back) { if (on && p.changed) BasicText("A", Modifier.align(Alignment.CenterEnd).offset(x = u.dp(-30f)), style = style(u, 26f, FontWeight.Bold)) }
            else Pick(u, when (r) { RetroSet.Row.Look -> if (p.look) "On" else "Off"; RetroSet.Row.Speed -> p.SPEEDS[p.speed].first
                else -> if (p.resume) "Where you left off" else "From the beginning" }, null, on) { p.row = r; p.turn(ctx, r, it) }
        }
    }
    val y = 84f + 4 * (h + gap) + 8f
    BasicText(when (p.row) {
        RetroSet.Row.Look -> if (p.look) "Old TV lines for consoles, arcade and computers, and the real screen look for handhelds. Shaders you set up yourself are not touched."
            else "A plain, sharp picture. You can still set up your own shaders in RetroArch: Quick Menu > Shaders."
        RetroSet.Row.Speed -> "How fast a game runs while you hold fast-forward."
        RetroSet.Row.Resume -> if (p.resume) "Double-tap Home to leave: the game carries on right there next time. To start over: Quick Menu > Restart. Nintendo 64 and a few others can't do this."
            else "Every game starts from the beginning. Your own quick saves stay."
        else -> "Undoes everything you changed here and in Hotkeys."
    } + (if (p.row == RetroSet.Row.Back) "" else " PlayStation 2 and DS games run in their own apps."), Modifier.offset(x = u.dp(64f), y = u.dp(y)).width(u.dp(780f)), style = style(u, 21f, color = C.text2).copy(lineHeight = u.sp(28f)))
}

package org.stocklite.launcher

import android.content.Context
import android.content.Intent
import android.util.Log

/** Starts a game with liteBlue's emulator pick for its system. Returns an error text or null. */
object Launch {
    private val RA get() = Cores.RA
    private val RA_CFG get() = "/storage/emulated/0/Android/data/$RA/files/retroarch.cfg"

    /**
     * Multi-disc game: a .m3u playlist of all its discs, so RetroArch can swap discs (Quick Menu > Disc Control).
     * Named like disc 1, so saves made with disc 1 before keep working. Lives in RetroArch's own folder on internal
     * storage (RetroArch can read it; the SD card is never written to). Null = start the file itself.
     */
    private fun discList(game: Game): String? {
        if (game.discs.size < 2) return null
        return try {
            val dir = java.io.File(android.os.Environment.getExternalStorageDirectory(), "RetroArch/liteblue/m3u").apply { mkdirs() }
            val f = java.io.File(dir, java.io.File(game.path).nameWithoutExtension + ".m3u")
            val text = game.discs.joinToString("\n", postfix = "\n")
            if (!f.isFile || f.readText() != text) f.writeText(text)
            f.path
        } catch (e: Exception) { Log.w("LiteBlue", "m3u failed", e); null }
    }

    /** A liteBlue marker the installer leaves on the handheld (settings global), or null. */
    fun global(ctx: Context, key: String): String? = runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, key) }.getOrNull()

    private var looking = false
    /** A on a game: looks for the BIOS it needs, then starts it. Without it a window says which file is missing ([BiosAsk]). */
    fun start(ctx: Context, sys: SystemDef, game: Game) {
        if (looking) return
        game.app?.let { Own.start(ctx, it); return }
        val core = Cores.forLaunch(sys, game)
        // Without the liteBlue patch nobody knows which cores are there: RetroArch hangs when it is told to use one it doesn't have.
        if (!Setup.patched && core.isNotEmpty() && !core.startsWith("app:") && Cores.retroArch) {
            if (!Cores.allowed()) { if (!Setup.askedCores) { Setup.askedCores = true; CorePick.askFirst(sys); Nav.message = "First let frontBlue see your cores"; return } }
            else if (Cores.installed()?.contains(core) == false) { CorePick.open(sys); Nav.message = "RetroArch has no core for ${sys.name} yet"; return }
        }
        // An app Android doesn't let near the games until the user has given it their folder: said once, before it fails.
        if (!Setup.patched && core.startsWith("app:") && ctx is android.app.Activity) Cores.folderFor(sys, core, game)?.let { dir ->
            val pkg = Cores.packageOf(core); val name = Cores.name(core)
            android.app.AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("$name must see your games first")
                .setMessage("Open it and add this games folder, once:\n\n$dir")
                .setPositiveButton("Open $name") { _, _ -> Setup.tell(pkg); try { ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(pkg)!!) } catch (e: Exception) { Nav.message = "Could not open $name" } }
                .setNeutralButton("Already done") { _, _ -> Setup.tell(pkg); start(ctx, sys, game) }
                .setNegativeButton("Cancel", null).show().getButton(android.app.AlertDialog.BUTTON_POSITIVE)?.let { b -> b.post { b.requestFocusFromTouch() } }
            return
        }
        if (!Bios.concerns(sys, game, core)) { play(ctx, sys, game)?.let { Nav.message = it }; return }
        looking = true
        Thread {
            val miss = runCatching { Bios.missing(ctx.applicationContext, sys, game, core) }.onFailure { Log.w("LiteBlue", "BIOS check", it) }.getOrNull()
            Art.onMain { looking = false; if (miss != null) BiosAsk.open(miss) else play(ctx, sys, game)?.let { Nav.message = it } }
        }.start()
    }

    /**
     * What RetroArch's own start page tells it: where its folders are. If frontBlue is the first to ever start RetroArch and leaves this out, RetroArch writes
     * settings without folders: it finds no BIOS files and puts saves next to the games. (liteBlue's installer has started RetroArch properly before.)
     */
    private fun ownFolders(ctx: Context, i: Intent) {
        val a = runCatching { ctx.packageManager.getApplicationInfo(RA, 0) }.getOrNull() ?: return
        val inner = android.os.Environment.getExternalStorageDirectory().absolutePath
        i.putExtra("DATADIR", a.dataDir).putExtra("APK", a.sourceDir).putExtra("SDCARD", inner).putExtra("EXTERNAL", "$inner/Android/data/$RA/files")
            .putExtra("IME", android.provider.Settings.Secure.getString(ctx.contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD))
    }

    /**
     * Screens faster than 60 Hz show a game that draws 60 pictures a second a little unevenly. The helper turns them down to 60 Hz while such
     * a game is in front. Computers, arcade games and European console games draw 50 to 70 pictures a second: they stay at the top rate.
     */
    private val SIXTY = setOf("nes", "snes", "n64", "gc", "md", "sms", "mcd", "32x", "sat", "dc", "ps1", "ps2", "3do", "2600", "5200", "7800", "coleco", "atari800")
    private val ALWAYS_SIXTY = setOf("gb", "gbc", "gba", "ds", "psp", "gg", "ngpc", "pce", "pccd", "wii")
    private val TAG = Regex("[(\\[]([^)\\]]*)[)\\]]")
    private val FIFTY = Regex("\\b(Europe|PAL|E|Germany|France|Spain|Italy|UK|Australia|Sweden|Netherlands|G[A-Z0-9]{2}P[0-9A-Z]{2})\\b")
    private val NOT_FIFTY = Regex("\\b(USA|Japan|World|NTSC|U|J|W|JU|UE|60 ?Hz)\\b")
    internal fun sixty(id: String, path: String): Boolean {
        if (id in ALWAYS_SIXTY) return true
        if (id !in SIXTY) return false
        val tags = TAG.findAll(path.substringAfterLast("/ROMs/")).map { it.groupValues[1] }.toList()
        return tags.none { FIFTY.containsMatchIn(it) } || tags.any { NOT_FIFTY.containsMatchIn(it) }
    }
    private fun steady(ctx: Context, pkg: String?, sys: SystemDef, game: Game) {
        if ((ctx.display?.supportedModes?.maxOf { it.refreshRate } ?: 60f) < 61f) return
        val app = ctx.applicationContext
        Thread { runCatching {
            val to = pkg?.takeIf { sixty(sys.id, game.path) && !(sys.id == "gc" && palDisc(game.path)) }
            app.contentResolver.call(android.net.Uri.parse("content://org.stocklite.helper.lights"), "hz", to, null)
        } }.start()
    }
    /** GameCube discs carry their region in the fourth letter of their number (GM4P01), whatever the file is called. Places: iso, rvz / wia, wbfs, ciso. */
    private fun palDisc(path: String) = runCatching { java.io.RandomAccessFile(path, "r").use { f ->
        val b = ByteArray(6)
        listOf(0L, 0x58L, 0x200L, 0x8000L).any { at -> f.seek(at); f.read(b) == 6 && String(b, Charsets.ISO_8859_1).matches(Regex("G[A-Z0-9]{2}[PDFSIXYU][A-Z0-9]{2}")) }
    } }.getOrDefault(false)

    fun play(ctx: Context, sys: SystemDef, game: Game): String? {
        val pm = ctx.packageManager
        fun has(p: String) = runCatching { pm.getPackageInfo(p, 0); true }.getOrDefault(false)
        val with = Cores.forLaunch(sys, game)      // this game's own core, else the user's for the system (X), else liteBlue's choice
        val i: Intent = when {
            with == Cores.ARMSX2 -> {
                if (!has("com.armsx2")) return "ARMSX2 is not installed"
                Intent(Intent.ACTION_VIEW).setClassName("com.armsx2", "com.armsx2.Main").putExtra("path", game.path)
            }
            with == Cores.MELON ->
                Intent().setClassName("org.stocklite.helper", "org.stocklite.helper.MelonLaunchActivity").putExtra("path", game.path)
            with.startsWith("app:") && !Cores.isThere(with) -> return "${Cores.name(with)} is not installed"
            with.startsWith("app:") -> Cores.appOf(sys, with)?.let { Cores.intent(it, game) } ?: return "No emulator for ${sys.name}"
            with.isNotEmpty() -> {
                if (!has(RA)) return "RetroArch is not installed"
                RetroSet.ready(ctx, with)
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(RA, "com.retroarch.browser.retroactivity.RetroActivityFuture")
                    .putExtra("ROM", discList(game) ?: game.path)
                    .putExtra("LIBRETRO", "/data/data/$RA/cores/${with}_libretro_android.so")
                    .putExtra("CONFIGFILE", RA_CFG)
                    .also { if (!Setup.patched) ownFolders(ctx, it) }
            }
            else -> return "No emulator for ${sys.name}"
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        steady(ctx, if (with == Cores.MELON) "me.magnum.melonds" else i.component?.packageName ?: i.`package`, sys, game)
        return try { ctx.startActivity(i); Library.played(game.path); null } catch (e: Exception) {
            Log.w("LiteBlue", "launch failed", e); e.message ?: "Could not start"
        }
    }
}

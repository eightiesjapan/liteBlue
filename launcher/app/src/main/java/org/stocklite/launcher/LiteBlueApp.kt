package org.stocklite.launcher

import android.app.Application
import android.os.Environment

object Startup {
    var reported = false
        private set
    fun report(act: android.app.Activity?) {
        if (reported) return
        reported = true
        act?.reportFullyDrawn()
        android.util.Log.i("LiteBlue", "start-up done: ${android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()} ms after process start")
    }
}

/** Starts reading the game index the moment the process starts, in parallel with the window being set up. */
class LiteBlueApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Dev.load(getExternalFilesDir(null))
        Pics.init(cacheDir)
        Themes.init(this)
        Scraper.init(this)
        Cores.init(this)
        Setup.init(this)
        Own.init(this)
        Updates.init(this)
        // Pre-load the first system pictures (current + next) while the window is being set up, at the
        // exact size the systems screen asks for (same cache key), so the first frame already has them.
        val artDir = getExternalFilesDir("art")?.let { java.io.File(it, "systems") }
        Library.onIndex = { list ->
            val px = resources.displayMetrics.widthPixels.coerceAtLeast(resources.displayMetrics.heightPixels) / 960f
            val u = Units(px, 1f, 1f); val cards = Themes.look().cards
            val w = Math.round(SCREEN_W * ART_OVERSCAN * px)
            val h = Math.round(SCREEN_H * ART_OVERSCAN * px)
            list.take(2).forEach { e ->
                Thread { kotlinx.coroutines.runBlocking { val f = Art.system(artDir, e.def.id); if (Themes.theme == Theme.Hardware) preloadMachine(e, artDir, u) else if (Themes.theme == Theme.Bubbles) preloadBubble(e, f, u) else if (Themes.theme == Theme.Boxes) preloadBox(e, f, u) else if (Themes.theme == Theme.Tiles) preloadTile(e, f, u) else if (Themes.theme == Theme.Blades) preloadBlade(e, f, u) else if (Themes.theme == Theme.Portal) preloadGate(e, f, u) else if (Themes.theme == Theme.Time) preloadTime(e, f, u) else if (Themes.theme == Theme.Emotion) Unit else if (Themes.theme == Theme.Desk) preloadDesk(this@LiteBlueApp, e, artDir, u) else if (cards) preloadCard(e, f, u) else Pics.load(f, w, h) } }.start()
            }
        }
        if (Environment.isExternalStorageManager()) Library.start(this)
    }
}

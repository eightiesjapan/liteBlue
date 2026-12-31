package org.stocklite.launcher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** The installer opens the cores question right away (and answers it, like the user would), and has the stick lights set to liteBlue. */
    private fun asked(i: Intent?) { when (i?.getStringExtra("ask")) {
        "cores" -> window.decorView.post { askForCores() }
        "lights" -> if (Setup.patched) lifecycleScope.launch { ScreenLights.liteBlue(this@MainActivity) }
    } }

    private companion object { var only: java.lang.ref.WeakReference<MainActivity>? = null }
    private var askedForFiles = 0L
    private val files = androidx.compose.runtime.mutableStateOf(Environment.isExternalStorageManager())      // may frontBlue read the games?
    fun askForFiles() {
        if (android.os.SystemClock.uptimeMillis() - askedForFiles < 1000) return
        askedForFiles = android.os.SystemClock.uptimeMillis()
        try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } catch (e: Exception) { Nav.message = "Android could not open that" }
    }
    private var early: Array<Any>? = null

    /** Android's own folder question for RetroArch's cores (once), opened on the right folder. */
    private val coresFolder = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { CorePick.answered(it); First.answered() }
    fun askForCores() { try { coresFolder.launch(Cores.start()) } catch (e: Exception) { Nav.message = "Android could not open that" } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android keeps a second frontBlue when an app opens it that way beside the one it runs as Home. Both would draw and answer: the newest one stays.
        only?.get()?.takeIf { it !== this && !it.isFinishing }?.finishAndRemoveTask()
        only = java.lang.ref.WeakReference(this)
        useTopRefreshRate()
        window.decorView.isSoundEffectsEnabled = false   // silent: no UI sounds anywhere
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // Everything the screens read is created here, before the first one is drawn. Created by a background thread at that very
        // moment it crashed the start now and then ("Reading a state that was created after the snapshot was taken").
        early = arrayOf(Rest, Nav, Setup, Updates, Scan, First, Bios, BiosAsk, Cores, CorePick, Library, Apps, Themes, Pics, Scraper, Gallery, SysGallery, Edit, Picker, Crop, Emotion, LightAsk, AppFly, LightAhead, Own)
        val ui = androidx.compose.ui.platform.ComposeView(this)
        ui.setContent {
            val d = LocalDensity.current
            val w = LocalWindowInfo.current.containerSize.width.coerceAtLeast(1)
            CompositionLocalProvider(LocalUnits provides Units(w / 960f, d.density, d.fontScale)) {
                if (files.value) App()
                else if (First.page != null) CompositionLocalProvider(LocalLook provides Themes.look()) { FirstPage(LocalUnits.current) }
                else Centered(LocalUnits.current, "Allow file access", "frontBlue needs it to find your games. Press A.")
            }
        }
        if (savedInstanceState == null) asked(intent)
        setContentView(KeyFrame().apply { addView(ui); isFocusableInTouchMode = true; requestFocus() })
    }

    /**
     * After a touch (and after every start) Android is in "touch mode" and swallows the first D-pad press just to
     * leave it. This frame sees the key earlier and uses it, so no press is ever lost.
     */
    private inner class KeyFrame : android.widget.FrameLayout(this) {
        override fun dispatchKeyEventPreIme(event: KeyEvent): Boolean =
            if (isInTouchMode && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) this@MainActivity.dispatchKeyEvent(event)
            else super.dispatchKeyEventPreIme(event)
    }

    override fun onResume() {
        super.onResume()
        touched(); Rest.setFront(true)
        Setup.look()
        Library.showPlayed()
        val had = files.value
        files.value = Environment.isExternalStorageManager()
        if (files.value) {
            Library.start(this)
            // Back from Android's question with a yes: no need to press the welcome button again.
            if (!had && First.page == First.Page.Welcome) First.look() else { Setup.first(); First.back() }
        } else if (Setup.fresh && First.page == null) First.begin()
        Apps.start(this)
        Videos.setFront(true)
        Updates.front(this)
    }

    /** A game or app opens on top: its clip must not keep playing underneath. */
    override fun onPause() {
        Videos.setFront(false)
        Rest.setFront(false)          // backgrounds stop drifting (screen off, a game on top)
        super.onPause()
    }

    /** Completely covered (by the game that was just started): now Recent may change its order, nobody sees it move. */
    override fun onStop() {
        Library.showPlayed()
        super.onStop()
    }

    /**
     * Home pressed while liteBlue is already in front: close what is open (details, a settings page, a game list)
     * and show the systems screen on the same system. Coming back from a game (liteBlue not in front) keeps the spot.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        asked(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME) && hasWindowFocus()) Nav.goHome()
    }

    /** A Home app never closes itself: Back on the systems screen does nothing. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {}

    /**
     * 120 Hz on panels that have it (RG476H / RG477V), 60 Hz on the RG406V. Nothing pressed for a while: the faster panels go down to 60 Hz as
     * well (nothing at rest moves faster than that), and back up with the first press.
     */
    private var fast = 0; private var slow = 0; private var rate = 0
    private fun useTopRefreshRate() {
        val disp = display ?: return
        val now = disp.mode
        val same = disp.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        fast = (same.maxByOrNull { it.refreshRate } ?: return).modeId
        slow = same.filter { it.refreshRate > 59f }.minByOrNull { it.refreshRate }?.modeId ?: fast
        setRate(fast)
        if (slow != fast) window.decorView.post(calmDown)
    }
    private fun setRate(m: Int) { if (m != rate) { rate = m; window.attributes = window.attributes.apply { preferredDisplayModeId = m } } }
    private val calmDown = object : Runnable { override fun run() { if (Beat.calm(5000)) setRate(slow); if (!isDestroyed) window.decorView.postDelayed(this, 1000) } }
    private fun touched() { Rest.touched(); if (rate == slow && fast != slow) setRate(fast) }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean { touched(); return super.dispatchTouchEvent(event) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        touched()
        if (event.action != KeyEvent.ACTION_DOWN) {
            if (event.action == KeyEvent.ACTION_UP) Nav.onKeyUp(event.keyCode)
            return isOurKey(event.keyCode) || super.dispatchKeyEvent(event)
        }
        if (!Environment.isExternalStorageManager()) {
            if (First.page != null) First.onKey(this, event.keyCode, event.repeatCount) else if (isA(event.keyCode) && event.repeatCount == 0) askForFiles()
            return true
        }
        // X and Y stop here even when a page has no use for them: Android would turn an unused X into A (and Y into Back).
        return Nav.onKey(this, event.keyCode, event.repeatCount) || event.keyCode == KeyEvent.KEYCODE_BUTTON_X || event.keyCode == KeyEvent.KEYCODE_BUTTON_Y || super.dispatchKeyEvent(event)
    }

    private fun isA(c: Int) = c == KeyEvent.KEYCODE_BUTTON_A || c == KeyEvent.KEYCODE_DPAD_CENTER || c == KeyEvent.KEYCODE_ENTER
    private fun isOurKey(c: Int) = isA(c) || c == KeyEvent.KEYCODE_BACK || c == KeyEvent.KEYCODE_BUTTON_B ||
        c in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT || c in KeyEvent.KEYCODE_BUTTON_L1..KeyEvent.KEYCODE_BUTTON_R2 ||
        c == KeyEvent.KEYCODE_BUTTON_Y || c == KeyEvent.KEYCODE_BUTTON_X || c == KeyEvent.KEYCODE_BUTTON_START || c == KeyEvent.KEYCODE_BUTTON_SELECT
}

package org.stocklite.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Colours from the liteBlue style guide. */
object C {
    val canvas = Color(0xFF101217)
    val bar = Color(0xFF14171D)
    val panel = Color(0xFF191D25)
    val key = Color(0xFF212733)
    val divider = Color(0xFF303744)
    val text = Color(0xFFF5F7FC)
    val text2 = Color(0xFFB2BDCC)
    val blue = Color(0xFF006EFF)
    val focus = Color(0xFF152641)
    val warn = Color(0xFFFF8A80)      // something went wrong (soft red)
}

val Selawik = FontFamily(
    Font(R.font.selawik_regular, FontWeight.Normal),
    Font(R.font.selawik_semibold, FontWeight.SemiBold),
    Font(R.font.selawik_bold, FontWeight.Bold),
)

/**
 * Design units: the mockups are drawn at 960x720. 1 unit = 1 mockup pixel, scaled to the real screen
 * (1280x960 panels get x4/3). Everything on screen is sized in these units.
 */
class Units(val pxPerUnit: Float, private val density: Float, private val fontScale: Float, val k: Float = 1f) {
    /** The same screen drawn smaller (samples in Settings > Themes); [k] = how much smaller. */
    fun scaled(by: Float) = Units(pxPerUnit * by, density, fontScale, k * by)
    /** For the size of pictures: x / fine. The real screen: full size; a sample: a bit more than it shows (painted at full size, Themes took 3.5 s of work). */
    val fine = if (k < 1f) 1f / 1.3f else k
    fun dp(v: Float): Dp = (v * pxPerUnit / density).dp
    fun sp(v: Float): TextUnit = (v * pxPerUnit / density / fontScale).sp
    fun px(v: Float): Float = v * pxPerUnit
}

val LocalUnits = staticCompositionLocalOf { Units(1f, 1f, 1f) }

/** Dev switches for performance tests: words in <app files>/dev-flags.txt (e.g. "noglow noshadow"). */
object Dev {
    var flags: Set<String> = emptySet()
    fun load(dir: File?) {
        flags = dir?.let { File(it, "dev-flags.txt") }?.takeIf { it.isFile }?.readText()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }
    fun on(f: String) = f in flags
}

/** Small picture cache: decoded once at the size it is shown, never bigger. */
object Pics {
    private val cache = object : LruCache<String, ImageBitmap>(128 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    /** At most four pictures are read or painted at once: more would take the processor away from what moves on the screen. */
    private val painters = Dispatchers.IO.limitedParallelism(4)
    private val missing = HashSet<String>()
    /** Goes up when picture files were added, replaced or removed: pictures on screen are looked up again. */
    var version by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    /** A picture that was still being painted when files changed is not kept: it may show the old files. */
    @Volatile private var round = 0
    fun changed() { round++; cache.evictAll(); synchronized(missing) { missing.clear() }; version++ }

    private fun key(file: File, w: Int, dim: Float) = "${file.path}@$w@$dim"

    /** Pre-sized copies (exact shown size, WebP) in the app's cache: later starts decode small files only. */
    private var sizedDir: File? = null
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
    fun init(cacheDir: File) { sizedDir = File(cacheDir, "sized2").apply { mkdirs() }
        writer.execute { File(cacheDir, "sized").deleteRecursively() }   // older copies: some were saved too dark
    }

    /** Throws away all small copies (made again from the originals when needed). */
    fun dropSized() { writer.execute { sizedDir?.listFiles()?.forEach { it.delete() } } }

    private fun sizedFile(src: File, w: Int, h: Int): File? = if (Dev.on("fresh")) null else sizedDir?.let {
        val id = "${src.path}|${src.lastModified()}|${src.length()}|$w|$h".hashCode().toUInt().toString(16)
        File(it, "$id.webp")
    }

    private fun decode(src: File, w: Int, h: Int, mutable: Boolean): Bitmap? {
        sizedFile(src, w, h)?.takeIf { it.isFile }?.let { f ->
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inMutable = mutable })?.let { return it }
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        if (o.outWidth <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= w && o.outHeight / (s * 2) >= h) s *= 2
        var b = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        // Scale so it just covers w x h (keeps its shape); never upscale.
        val k = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
        if (k < 0.98f) b = Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        val keep = b
        // Already the right size (our system pictures): shown straight from the original, no second lossy copy.
        if (s > 1 || k < 0.98f) sizedFile(src, w, h)?.let { f ->
            writer.execute {
                runCatching {
                    val tmp = File(f.path + ".tmp")
                    tmp.outputStream().use { keep.compress(Bitmap.CompressFormat.WEBP_LOSSY, 90, it) }
                    tmp.renameTo(f)
                }
            }
        }
        // The saver above may still be reading this one: darken a copy, never the same picture.
        return if (mutable) b.copy(Bitmap.Config.ARGB_8888, true) else b
    }

    fun cached(file: File?, w: Int, dim: Float = 0f): ImageBitmap? = file?.let { cache.get(key(it, w, dim)) }

    /**
     * Decodes at (about) the shown size into a GPU (HARDWARE) bitmap. [dim] darkens the picture once at load
     * time, so the screen never draws a full-screen dim layer every frame.
     */
    suspend fun load(file: File?, w: Int, h: Int, dim: Float = 0f): ImageBitmap? {
        if (file == null) return null
        val key = key(file, w, dim)
        cache.get(key)?.let { return it }
        if (synchronized(missing) { key in missing }) return null
        return withContext(painters) {
            val r = round
            val b = decode(file, w, h, mutable = dim > 0f)
            if (b == null) { if (r == round) synchronized(missing) { missing += key }; return@withContext null }
            if (dim > 0f) Canvas(b).drawColor(((dim * 255).toInt() shl 24))
            // Straight into GPU memory, off the UI thread, instead of one copy in memory plus one on the GPU.
            val hw = b.copy(Bitmap.Config.HARDWARE, false) ?: b.also { it.prepareToDraw() }
            hw.asImageBitmap().also { if (r == round) cache.put(key, it) }
        }
    }

    /** A picture painted once from others (a card, a whole background) and kept under [id]. [paint] gets a reader: file, width, height. */
    fun made(id: String): ImageBitmap? = cache.get(id)
    suspend fun make(id: String, paint: ((File, Int, Int) -> Bitmap?) -> Bitmap?): ImageBitmap? = cache.get(id) ?: withContext(painters) {
        val r = round
        val b = paint { f, w, h -> decode(f, w, h, mutable = false) } ?: return@withContext null
        (b.copy(Bitmap.Config.HARDWARE, false) ?: b.also { it.prepareToDraw() }).asImageBitmap().also { if (r == round) cache.put(id, it) }
    }

    /** First existing file among base.{webp,png,jpg} in dir. */
    fun find(dir: File?, base: String): File? {
        if (dir == null) return null
        // The USA logos of Sega's machines, if the user wants those names.
        if (Themes.sega == Sega.Genesis && dir.name == "logos" && !base.endsWith("usa")) find(dir, base + "usa")?.let { return it }
        for (e in arrayOf("webp", "png", "jpg", "jpeg")) File(dir, "$base.$e").let { if (it.isFile) return it }
        return null
    }

    /** A soft halo or shadow of a rounded box: drawn once per size, reused every frame. */
    private val glows = HashMap<String, ImageBitmap>()
    fun glow(w: Int, h: Int, radius: Float, blur: Float, argb: Int): ImageBitmap = glows.getOrPut("$w:$h:$radius:$blur:$argb") {
        val pad = (blur * 2.5f).toInt()
        val bmp = Bitmap.createBitmap(w + pad * 2, h + pad * 2, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = argb; maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        Canvas(bmp).drawRoundRect(RectF(pad.toFloat(), pad.toFloat(), (pad + w).toFloat(), (pad + h).toFloat()), radius, radius, p)
        bmp.asImageBitmap()
    }
}

@Composable
fun rememberPic(file: File?, w: Int, h: Int, dim: Float = 0f): State<ImageBitmap?> =
    produceState(initialValue = Pics.cached(file, w, dim), file, w, Pics.version) { value = Pics.load(file, w, h, dim) }

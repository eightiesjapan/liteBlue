package org.stocklite.launcher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The user's own pictures, videos and texts.
 *   art/mine/<system id>.webp           own system picture (liteBlue's own one in art/systems stays untouched); .full and .spot: see PicSpot
 *   media/<system id>/{box2d,fanarts,videos}/<ROM name>.*    same place as downloaded art
 *   media/<system id>/.mine             "<kind><tab><ROM name>": chosen by the user, never replaced by a download
 *   info/<ROM name>.json, "mine": [..]  fields typed by the user, kept when details are downloaded
 *                                       (".mine" has "info<tab><ROM name>" while the file holds nothing but those)
 */
object Art {
    const val COVER = "box2d"; const val BACK = "fanarts"; const val VIDEO = "videos"; const val INFO = "info"
    val IMAGES = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "avif", "gif")
    val VIDEOS = setOf("mp4", "m4v", "webm", "mkv")
    val FIELDS = listOf("name", "year", "genre", "players", "developer", "publisher", "description")
    private val EXT = listOf("webp", "png", "jpg", "jpeg")
    private val main = Handler(Looper.getMainLooper())

    private fun mineDir(artDir: File?) = artDir?.parentFile?.let { File(it, "mine") }
    /** The picture of a system: the user's own one, else liteBlue's. [artDir] = art/systems. */
    fun system(artDir: File?, id: String): File? = Pics.find(mineDir(artDir), id) ?: Pics.find(artDir, id)
    fun isOwn(artDir: File?, id: String) = Pics.find(mineDir(artDir), id) != null

    /** [b] = the part that is shown, [whole] = the picture it comes from, [spot] = where it was put (see PicSpot). */
    internal fun saveSystem(artDir: File?, id: String, b: Bitmap, whole: File, spot: String): Boolean {
        // See-through pictures (machine photos) get the dark grey behind them: the screens lay one picture over another.
        val solid = if (!b.hasAlpha()) b else Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also {
            android.graphics.Canvas(it).run { drawColor(C.canvas.toArgb()); drawBitmap(b, 0f, 0f, null) } }
        val dir = mineDir(artDir) ?: return false
        dir.mkdirs()
        val full = File(dir, "$id.full"); val tmp = File(dir, ".$id.full.part")
        if (whole.path != full.path) { whole.copyTo(tmp, overwrite = true); if (!tmp.renameTo(full)) { tmp.delete(); return false } }
        File(dir, "$id.spot").writeText(spot)
        PicSpot.forget()
        return save(solid, dir, id)
    }
    fun resetSystem(artDir: File?, id: String) { mineDir(artDir)?.let { remove(it, id, EXT + listOf("full", "spot")) }; PicSpot.forget() }
    /** The whole picture behind an own one, if it is still there. */
    internal fun whole(artDir: File?, id: String): File? = mineDir(artDir)?.let { File(it, "$id.full") }?.takeIf { it.isFile }
    internal fun spotFile(artDir: File?, id: String): File? = mineDir(artDir)?.let { File(it, "$id.spot") }

    // ------------------------------------------------------------------ one game's files

    fun savePicture(gameDir: File, kind: String, base: String, b: Bitmap): Boolean =
        save(b, File(gameDir, kind), base).also { if (it) mark(gameDir, kind, base, true) }

    /**
     * Can this device show the video? Some clips are stored with full colour detail (H.264 4:2:2 / 4:4:4), which no
     * handheld chip decodes: they would stay black.
     */
    fun canPlay(f: File): Boolean {
        val x = android.media.MediaExtractor()
        return try {
            x.setDataSource(f.path)
            (0 until x.trackCount).map { x.getTrackFormat(it) }.firstOrNull { it.getString("mime")?.startsWith("video/") == true }?.let { v ->
                // H.264: the profile is the byte after the SPS header (00 00 00 01 67 <profile>).
                val sps = if (v.getString("mime") == "video/avc") v.getByteBuffer("csd-0") else null
                val profile = if (sps != null && sps.limit() > 5) sps.get(5).toInt() and 0xFF else 0
                profile !in setOf(122, 244, 44) && android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).findDecoderForFormat(v) != null
            } ?: false
        } catch (e: Exception) { false } finally { x.release() }
    }

    /** null = saved, else what is wrong. */
    fun saveVideo(gameDir: File, base: String, src: File): String? {
        if (src.length() > 300L * 1024 * 1024) return "That video is too big (300 MB at most)"
        val ok = runCatching {
            MediaMetadataRetriever().use { r -> r.setDataSource(src.path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes" }
        }.getOrDefault(false)
        if (!ok || !canPlay(src)) return "This device can't play that video"
        val dir = File(gameDir, VIDEO).apply { mkdirs() }
        val tmp = File(dir, ".$base.part")
        return try {
            src.inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            if (!tmp.renameTo(File(dir, "$base.mp4"))) return "Could not save the video"
            mark(gameDir, VIDEO, base, true); changed(null); null
        } catch (e: Exception) { "Could not save the video" } finally { tmp.delete() }
    }

    /** Puts a downloaded file in place (chosen in the gallery): not "own", so it counts as ScreenScraper's. */
    fun place(gameDir: File, kind: String, base: String, from: File): Boolean {
        val dir = File(gameDir, kind).apply { mkdirs() }
        val to = File(dir, "$base.${if (kind == VIDEO) "mp4" else from.extension}")
        val tmp = File(dir, ".${to.name}.part")
        return try {
            from.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(to)) return false
            if (kind != VIDEO) dropOthers(to)
            mark(gameDir, kind, base, false); changed(null); true
        } catch (e: Exception) { false } finally { tmp.delete() }
    }

    fun removeFile(gameDir: File, kind: String, base: String) {
        remove(File(gameDir, kind), base, if (kind == VIDEO) listOf("mp4") else EXT)
        mark(gameDir, kind, base, false)
    }

    private fun lines(f: File) = if (f.isFile) f.readLines().filter { it.isNotBlank() } else emptyList()
    fun own(gameDir: File, kind: String, base: String) = "$kind\t$base" in lines(File(gameDir, ".mine"))
    @Synchronized private fun mark(gameDir: File, kind: String, base: String, on: Boolean) {
        val f = File(gameDir, ".mine"); val l = "$kind\t$base"
        val now = lines(f)
        if (on == (l in now)) return
        gameDir.mkdirs()
        f.writeText((if (on) now + l else now - l).joinToString("") { it + "\n" })
    }

    // ------------------------------------------------------------------ texts

    fun infoFile(gameDir: File, base: String) = File(File(gameDir, "info"), "$base.json")
    /** A game's saved details. Web codes in files from older downloads are turned into plain text here. */
    fun readInfo(f: File): JSONObject = runCatching {
        if (!f.isFile) return@runCatching JSONObject()
        val o = JSONObject(f.readText())
        for (k in o.keys().asSequence().toList()) (o.opt(k) as? String)?.let { o.put(k, plain(it)) }
        o
    }.getOrDefault(JSONObject())

    private val CODE = Regex("&(#\\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,30});")
    /** ScreenScraper's texts hold web codes: &quot; -> ", &amp; -> &, &#039; -> '. Line breaks stay; unknown codes are left alone. */
    fun plain(s: String): String = if ('&' !in s) s else CODE.replace(s) { m ->
        val c = m.groupValues[1]
        if (c[0] != '#') android.text.Html.fromHtml(m.value, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
        else (if (c[1] == 'x' || c[1] == 'X') c.substring(2).toInt(16) else c.substring(1).toInt())
            .takeIf { it > 0 && Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: m.value
    }

    /** The ROM names whose details were only typed by the user, never downloaded. */
    fun typedOnly(gameDir: File): Set<String> = lines(File(gameDir, ".mine")).filter { it.startsWith("$INFO\t") }.mapTo(HashSet()) { it.substringAfter('\t') }
    /** Details were downloaded for this game (so ScreenScraper knows it). */
    fun hasInfo(gameDir: File, base: String) = infoFile(gameDir, base).isFile && !own(gameDir, INFO, base)
    fun infoDownloaded(gameDir: File, base: String) = mark(gameDir, INFO, base, false)

    /** Fields typed by the user win over downloaded ones. */
    fun keepMine(old: JSONObject, new: JSONObject): JSONObject {
        val mine = old.optJSONArray("mine") ?: return new
        for (i in 0 until mine.length()) { val k = mine.getString(i); if (old.has(k)) new.put(k, old.get(k)) else new.remove(k) }
        return new.put("mine", mine)
    }

    fun saveInfo(gameDir: File, base: String, typed: Map<String, String>) {
        val f = infoFile(gameDir, base)
        val o = readInfo(f)
        val mine = o.optJSONArray("mine")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } } ?: LinkedHashSet()
        for ((k, v) in typed) if (v.trim() != o.optString(k)) { if (v.isBlank()) { o.remove(k); mine -= k } else { o.put(k, v.trim()); mine += k } }
        if (mine.isEmpty() && o.length() == 0) return
        if (mine.isEmpty()) o.remove("mine") else o.put("mine", JSONArray(mine.toList()))
        if (!f.isFile) mark(gameDir, INFO, base, true)
        write(f, o)
    }

    fun write(f: File, o: JSONObject) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.part")
        tmp.writeText(o.toString(1)); tmp.renameTo(f)
    }

    // ------------------------------------------------------------------ clear everything that was downloaded

    class Cleared(val pictures: Int, val videos: Int, val texts: Int, val bytes: Long) { val any get() = pictures + videos + texts > 0 }

    /**
     * Deletes all downloaded covers, backgrounds, videos and details of every system, and forgets which games were not
     * found. Kept: the user's own files and typed texts, the games picked by hand (.ids), and all system pictures (art/).
     * [really] = false only counts. Call off the main thread.
     */
    fun clearDownloads(media: File, really: Boolean): Cleared {
        var pictures = 0; var videos = 0; var texts = 0; var bytes = 0L
        for (dir in media.listFiles { f -> f.isDirectory } ?: emptyArray()) {
            val mine = lines(File(dir, ".mine")).toHashSet()
            for (kind in listOf(COVER, BACK, VIDEO)) for (f in File(dir, kind).listFiles { f -> f.isFile } ?: emptyArray()) {
                if ("$kind\t${f.nameWithoutExtension}" in mine) continue
                val size = f.length()
                if (really && !f.delete()) continue
                bytes += size
                if (!f.name.startsWith(".")) if (kind == VIDEO) videos++ else pictures++
            }
            for (f in File(dir, INFO).listFiles { f -> f.isFile } ?: emptyArray()) {
                val base = f.nameWithoutExtension
                if ("$INFO\t$base" in mine) continue
                val o = readInfo(f)
                val typed = o.optJSONArray("mine")?.takeIf { it.length() > 0 }
                val size = f.length()
                if (really) {
                    if (typed == null) { if (!f.delete()) continue }
                    else { mark(dir, INFO, base, true); write(f, keepMine(o, JSONObject())) }
                }
                texts++; bytes += size
            }
            if (really) { File(dir, ".notfound").delete(); File(dir, ".novideo").delete() }
        }
        return Cleared(pictures, videos, texts, bytes)
    }

    // ------------------------------------------------------------------ pictures

    /** Any picture file, turned the right way up and no bigger than [max] on its long side. null = not a picture. */
    fun decode(f: File, max: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = max.toFloat() / maxOf(info.size.width, info.size.height)
            if (k < 1f) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
    } catch (e: Exception) { Log.w("LiteBlue", "picture: ${e.javaClass.simpleName}"); null }

    /** Do two files show the same picture? (Compared as 16 x 9 dots.) */
    fun same(a: File, b: File): Boolean {
        fun dots(f: File) = decode(f, 160)?.let { Bitmap.createScaledBitmap(it, 16, 9, true) }?.let { s -> IntArray(144).also { s.getPixels(it, 0, 16, 0, 0, 16, 9) } }
        val x = dots(a) ?: return false; val y = dots(b) ?: return false
        var d = 0L
        for (i in x.indices) for (s in listOf(0, 8, 16)) d += kotlin.math.abs((x[i] shr s and 0xFF) - (y[i] shr s and 0xFF))
        return d / (144 * 3) < 12
    }

    private fun save(b: Bitmap, dir: File, base: String): Boolean {
        val tmp = File(dir, ".$base.part")
        return try {
            dir.mkdirs()
            val ok = tmp.outputStream().use { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) } && tmp.renameTo(File(dir, "$base.webp"))
            if (ok) for (e in EXT) if (e != "webp") File(dir, "$base.$e").delete()
            if (ok) changed(null)
            ok
        } catch (e: Exception) { false } finally { tmp.delete() }
    }

    private fun remove(dir: File, base: String, exts: List<String>) { for (e in exts) File(dir, "$base.$e").delete(); changed(null) }

    /** After a download: drop the same picture in another format (a .png would win over a new .jpg). */
    fun dropOthers(f: File) { for (e in EXT) if (e != f.extension) File(f.parentFile, "${f.nameWithoutExtension}.$e").delete() }

    /** Files changed: every picture on screen is looked up again. */
    fun changed(then: (() -> Unit)?) { main.post { Pics.changed(); then?.invoke() } }
    fun onMain(f: () -> Unit) { main.post(f) }
}

/** A native list question (D-pad, A and touch work by themselves). */
fun ask(act: Activity, title: String, items: List<Pair<String, () -> Unit>>) {
    AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
        .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
        .setNegativeButton("Cancel", null).show().focusFirst()
}

/** The first option is highlighted at once (in touch mode Android would use up the first D-pad press for that). */
fun AlertDialog.focusFirst() {
    val l = listView ?: return
    fun now() { l.post { l.requestFocusFromTouch(); l.setSelection(0) } }
    if (l.hasWindowFocus()) { now(); return }
    l.viewTreeObserver.addOnWindowFocusChangeListener(object : android.view.ViewTreeObserver.OnWindowFocusChangeListener {
        override fun onWindowFocusChanged(has: Boolean) { if (has) { l.viewTreeObserver.removeOnWindowFocusChangeListener(this); now() } }
    })
}

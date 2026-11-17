package com.didyme.touche.gif

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.graphics.Paint
import android.util.LruCache
import com.didyme.touche.clip.Clips
import com.didyme.touche.clip.SecureFile
import com.didyme.touche.emoji.Emojis
import java.io.File
import java.util.concurrent.Executors

/**
 * Les médias du clavier, partagés par le clavier et les écrans de l'app (même processus) :
 * emoji, historique du presse-papiers (chiffré), « Mes GIF » et leurs vignettes.
 */
object Media {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "touche-media") }

    @Volatile private var emojis: Emojis? = null
    fun emojis(ctx: Context): Emojis = emojis ?: synchronized(this) {
        emojis ?: run {
            val tsv = ctx.assets.open("emoji/emoji.tsv").bufferedReader().use { it.readText() }
            // Seulement les emoji que la police du système sait dessiner.
            val probe = Paint()
            Emojis(tsv) { probe.hasGlyph(it) }.also { emojis = it }
        }
    }

    private var gifs: MyGifs? = null
    @Synchronized fun gifs(ctx: Context): MyGifs =
        gifs ?: MyGifs(File(ctx.applicationContext.noBackupFilesDir, "gifs")).also { gifs = it }

    private var stickers: MyGifs? = null
    /** « Mes stickers » : même rangement que Mes GIF, dans un dossier à part. */
    @Synchronized fun stickers(ctx: Context): MyGifs =
        stickers ?: MyGifs(File(ctx.applicationContext.noBackupFilesDir, "stickers")).also { stickers = it }

    // --- Versions GIF ----------------------------------------------------------------------------

    private val converter = Executors.newSingleThreadExecutor { r ->
        Thread(r, "touche-gif").apply { priority = Thread.MIN_PRIORITY }
    }
    private val preparing = HashSet<String>()

    /**
     * Prépare la version GIF de [g] si elle manque (WebP, vidéo), puis appelle [done] avec le
     * fichier (ou null en cas d'échec), sur le fil de conversion.
     */
    fun prepareGif(ctx: Context, g: MyGif, done: ((File?) -> Unit)? = null) {
        val gifs = gifs(ctx)
        val out = gifs.gifVersion(g)
        if (!gifs.needsGifVersion(g)) { done?.invoke(null); return }
        if (out.exists()) { done?.invoke(out); return }
        synchronized(preparing) { if (!preparing.add(g.id) && done == null) return }
        converter.execute {
            val t0 = System.nanoTime()
            val ok = out.exists() || GifConvert.convert(gifs.file(g), g.mime, out)
            android.util.Log.i("Touche", "GIF ${g.id} (${g.mime}) → ${if (ok) "${out.length() / 1024} Ko" else "échec"} en ${(System.nanoTime() - t0) / 1_000_000} ms")
            synchronized(preparing) { preparing.remove(g.id) }
            done?.invoke(if (ok && gifs.get(g.id) != null) out else null)
        }
    }

    /** Prépare en arrière-plan les versions GIF qui manquent (GIF ajoutés avant la 0.3.3). */
    fun prepareMissing(ctx: Context) {
        val gifs = gifs(ctx)
        for (g in gifs.all()) if (gifs.needsGifVersion(g) && !gifs.gifVersion(g).exists()) prepareGif(ctx, g)
    }

    // --- Presse-papiers --------------------------------------------------------------------------

    val clips = Clips()
    private var clipFile: SecureFile? = null

    @Synchronized fun loadClips(ctx: Context) {
        if (clipFile != null) return
        val f = SecureFile(ctx.applicationContext, "clips.bin", "touche-clips")
        clipFile = f
        io.execute { f.read()?.let { clips.load(it) } }
    }

    fun saveClips() {
        val f = clipFile ?: return
        io.execute { f.write(clips.serialize()) }
    }

    // --- Vignettes -------------------------------------------------------------------------------

    private val thumbs = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Vignette (première image) d'un GIF ou d'un sticker, décodée en arrière-plan ; null en attendant. */
    fun thumbnail(ctx: Context, g: MyGif, sizePx: Int, store: MyGifs = gifs(ctx), ready: () -> Unit): Bitmap? {
        thumbs.get(g.id)?.let { return it }
        val file = store.file(g)
        io.execute {
            val b = decode(file, g.mime, sizePx) ?: return@execute
            thumbs.put(g.id, b)
            ready()
        }
        return null
    }

    fun forget(id: String) { thumbs.remove(id) }

    fun decode(file: File, mime: String, sizePx: Int): Bitmap? = try {
        if (mime.startsWith("video/")) {
            MediaMetadataRetriever().run {
                setDataSource(file.path)
                val b = getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, sizePx, sizePx)
                release()
                b
            }
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                val scale = maxOf(1, minOf(info.size.width, info.size.height) / sizePx)
                d.setTargetSampleSize(scale)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }
    } catch (_: Exception) { null }
}

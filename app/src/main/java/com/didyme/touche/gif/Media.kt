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

    /** Vignette (première image) d'un GIF, décodée en arrière-plan ; null en attendant. */
    fun thumbnail(ctx: Context, g: MyGif, sizePx: Int, ready: () -> Unit): Bitmap? {
        thumbs.get(g.id)?.let { return it }
        val file = gifs(ctx).file(g)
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

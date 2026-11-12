package com.didyme.touche.gif

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Convertit un WebP animé ou une vidéo MP4 en GIF : beaucoup d'apps (Signal, Molly…) ne gardent
 * l'animation que des vrais GIF, et recompressent le reste en image fixe. Taille limitée
 * ([MAX_SIDE] pixels, [MAX_FRAMES] images) pour un envoi rapide.
 */
object GifConvert {
    const val MAX_SIDE = 320
    const val MAX_FRAMES = 150
    private const val VIDEO_FPS = 12

    /** Écrit [out] ; false si le fichier n'a pas pu être lu. */
    fun convert(file: File, mime: String, out: File): Boolean {
        val src = try {
            when (mime) {
                "image/webp" -> webp(file)
                "video/mp4" -> video(file)
                else -> null
            }
        } catch (e: Exception) { android.util.Log.w("Touche", "GIF : lecture impossible", e); null } ?: return false
        val tmp = File(out.path + ".tmp")
        return try {
            tmp.outputStream().buffered(1 shl 16).use { GifEncoder.encode(src, it) }
            tmp.renameTo(out)
        } catch (e: Exception) {
            android.util.Log.w("Touche", "GIF : conversion impossible", e)
            tmp.delete(); false
        } finally {
            src.close()
        }
    }

    /** Dimensions réduites pour que le grand côté fasse au plus [MAX_SIDE]. */
    private fun scaled(w: Int, h: Int): Pair<Int, Int> {
        val s = minOf(1f, MAX_SIDE.toFloat() / maxOf(w, h))
        return maxOf(1, Math.round(w * s)) to maxOf(1, Math.round(h * s))
    }

    /** Un pas pour ne garder qu'au plus [MAX_FRAMES] images (les durées sont additionnées). */
    private fun step(count: Int) = (count + MAX_FRAMES - 1) / MAX_FRAMES

    private fun webp(file: File): FrameSource? {
        val anim = WebpAnim.parse(file.readBytes()) ?: return null
        val (w, h) = scaled(anim.width, anim.height)
        val keep = step(anim.frames.size)
        return object : FrameSource {
            override val width = w
            override val height = h
            override fun forEach(frame: (IntArray, Int) -> Unit) {
                val canvasBmp = Bitmap.createBitmap(anim.width, anim.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(canvasBmp)
                val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val smallCanvas = Canvas(small)
                val filter = Paint(Paint.FILTER_BITMAP_FLAG)
                val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
                val px = IntArray(w * h)
                var delay = 0
                for ((i, f) in anim.frames.withIndex()) {
                    val img = BitmapFactory.decodeByteArray(f.webp, 0, f.webp.size)
                    if (img != null) {
                        canvas.drawBitmap(img, f.x.toFloat(), f.y.toFloat(), if (f.blend) null else replace)
                        img.recycle()
                    }
                    delay += f.durationMs.coerceAtLeast(20)
                    if ((i + 1) % keep == 0 || i == anim.frames.lastIndex) {
                        small.eraseColor(0)
                        smallCanvas.drawBitmap(canvasBmp, Rect(0, 0, anim.width, anim.height), Rect(0, 0, w, h), filter)
                        small.getPixels(px, 0, w, 0, 0, w, h)
                        frame(px, delay)
                        delay = 0
                    }
                    if (f.dispose) {
                        canvas.save()
                        canvas.clipRect(f.x, f.y, f.x + f.width, f.y + f.height)
                        canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                        canvas.restore()
                    }
                }
                canvasBmp.recycle(); small.recycle()
            }
        }
    }

    private fun video(file: File): FrameSource? {
        val r = MediaMetadataRetriever()
        r.setDataSource(file.path)
        fun meta(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0L
        val count = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT).toInt()
        val duration = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)
        // La taille d'une vraie image : la rotation est déjà appliquée, ou pas, selon les appareils.
        val first = if (count > 0 && duration > 0) try { r.getFrameAtIndex(0) } catch (_: Exception) { null } else null
        if (first == null) { r.release(); return null }
        val vw = first.width
        val vh = first.height
        first.recycle()
        // Environ VIDEO_FPS images par seconde, et pas plus de MAX_FRAMES.
        val fps = count * 1000.0 / duration
        val every = maxOf(Math.round(fps / VIDEO_FPS).toInt(), step(count), 1)
        val frameMs = (every * 1000.0 / fps).toInt()
        val (w, h) = scaled(vw, vh)
        // Décodage suivi, par paquets (une recherche par image serait dix fois plus lente), et
        // une seule fois : les images réduites sont gardées pour la 2e passe si elles tiennent.
        val batch = maxOf(1, (24 shl 20) / (vw * vh * 4))
        val keep = (w.toLong() * h * (count / every + 1)) <= CACHE_PIXELS
        val cached = ArrayList<IntArray>()
        return object : FrameSource {
            override val width = w
            override val height = h
            override fun close() = r.release()
            override fun forEach(frame: (IntArray, Int) -> Unit) {
                if (cached.isNotEmpty()) { for (px in cached) frame(px, frameMs); return }
                val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(small)
                val filter = Paint(Paint.FILTER_BITMAP_FLAG)
                var px = IntArray(w * h)
                var start = 0
                while (start < count) {
                    val n = minOf(batch, count - start)
                    val list = try { r.getFramesAtIndex(start, n) } catch (_: Exception) { emptyList() }
                    for ((k, b) in list.withIndex()) {
                        if ((start + k) % every == 0) {
                            c.drawBitmap(b, Rect(0, 0, b.width, b.height), Rect(0, 0, w, h), filter)
                            small.getPixels(px, 0, w, 0, 0, w, h)
                            frame(px, frameMs)
                            if (keep) { cached += px; px = IntArray(w * h) }
                        }
                        b.recycle()
                    }
                    start += n
                }
                small.recycle()
            }
        }
    }

    /** Au-delà (≈ 16 Mo), les images d'une vidéo sont décodées deux fois plutôt que gardées. */
    private const val CACHE_PIXELS = 4L shl 20
}

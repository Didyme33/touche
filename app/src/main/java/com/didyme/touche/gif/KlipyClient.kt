package com.didyme.touche.gif

import com.didyme.touche.L
import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.util.LruCache
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Klipy, vu du clavier : tout passe par l'app Touche GIF (fournisseur réservé aux apps signées
 * avec la même clé). Le clavier n'a pas le réseau ; il ne voit que des résultats et des flux.
 * Rien n'est gardé : vignettes en mémoire le temps du panneau, GIF envoyé effacé ensuite.
 */
object KlipyClient {
    const val AUTHORITY = "com.didyme.touchegif.klipy"
    const val PACKAGE = "com.didyme.touchegif"
    private val base = Uri.parse("content://$AUTHORITY")

    class Item(val id: String, val title: String, val thumb: String, val thumbW: Int, val thumbH: Int, val gif: String, val webp: String)
    class Page(val items: List<Item>, val hasNext: Boolean, val error: String? = null, val message: String? = null)

    enum class State { MISSING, NO_KEY, READY }

    private val io = Executors.newFixedThreadPool(4)
    private val pages = Executors.newSingleThreadExecutor()
    private val thumbs = LruCache<String, Drawable>(90)

    fun state(ctx: Context): State {
        if (ctx.packageManager.resolveContentProvider(AUTHORITY, 0) == null) return State.MISSING
        return try {
            if (ctx.contentResolver.call(base, "state", null, null)?.getBoolean("key") == true) State.READY else State.NO_KEY
        } catch (_: Exception) { State.MISSING }
    }

    /** [query] vide : les tendances. [done] est appelé sur le fil des pages. */
    fun page(ctx: Context, query: String, page: Int, done: (Page) -> Unit) {
        pages.execute {
            val r = try {
                val b = ctx.contentResolver.call(base, "page", query, Bundle().apply { putInt("page", page) }) ?: Bundle()
                read(b)
            } catch (e: Exception) { Page(emptyList(), false, "missing", L("Touche GIF ne répond pas", "Touche GIF is not responding")) }
            done(r)
        }
    }

    private fun read(b: Bundle): Page {
        b.getString("error")?.let { return Page(emptyList(), false, it, b.getString("message")) }
        val ids = b.getStringArray("ids") ?: return Page(emptyList(), false, "format", L("Réponse vide", "Empty answer"))
        val titles = b.getStringArray("titles")!!; val th = b.getStringArray("thumbs")!!
        val tw = b.getIntArray("thumbW")!!; val tH = b.getIntArray("thumbH")!!
        val gifs = b.getStringArray("gifs")!!; val webps = b.getStringArray("webps")!!
        return Page(ids.indices.map { Item(ids[it], titles[it], th[it], tw[it], tH[it], gifs[it], webps[it]) }, b.getBoolean("hasNext"))
    }

    private fun media(url: String) = base.buildUpon().appendPath("media").appendQueryParameter("u", url).build()

    /** La vignette animée, si elle est déjà là ; sinon elle se charge et [ready] est appelé. */
    fun thumbnail(ctx: Context, item: Item, sizePx: Int, ready: () -> Unit): Drawable? {
        thumbs.get(item.thumb)?.let { return it }
        io.execute {
            try {
                val bytes = ctx.contentResolver.openInputStream(media(item.thumb))!!.use { it.readBytes() }
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { dec, info, _ ->
                    val s = info.size
                    val k = sizePx.toFloat() / maxOf(s.width, s.height)
                    if (k < 1f) dec.setTargetSize(maxOf(1, (s.width * k).toInt()), maxOf(1, (s.height * k).toInt()))
                }
                thumbs.put(item.thumb, d)
                ready()
            } catch (_: Exception) {}
        }
        return null
    }

    fun clearThumbnails() = thumbs.evictAll()

    /**
     * Le GIF à envoyer, lu depuis Klipy dans un fichier du clavier le temps de l'envoi ([gif] :
     * GIF, sinon webp). Les envois précédents sont effacés : on n'en garde jamais de copie.
     */
    fun fetch(ctx: Context, item: Item, gif: Boolean, done: (File?) -> Unit) {
        io.execute {
            val dir = dir(ctx)
            dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.delete() }
            val url = if (gif || item.webp.isEmpty()) item.gif else item.webp
            val f = File(dir, "klipy-${item.id.filter { it.isLetterOrDigit() }}.${if (url == item.gif) "gif" else "webp"}")
            val ok = try {
                ctx.contentResolver.openInputStream(media(url))!!.use { input -> f.outputStream().use { input.copyTo(it, 1 shl 16) } }
                true
            } catch (_: Exception) { f.delete(); false }
            done(f.takeIf { ok })
        }
    }

    fun sent(ctx: Context) { io.execute { runCatching { ctx.contentResolver.call(base, "sent", null, null) } } }

    /** Efface tout envoi resté sur le téléphone (fermeture du panneau, démarrage). */
    fun purge(ctx: Context, all: Boolean) {
        io.execute { dir(ctx).listFiles()?.forEach { if (all || System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.delete() } }
    }

    fun dir(ctx: Context) = File(ctx.cacheDir, "klipy").apply { mkdirs() }

    /** Le temps que l'app qui reçoit lise le fichier ; ensuite il est effacé. */
    private const val KEEP_MS = 10 * 60_000L
}

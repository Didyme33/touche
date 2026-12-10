package com.didyme.touche.gif

import com.didyme.touche.emoji.Emojis
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Un GIF personnel : fichier dans l'espace privé du clavier, et les mots clés qui l'appellent. */
data class MyGif(
    val id: String,
    val ext: String,
    val mime: String,
    val keywords: List<String>,
    /** Proposé dans la barre de suggestions quand on tape un de ses mots clés. */
    val suggest: Boolean,
    val added: Long,
    val uses: Int = 0,
) {
    val fileName get() = "$id.$ext"
}

/**
 * « Mes GIF » : vos GIF, WebP animés et petites vidéos, rangés par mots clés, sans réseau.
 * Les fichiers et la liste (`gifs.tsv`) sont dans [dir], l'espace privé de l'app.
 */
class MyGifs(val dir: File) {
    private val index = File(dir, "gifs.tsv")
    private val items = ArrayList<MyGif>()

    init {
        dir.mkdirs()
        if (index.exists()) for (line in index.readLines()) {
            val f = line.split('\t')
            if (f.size < 7) continue
            items += MyGif(f[0], f[1], f[2], f[6].split('|').filter { it.isNotEmpty() }, f[3] == "1",
                f[4].toLongOrNull() ?: 0, f[5].toIntOrNull() ?: 0)
        }
    }

    @Synchronized fun all(): List<MyGif> = items.sortedByDescending { it.added }
    @Synchronized fun get(id: String) = items.firstOrNull { it.id == id }
    fun file(g: MyGif) = File(dir, g.fileName)

    /** Copie le fichier reçu (partage, sélecteur) dans l'espace privé ; null s'il est refusé. */
    @Synchronized
    fun add(input: InputStream, mime: String, keywords: List<String>, suggest: Boolean, now: Long): MyGif? {
        val id = UUID.randomUUID().toString().substring(0, 12)
        val tmp = File(dir, "$id.tmp")
        input.use { i -> tmp.outputStream().use { o -> if (i.copyTo(o) > MAX_BYTES) { tmp.delete(); return null } } }
        // Le type annoncé est parfois faux (un « .gif » du web qui est en fait un WebP) : on lit
        // le début du fichier.
        val head = ByteArray(16)
        val n = tmp.inputStream().use { it.read(head) }
        val real = sniff(head.copyOf(maxOf(n, 0))) ?: mime
        val ext = extOf(real) ?: run { tmp.delete(); return null }
        val g = MyGif(id, ext, real, clean(keywords), suggest, now)
        tmp.renameTo(File(dir, g.fileName))
        items += g
        save()
        return g
    }

    /**
     * La version GIF d'un WebP ou d'une vidéo, pour les apps qui n'animent que les vrais GIF.
     * Construite par `GifConvert`, en arrière-plan.
     */
    fun gifVersion(g: MyGif) = File(dir, g.id + GIF_VERSION)

    /** La version PNG d'un sticker, pour les apps qui refusent le WebP. */
    fun pngVersion(g: MyGif) = File(dir, g.id + PNG_VERSION)

    /** La version WhatsApp d'un sticker (512 × 512, assez légère pour être un vrai sticker). */
    fun waVersion(g: MyGif) = File(dir, g.id + WA_VERSION)

    /** Ce GIF gagne-t-il à être converti (animé, mais pas au format GIF) ? */
    fun needsGifVersion(g: MyGif) = g.mime == "image/webp" || g.mime == "video/mp4"

    /** Remplace l'image d'un sticker (mêmes mots clés, même place) ; ses versions sont refaites. */
    @Synchronized fun replaceImage(id: String, bytes: ByteArray): Boolean {
        val g = get(id) ?: return false
        val tmp = File(dir, "$id.tmp")
        tmp.writeBytes(bytes)
        pngVersion(g).delete(); gifVersion(g).delete(); waVersion(g).delete()
        return tmp.renameTo(file(g))
    }

    @Synchronized fun update(id: String, keywords: List<String>, suggest: Boolean) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items[i] = items[i].copy(keywords = clean(keywords), suggest = suggest)
        save()
    }

    @Synchronized fun used(id: String) {
        val i = items.indexOfFirst { it.id == id }
        if (i >= 0) { items[i] = items[i].copy(uses = items[i].uses + 1); save() }
    }

    @Synchronized fun delete(id: String) {
        val g = get(id) ?: return
        // L'original et ses versions (« id.v.gif », « id.p.png »).
        dir.listFiles { f -> f.name.startsWith(g.id + ".") }?.forEach { it.delete() }
        items.remove(g)
        save()
    }

    /** GIF dont un mot clé est [word] (sans accents ni majuscules), les plus utilisés d'abord. */
    @Synchronized fun matching(word: String, onlySuggested: Boolean = false): List<MyGif> {
        val w = Emojis.norm(word).trim()
        if (w.isEmpty()) return emptyList()
        return items.filter { g -> (!onlySuggested || g.suggest) && g.keywords.any { Emojis.norm(it) == w } }
            .sortedByDescending { it.uses }
    }

    /** GIF dont un mot clé commence par [query] (recherche dans le panneau). */
    @Synchronized fun search(query: String): List<MyGif> {
        val q = Emojis.norm(query).trim()
        if (q.isEmpty()) return all()
        return items.filter { g -> g.keywords.any { Emojis.norm(it).startsWith(q) } }.sortedByDescending { it.uses }
    }

    /** Mots clés, les plus fréquents d'abord. */
    @Synchronized fun keywords(): List<String> =
        items.flatMap { it.keywords }.groupingBy { it.lowercase() }.eachCount().entries
            .sortedByDescending { it.value }.map { it.key }

    private fun clean(k: List<String>) = k.map { it.trim().trimStart(':') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    private fun save() {
        val tmp = File(dir, "gifs.tsv.tmp")
        tmp.writeText(items.joinToString("") { g ->
            listOf(g.id, g.ext, g.mime, if (g.suggest) "1" else "0", g.added, g.uses,
                g.keywords.joinToString("|") { it.replace('\t', ' ').replace('|', ' ') }).joinToString("\t") + "\n"
        })
        tmp.renameTo(index)
    }

    companion object {
        const val MAX_BYTES = 15L * 1024 * 1024
        val MIMES = arrayOf("image/gif", "image/webp", "video/mp4", "image/png")
        const val GIF_VERSION = ".v.gif"
        const val PNG_VERSION = ".p.png"
        const val WA_VERSION = ".w.webp"
        /** Ce qu'on peut ranger dans Mes stickers. */
        val STICKER_MIMES = arrayOf("image/png", "image/webp")

        fun extOf(mime: String) = when (mime) {
            "image/gif" -> "gif"; "image/webp" -> "webp"; "video/mp4" -> "mp4"; "image/png" -> "png"; else -> null
        }

        /** Le type d'après les premiers octets du fichier, ou null s'il n'est pas reconnu. */
        fun sniff(h: ByteArray): String? {
            fun at(i: Int, s: String) = h.size >= i + s.length && String(h, i, s.length, Charsets.ISO_8859_1) == s
            return when {
                at(0, "GIF8") -> "image/gif"
                at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
                at(0, "\u0089PNG") -> "image/png"
                at(4, "ftyp") -> "video/mp4"
                else -> null
            }
        }
    }
}

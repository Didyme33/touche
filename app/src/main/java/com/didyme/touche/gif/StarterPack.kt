package com.didyme.touche.gif

import android.content.Context

/**
 * Le paquet de départ : 72 stickers faits à partir des emoji Noto (Apache 2.0), sans légende, rangés dans
 * `assets/stickers` avec leurs mots clés (`pack.tsv`). Chaque sticker est ajouté à Mes stickers
 * une seule fois ; ensuite ce sont des stickers comme les autres (supprimables, mots clés
 * modifiables). Une nouvelle version du paquet n'ajoute que les nouveaux.
 */
object StarterPack {
    private const val DIR = "stickers"
    /** Version du paquet déjà ajoutée (0 : jamais). */
    private const val PREF_DONE = "starter_pack"
    /** Pour chaque image du paquet, l'identifiant du sticker créé (« nom=id|… »). */
    private const val PREF_IDS = "starter_pack_ids"
    private const val VERSION = 3
    /** Les versions d'avant la 3 avaient une légende sous l'emoji : leurs images sont refaites. */
    private const val UNCAPTIONED = 3

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("touche", Context.MODE_PRIVATE)

    /**
     * Au premier lancement, ou quand le paquet a grandi : ajoute ceux qui n'ont jamais été
     * ajoutés (un sticker supprimé ne revient pas). À appeler hors du fil principal.
     */
    @Synchronized fun ensure(ctx: Context) {
        val done = prefs(ctx).getInt(PREF_DONE, 0)
        if (done >= VERSION) return
        if (done in 1 until UNCAPTIONED) redraw(ctx)
        add(ctx, onlyNew = true)
        prefs(ctx).edit().putInt(PREF_DONE, VERSION).apply()
    }

    /** Remet les stickers du paquet qui manquent ; rend le nombre remis. Hors du fil principal. */
    @Synchronized fun restore(ctx: Context): Int = add(ctx, onlyNew = false)

    /** Met les nouvelles images aux stickers du paquet encore là (mots clés gardés). */
    private fun redraw(ctx: Context) {
        val store = Media.stickers(ctx)
        for ((name, id) in ids(ctx)) {
            if (store.get(id) == null) continue
            val made = runCatching { ctx.assets.open("$DIR/$name").use { it.readBytes() } }.getOrNull()
                ?.let { StickerMaker.make(it) } ?: continue
            if (store.replaceImage(id, made)) Media.forget(id)
        }
    }

    private fun add(ctx: Context, onlyNew: Boolean): Int {
        val store = Media.stickers(ctx)
        val ids = ids(ctx)
        val lines = ctx.assets.open("$DIR/pack.tsv").bufferedReader().readLines().filter { '\t' in it }
        val now = System.currentTimeMillis()
        var n = 0
        lines.forEachIndexed { i, line ->
            val (name, words) = line.split('\t', limit = 2)
            if (onlyNew && name in ids) return@forEachIndexed
            if (ids[name]?.let { store.get(it) } != null) return@forEachIndexed
            val made = runCatching { ctx.assets.open("$DIR/$name").use { it.readBytes() } }.getOrNull()?.let { StickerMaker.make(it) }
                ?: return@forEachIndexed
            // Le premier du paquet en tête de liste (la liste est triée du plus récent au plus ancien).
            val g = store.add(made.inputStream(), "image/webp", words.split('|'), true, now - i) ?: return@forEachIndexed
            ids[name] = g.id; n++
        }
        prefs(ctx).edit().putString(PREF_IDS, ids.entries.joinToString("|") { "${it.key}=${it.value}" }).apply()
        return n
    }

    /** Combien de stickers du paquet ont été supprimés. */
    fun missing(ctx: Context): Int {
        val store = Media.stickers(ctx)
        val ids = ids(ctx)
        val names = runCatching { ctx.assets.list(DIR)?.filter { it.endsWith(".png") } }.getOrNull() ?: return 0
        return names.count { ids[it]?.let { id -> store.get(id) } == null }
    }

    private fun ids(ctx: Context): MutableMap<String, String> =
        (prefs(ctx).getString(PREF_IDS, "") ?: "").split('|').mapNotNull { e ->
            e.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toMap(HashMap())
}

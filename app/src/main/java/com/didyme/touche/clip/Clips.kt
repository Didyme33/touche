package com.didyme.touche.clip

/** Un texte copié, avec l'heure de la copie. Un texte épinglé n'expire jamais. */
data class Clip(val text: String, val time: Long, val pinned: Boolean = false)

/**
 * L'historique du presse-papiers : 30 textes au plus, effacés au bout d'une heure sauf s'ils sont
 * épinglés. Kotlin pur ; le chiffrement est fait par [SecureFile].
 */
class Clips(private val ttlMs: Long = 60 * 60 * 1000L, private val max: Int = 30) {
    private val items = ArrayList<Clip>()

    @Synchronized fun add(text: String, now: Long) {
        if (text.isBlank() || text.length > 20_000) return
        val old = items.firstOrNull { it.text == text }
        items.removeAll { it.text == text }
        items.add(0, Clip(text, now, old?.pinned ?: false))
        while (items.size > max) {
            val i = items.indexOfLast { !it.pinned }
            if (i < 0) break
            items.removeAt(i)
        }
    }

    /** Les textes encore valables, les plus récents d'abord (épinglés en tête). */
    @Synchronized fun list(now: Long): List<Clip> {
        items.removeAll { !it.pinned && now - it.time > ttlMs }
        return items.sortedWith(compareBy({ !it.pinned }, { -it.time }))
    }

    /** Le dernier texte copié s'il date de moins de [withinMs] (proposé dans la barre). */
    @Synchronized fun recent(now: Long, withinMs: Long): Clip? =
        items.firstOrNull()?.takeIf { now - it.time <= withinMs }

    @Synchronized fun togglePin(text: String) {
        val i = items.indexOfFirst { it.text == text }
        if (i >= 0) items[i] = items[i].copy(pinned = !items[i].pinned)
    }

    @Synchronized fun remove(text: String) { items.removeAll { it.text == text } }
    @Synchronized fun clear() { items.removeAll { !it.pinned } }

    /** Une ligne par texte : heure, épinglé (0/1), texte échappé. */
    @Synchronized fun serialize(): String = buildString {
        for (c in items) append(c.time).append('\t').append(if (c.pinned) 1 else 0).append('\t')
            .append(c.text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")).append('\n')
    }

    @Synchronized fun load(s: String) {
        items.clear()
        for (line in s.lineSequence()) {
            val f = line.split('\t', limit = 3)
            if (f.size < 3) continue
            val t = f[0].toLongOrNull() ?: continue
            items += Clip(unescape(f[2]), t, f[1] == "1")
        }
    }

    private fun unescape(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); else -> sb.append(s[i + 1]) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}

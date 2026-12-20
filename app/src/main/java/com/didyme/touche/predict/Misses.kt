package com.didyme.touche.predict

import com.didyme.touche.L
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Un raté noté dans le carnet : de quoi le rejouer dans les tests. */
data class Miss(
    val time: Long,
    val kind: Kind,
    /** Ce qui a été tapé (« cade␣au » pour une espace effacée). */
    val typed: String,
    /** Ce que le clavier a mis à la place (vide s'il n'a rien changé). */
    val proposed: String,
    /** Ce qui est resté au bout du compte (vide si inconnu). */
    val final: String,
    /** Les 2 mots d'avant. */
    val before: String,
    /** Les suggestions affichées à ce moment-là. */
    val bar: List<String>,
    /** Où le doigt a touché chaque lettre (voir [Misses.touches]) ; vide si non noté. */
    val touches: String = "",
    /** Ce que vous vouliez écrire, ajouté à la main dans le carnet. */
    val note: String = "",
) {
    enum class Kind(val code: String, private val fr: String, private val en: String) {
        UNDONE("annulée", "Correction annulée", "Correction undone"),
        RETYPED("retapé", "Mot retapé", "Word retyped"),
        SPACE("espace", "Espace effacée", "Space deleted"),
        FLAGGED("signalé", "Signalé", "Reported");

        val label: String get() = L(fr, en)
    }
}

/**
 * Le carnet des ratés : 300 au plus, 30 jours au plus. Kotlin pur ; le chiffrement et le
 * fichier sont à la charge de l'appelant (texte de [serialize]).
 */
class Misses {
    private val items = ArrayList<Miss>()   // du plus ancien au plus récent

    @Synchronized fun all(): List<Miss> = items.asReversed().toList()
    @Synchronized fun size() = items.size

    @Synchronized fun add(m: Miss) {
        prune(m.time)
        // L'heure sert d'identifiant : deux ratés dans la même milliseconde sont décalés.
        var t = m.time
        while (items.any { it.time == t }) t++
        items += if (t == m.time) m else m.copy(time = t)
        while (items.size > MAX) items.removeAt(0)
    }

    @Synchronized fun prune(now: Long) { items.removeAll { now - it.time > MAX_AGE_MS } }
    @Synchronized fun delete(time: Long) { items.removeAll { it.time == time } }
    @Synchronized fun setNote(time: Long, note: String) {
        val i = items.indexOfFirst { it.time == time }
        if (i >= 0) items[i] = items[i].copy(note = note.trim())
    }
    @Synchronized fun clear() = items.clear()

    @Synchronized fun serialize(): String = items.joinToString("") { m ->
        listOf(m.time.toString(), m.kind.code, m.typed, m.proposed, m.final, m.before,
            m.bar.joinToString("|") { it.replace('|', ' ') }, m.touches, m.note)
            .joinToString("\t") { clean(it) } + "\n"
    }

    /** Le fichier texte à partager : un raté par ligne, colonnes alignées. */
    @Synchronized fun export(version: String, now: Long): String {
        val day = SimpleDateFormat("dd/MM/yyyy", Locale.FRANCE)
        val at = SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE)
        val rows = items.asReversed().map { m ->
            listOf(m.kind.code, at.format(Date(m.time)), m.typed, m.proposed.ifEmpty { "–" },
                m.final.ifEmpty { "–" }, m.before.ifEmpty { "(début)" }, m.bar.joinToString(" · ").ifEmpty { "–" })
        }
        val head = listOf("genre", "heure", "tapé", "proposé", "final", "avant", "barre")
        val w = IntArray(head.size) { c -> (rows.map { it[c].length } + head[c].length).max() }
        fun line(r: List<String>) = r.mapIndexed { c, s -> if (c == r.lastIndex) s else s.padEnd(w[c]) }.joinToString(" | ")
        val sb = StringBuilder()
        sb.append("# Touche $version — carnet des ratés — exporté le ${day.format(Date(now))} — ${items.size} raté${if (items.size > 1) "s" else ""}\n")
        sb.append("# frappe : écart du doigt au centre de la touche (en touches) ; ≈x : plus près de la touche x\n")
        sb.append("# ").append(line(head)).append('\n')
        items.asReversed().forEachIndexed { i, m ->
            sb.append("  ").append(line(rows[i])).append('\n')
            if (m.note.isNotEmpty()) sb.append("      voulu : ").append(m.note).append('\n')
            if (m.touches.isNotEmpty()) sb.append("      frappe : ").append(m.touches).append('\n')
        }
        return sb.toString()
    }

    companion object {
        const val MAX = 300
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ')

        fun parse(text: String): Misses {
            val m = Misses()
            for (line in text.split('\n')) {
                val f = line.split('\t')
                if (f.size < 9) continue
                val kind = Miss.Kind.entries.firstOrNull { it.code == f[1] } ?: continue
                m.items += Miss(f[0].toLongOrNull() ?: continue, kind, f[2], f[3], f[4], f[5],
                    f[6].split('|').filter { it.isNotEmpty() }, f[7], f[8])
            }
            m.items.sortBy { it.time }
            return m
        }

        /** Les 2 derniers mots d'un texte (ce qui précède le mot en cause). */
        fun lastWords(text: String, n: Int = 2): String {
            val line = text.substringAfterLast('\n')
            return line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.takeLast(n).joinToString(" ")
        }

        /**
         * Où le doigt a touché chaque lettre : « c(+0.1,-0.3) », écart au centre de la touche en
         * largeurs (x) et en hauteurs de rangée (y) ; « ≈v » si le doigt était plus près d'une
         * autre touche ; « c(?) » si l'endroit est inconnu (lettre d'un mot repris).
         */
        fun touches(t: Typed, p: Proximity?): String {
            if (p == null || t.isEmpty()) return ""
            return (0 until t.length).joinToString(" ") { i -> touch(t[i], t.x(i), t.y(i), p) }
        }

        fun touch(ch: Char, x: Float, y: Float, p: Proximity): String {
            val c = ch.lowercaseChar()
            val k = p.index(c)
            if (k < 0 || x.isNaN() || y.isNaN()) return "$ch(?)"
            val dx = (x - p.xs[k]) / p.keyWidth
            val dy = (y - p.ys[k]) / p.rowHeight
            val near = nearest(x, y, p)
            val alt = if (near != null && near != c) "≈$near" else ""
            return "$ch(${fmt(dx)},${fmt(dy)})$alt"
        }

        /** L'espace : la lettre la plus proche du doigt, et l'écart à son centre. */
        fun spaceTouch(x: Float, y: Float, p: Proximity?): String {
            if (p == null || x.isNaN() || y.isNaN()) return ""
            val c = nearest(x, y, p) ?: return ""
            val k = p.index(c)
            return "␣ près de $c(${fmt((x - p.xs[k]) / p.keyWidth)},${fmt((y - p.ys[k]) / p.rowHeight)})"
        }

        private fun nearest(x: Float, y: Float, p: Proximity): Char? {
            var best = -1; var bd = Float.MAX_VALUE
            for (i in p.chars.indices) {
                val dx = (x - p.xs[i]) / p.keyWidth
                val dy = (y - p.ys[i]) / p.rowHeight
                val d = dx * dx + dy * dy
                if (d < bd) { bd = d; best = i }
            }
            return if (best < 0) null else p.chars[best]
        }

        private fun fmt(v: Float): String {
            val r = Math.round(v * 10) / 10f
            val s = String.format(Locale.ROOT, "%.1f", abs(r))
            return if (r < 0) "-$s" else "+$s"
        }
    }
}

package com.didyme.touche.keyboard

/** Ce que fait une touche. Seules les touches [CHAR] écrivent leur texte. */
enum class KeyType { CHAR, SHIFT, DELETE, ENTER, SPACE, SYMBOLS, SYMBOLS2, LETTERS, SETTINGS, EMOJI }

/**
 * Une touche telle que décrite dans un fichier d'agencement.
 *
 * @param text texte écrit (touches [KeyType.CHAR]) ; vide sinon.
 * @param hint caractère affiché en petit en haut à droite, premier de la liste d'appui long.
 * @param popups variantes proposées à l'appui long, indice compris.
 */
data class KeySpec(
    val type: KeyType,
    val text: String = "",
    val weight: Float = 1f,
    val hint: String? = null,
    val popups: List<PopupItem> = emptyList(),
)

/** Un choix dans la liste d'appui long : un texte, ou une action (réglages). */
data class PopupItem(val type: KeyType, val text: String = "")

data class LayoutSpec(
    /** Nom affiché sur la barre d'espace. */
    val name: String,
    val rows: List<List<KeySpec>>,
) {
    /** Largeur de la rangée la plus large, en unités de touche. */
    val units: Float get() = rows.maxOf { row -> row.sumOf { it.weight.toDouble() }.toFloat() }
}

/**
 * Lit les agencements et les listes d'appui long, décrits en texte simple
 * (voir `assets/layouts/azerty.txt`). Changer d'agencement = ajouter un fichier, pas du code.
 */
object LayoutParser {

    private val RESERVED = mapOf(
        "SHIFT" to KeyType.SHIFT,
        "DELETE" to KeyType.DELETE,
        "ENTER" to KeyType.ENTER,
        "SPACE" to KeyType.SPACE,
        "SYMBOLS" to KeyType.SYMBOLS,
        "SYMBOLS2" to KeyType.SYMBOLS2,
        "LETTERS" to KeyType.LETTERS,
        "SETTINGS" to KeyType.SETTINGS,
        "EMOJI" to KeyType.EMOJI,
    )

    /** « name = Français » : une ligne d'en-tête (une rangée peut contenir une touche « = »). */
    private val HEADER = Regex("^[a-z]+ = .*")

    /** Indice et variantes, par texte de touche. */
    data class Popup(val hint: String?, val items: List<PopupItem>)

    /** Nom du fichier de variantes demandé par l'agencement (`popups = fr`), ou null. */
    fun popupsName(source: String): String? = header(source)["popups"]

    fun parseLayout(source: String, popups: Map<String, Popup> = emptyMap()): LayoutSpec {
        val head = header(source)
        val rows = lines(source)
            .filter { !HEADER.matches(it) }
            .map { line -> line.split(' ').filter { it.isNotEmpty() }.map { key(it, popups) } }
        require(rows.isNotEmpty()) { "Agencement vide" }
        return LayoutSpec(name = head["name"] ?: "", rows = rows)
    }

    fun parsePopups(source: String): Map<String, Popup> {
        val out = LinkedHashMap<String, Popup>()
        for (line in lines(source)) {
            val bar = line.indexOf(" |").takeIf { it >= 0 } ?: continue
            val left = line.substring(0, bar).split(' ').filter { it.isNotEmpty() }
            val right = line.substring(bar + 2).split(' ').filter { it.isNotEmpty() }
            val key = left.firstOrNull() ?: continue
            val hint = left.getOrNull(1)
            val items = buildList {
                if (hint != null) add(PopupItem(KeyType.CHAR, hint))
                right.forEach { add(item(it)) }
            }
            out[key] = Popup(hint, items)
        }
        return out
    }

    private fun item(token: String): PopupItem {
        val type = RESERVED[token]
        return if (type != null) PopupItem(type) else PopupItem(KeyType.CHAR, token)
    }

    private fun key(token: String, popups: Map<String, Popup>): KeySpec {
        // « NOM:1.5 » : la largeur. Un « : » seul (ou « :: ») reste un caractère.
        var name = token
        var weight = 1f
        val colon = token.lastIndexOf(':')
        if (colon > 0 && colon < token.length - 1) {
            token.substring(colon + 1).toFloatOrNull()?.let {
                name = token.substring(0, colon)
                weight = it
            }
        }
        val type = RESERVED[name]
        if (type != null) return KeySpec(type, weight = weight)
        val p = popups[name]
        return KeySpec(KeyType.CHAR, text = name, weight = weight, hint = p?.hint, popups = p?.items ?: emptyList())
    }

    private fun header(source: String): Map<String, String> =
        lines(source).filter { HEADER.matches(it) }.associate {
            val i = it.indexOf(" = ")
            it.substring(0, i).trim() to it.substring(i + 3).trim()
        }

    private fun lines(source: String): List<String> =
        source.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
}

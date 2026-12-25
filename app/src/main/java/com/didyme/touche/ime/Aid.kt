package com.didyme.touche.ime

import android.graphics.Path
import com.didyme.touche.L

/**
 * L'Aide IA part du texte, pas de l'outil : quel texte prendre, quoi en proposer, et comment comprendre
 * une demande libre. Kotlin pur (les tracés mis à part) ; l'écran est [AidPanel], le reste dans ToucheService.
 */
object Aid {
    /** Au-delà, un texte copié n'est plus proposé d'office : il reste à un toucher. */
    const val FRESH_COPY_MS = 10 * 60_000L

    /** Le texte traité. [own] : il est dans le champ, la réponse peut le remplacer. */
    enum class Source {
        SELECTION, FIELD, COPY, NONE;

        val own get() = this == SELECTION || this == FIELD
        val label get() = when (this) {
            SELECTION -> L("Texte sélectionné", "Selected text")
            FIELD -> L("Votre message", "Your message")
            COPY -> L("Texte copié", "Copied text")
            NONE -> L("Aucun texte", "No text")
        }
        /** Dans le bandeau, à côté de la croix qui s'en passe. */
        val about get() = when (this) {
            SELECTION -> L("Sur le texte sélectionné", "About the selected text")
            FIELD -> L("Sur votre message", "About your message")
            COPY -> L("Sur le texte copié", "About the copied text")
            NONE -> ""
        }
        /** Le nom donné à Gemma, en français comme ses consignes. */
        val prompt get() = when (this) { SELECTION -> "la sélection"; FIELD -> "le message en cours"; COPY -> "la dernière copie"; NONE -> "" }
    }

    /** Le texte pris d'office parmi [texts] ; [copyAge] : l'âge de la copie, en millisecondes. */
    fun source(texts: Set<Source>, copyAge: Long): Source = when {
        Source.SELECTION in texts -> Source.SELECTION
        Source.FIELD in texts -> Source.FIELD
        Source.COPY in texts && copyAge in 0..FRESH_COPY_MS -> Source.COPY
        else -> Source.NONE
    }

    enum class Action(val icon: Path) {
        FIX(Icons.done), PRO(Icons.briefcase), SHORT(Icons.shorter), WARM(Icons.heart), TRANSLATE(Icons.translate), SUM(Icons.lines),
        EXPLAIN(Icons.bulb), REPLY(Icons.reply);

        /** [to] : la langue d'arrivée, pour la traduction. */
        fun label(to: String) = when (this) {
            FIX -> L("Corriger les fautes", "Fix mistakes")
            PRO -> L("Plus professionnel", "More formal")
            SHORT -> L("Plus court", "Shorter")
            WARM -> L("Plus chaleureux", "Warmer")
            TRANSLATE -> L("Traduire en ${to.lowercase()}", "Translate into $to")
            SUM -> L("Résumer", "Summarize")
            EXPLAIN -> L("Expliquer simplement", "Explain simply")
            REPLY -> L("Préparer une réponse", "Draft a reply")
        }
    }

    fun actions(s: Source): List<Action> = when {
        s.own -> listOf(Action.FIX, Action.PRO, Action.SHORT, Action.WARM, Action.TRANSLATE, Action.SUM)
        s == Source.COPY -> listOf(Action.TRANSLATE, Action.SUM, Action.EXPLAIN, Action.REPLY)
        else -> emptyList()
    }

    /** La consigne de réécriture de son propre texte ; en français, comme toutes celles de Gemma. */
    fun rewriting(a: Action): String = when (a) {
        Action.FIX -> "Corrige l'orthographe, la grammaire, les accents et la ponctuation, sans changer les mots, le ton ni le sens."
        Action.PRO -> "Réécris ce message dans un registre professionnel et courtois, clair et concis."
        Action.SHORT -> "Raccourcis ce message en gardant l'essentiel et le ton."
        Action.WARM -> "Réécris ce message sur un ton chaleureux et amical, naturel."
        else -> "Résume ce texte en quelques phrases."
    }

    /** La question posée sur un texte copié : la réponse est dans la langue de l'interface, sauf pour une réponse à envoyer. */
    fun question(a: Action): String = when (a) {
        Action.EXPLAIN -> L("Explique ce texte en français, avec des mots simples, à quelqu'un qui ne connaît pas le sujet.",
            "Explain this text in English, in simple words, to someone who doesn't know the subject.")
        Action.REPLY -> L("Écris la réponse que je pourrais envoyer à ce message, courte et naturelle, dans la même langue que lui. Donne seulement cette réponse.",
            "Write the reply I could send to this message, short and natural, in the same language as the message. Give only that reply.")
        else -> L("Résume ce texte en français, en quelques phrases.", "Summarize this text in English, in a few sentences.")
    }

    /** « Pas tout à fait ça ? » : retoucher la réponse affichée. */
    enum class Retouch { AGAIN, SHORTER, SIMPLER;
        val label get() = when (this) {
            AGAIN -> L("Autre version", "Another version")
            SHORTER -> L("Plus court", "Shorter")
            SIMPLER -> L("Plus simple", "Simpler")
        }
        /** Dans un échange : la demande de suite. */
        val followUp get() = when (this) {
            AGAIN -> L("Propose une autre réponse, nettement différente.", "Give another answer, clearly different.")
            SHORTER -> L("Redonne ta dernière réponse en plus court.", "Give your last answer again, shorter.")
            SIMPLER -> L("Redonne ta dernière réponse avec des mots plus simples.", "Give your last answer again, in simpler words.")
        }
        /** Sur un texte réécrit : la consigne. */
        val rewriting get() = if (this == SHORTER) Aid.rewriting(Action.SHORT) else "Réécris ce texte avec des mots plus simples et des phrases plus courtes, sans changer le sens."
    }

    /** Sans texte : trois débuts de demande, à finir. */
    enum class Start(val icon: Path) { WRITE(Icons.pen), IDEAS(Icons.bulb), WORD(Icons.book);
        val label get() = when (this) {
            WRITE -> L("Écrire un message", "Write a message")
            IDEAS -> L("Trouver des idées", "Find ideas")
            WORD -> L("Expliquer un mot", "Explain a word")
        }
        val example get() = when (this) {
            WRITE -> L("« Pour décaler un rendez-vous à vendredi »", "“To move an appointment to Friday”")
            IDEAS -> L("« Un dessert rapide pour quatre »", "“A quick dessert for four”")
            WORD -> L("« Que veut dire procrastiner ? »", "“What does procrastinate mean?”")
        }
        val begin get() = when (this) {
            WRITE -> L("Écris un message pour ", "Write a message to ")
            IDEAS -> L("Donne-moi des idées pour ", "Give me ideas for ")
            WORD -> L("Que veut dire ", "What is the meaning of ")
        }
    }

    /**
     * De quelle langue ([from], null : inconnue) vers laquelle traduire. Ce qui est déjà dans la langue de l'interface part vers
     * l'autre langue de l'app ([kept]), l'anglais sinon ; le reste y revient.
     */
    fun languages(french: Boolean, from: String?, kept: String?): Pair<String?, String> {
        val home = if (french) "fr" else "en"
        if (from != home) return from to home
        return home to if (french) kept?.takeIf { it != "fr" } ?: "en" else "fr"
    }

    /**
     * Une demande libre sur son propre texte : une question (« est-ce poli ? ») attend une réponse, le reste
     * (« en anglais », « peux-tu ajouter merci ? ») réécrit le texte.
     */
    fun isQuestion(request: String): Boolean {
        val t = request.trim().lowercase().replace('’', '\'')
        if (ORDER.containsMatchIn(t)) return false
        return t.endsWith("?") || ASKS.containsMatchIn(t)
    }

    /** La demande cite une langue (« plus poli, en anglais ») : le texte n'est alors pas tenu à la sienne. */
    fun namesLanguage(request: String) = NAMED.containsMatchIn(request.lowercase())

    /** La demande n'est qu'une traduction (« en anglais », « traduis-le en espagnol », « into French ») : vers quelle langue. */
    fun translationTo(request: String): String? {
        val m = ONLY.matchEntire(request.lowercase().replace('’', '\'').trim(' ', '.', '!')) ?: return null
        return NAMES.entries.first { m.groupValues[1] in it.value }.key
    }

    private val NAMES = mapOf("fr" to listOf("français", "francais", "french"), "en" to listOf("anglais", "english"), "es" to listOf("espagnol", "spanish"),
        "de" to listOf("allemand", "german"), "it" to listOf("italien", "italian"), "pt" to listOf("portugais", "portuguese"),
        "nl" to listOf("néerlandais", "dutch"), "pl" to listOf("polonais", "polish"), "cs" to listOf("tchèque", "czech"), "uk" to listOf("ukrainien", "ukrainian"),
        "ru" to listOf("russe", "russian"), "sk" to listOf("slovaque", "slovak"), "zh" to listOf("chinois", "chinese"))
    private val ANY = NAMES.values.flatten().joinToString("|")
    private val NAMED = Regex("(?<!\\p{L})($ANY|tradui\\p{L}*|translat\\p{L}*)(?!\\p{L})")
    private val ONLY = Regex("(?:(?:tradui[st]|traduire|translate)(?:[- ](?:le|la|les|ça|ce texte|ce message|it|this|this text|this message))? )?(?:en|vers l'|vers le |into|in|to) ?($ANY)")

    private val ORDER = Regex("^(est-ce que )?(tu peux|peux-tu|tu pourrais|pourrais-tu|vous pouvez|pouvez-vous|pourriez-vous|can you|could you|would you|will you)\\b")
    private val ASKS = Regex("^(est-ce|est-il|est-elle|y a-t-il|qu'est|que (veut|signifie|penses|pensez|faut)|quoi |quels? |quelles? |pourquoi|comment |combien|où |is (it|this|my) |are |does |did |what|why|how |which |where )")
}

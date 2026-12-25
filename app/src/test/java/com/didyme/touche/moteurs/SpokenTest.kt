package com.didyme.touche.moteurs

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Les entrées sont des transcriptions réelles de Parakeet et de Kroko (voix de synthèse, 25/12/2026). */
class SpokenTest {
    private fun check(vararg cases: Pair<String, String>) = cases.forEach { (raw, wanted) -> assertEquals(wanted, Spoken.punctuate(raw, "fr")) }

    @Test fun comma() = check(
        "Bonjour Paul Virgule, je serai en retard." to "Bonjour Paul, je serai en retard.",
        "Bonjour Paul, virgule, je serai en retard. Point." to "Bonjour Paul, je serai en retard.",
        "J'ai acheté des pommes virgules, des poires et des bananes." to "J'ai acheté des pommes, des poires et des bananes.",
        "Merci beaucoup, virgule. A demain." to "Merci beaucoup, a demain.",
        "Bonjour virgule Paul est là." to "Bonjour, Paul est là.",
        "Bonjour Paul virgule." to "Bonjour Paul,",
        "Virgule et ensuite on ira au cinéma." to ", et ensuite on ira au cinéma.",
    )

    @Test fun fullStop() = check(
        "Bonjour, Paul virgule, je serai en retard point." to "Bonjour, Paul, je serai en retard.",
        "Je pars demain point, je reviens lundi point." to "Je pars demain. Je reviens lundi.",
        "Je pars demain point je reviens lundi point" to "Je pars demain. Je reviens lundi.",
        "Point." to ".",
        "Point. Tu viens ce soir." to ". Tu viens ce soir.",
        "Point tu viens ce soir" to ". Tu viens ce soir",
        "Je ne viens pas point." to "Je ne viens pas.",
        "C'est tout point." to "C'est tout.",
        "C'est bon virgule on y va." to "C'est bon, on y va.",
    )

    @Test fun otherSigns() = check(
        "Tu viens ce soir, point d'interrogation." to "Tu viens ce soir ?",
        "Tu viens ce soir point d’interrogation" to "Tu viens ce soir ?",
        "C'est génial point d'exclamation!" to "C'est génial !",
        "Salut, virgule, ça va. Point d'interrogation. Moi, oui, point d'exclamation." to "Salut, ça va ? Moi, oui !",
        "Il pleut point, virgule je reste à la maison point." to "Il pleut ; je reste à la maison.",
        "Il pleut point virgule. Je reste à la maison point." to "Il pleut ; je reste à la maison.",
        "Je ne sais pas, point de suspension." to "Je ne sais pas…",
        "Merci beaucoup virgule à demain point, à la ligne bonne soirée." to "Merci beaucoup, à demain.\nBonne soirée.",
        "À la ligne." to "\n",
        "Il a dit<unk> Ouvrez les guillemets, je viendrai fermer les guillemets.<unk>" to "Il a dit « je viendrai ».",
        "Le prix ouvrez la parenthèse sans les taxes fermées la parenthèse est de 20 euros." to "Le prix (sans les taxes) est de 20 euros.",
    )

    @Test fun wordsStayWords() {
        for (t in listOf(
            "Il manque une virgule dans cette phrase.", "Il faut remplacer la virgule par un point.", "On va faire le point sur le projet demain.",
            "De mon point de vue, c'est une bonne idée.", "Il fait 3,5 degrés.", "Il fait trois virgule cinq degrés", "À quel point tu es fatigué ce soir?",
            "Il y a deux points importants à retenir.", "Le train est sur le point de partir.", "Il a posé un point d'interrogation à la fin.",
            "Elle est arrivée à Point nommé.", "Nous avons marqué dix points.", "Ce n'est pas encore au point.", "Dernier point, on part à huit heures.",
            "Il est mal en point.", "Troisième point, le budget.", "On va à la pêche à la ligne.", "Passe à la ligne suivante.", "J'ai pensé à la ligne de métro.",
            "N'oublie pas de fermer la parenthèse.", "Point important, on part à huit heures.", "Un steak à point.", "Trop de virgules dans ce texte.",
            "Je ne mens point.", "Il a étudié à West Point.", "Il m'énerve au plus haut point.", "Tu es parfaite en tout point.", "Ils perdent d'un point, c'est dommage.",
            "C'est non, point barre.", "Un bon point, tu as raison.", "Bon point, tu as raison.", "Ton seul bon point c'est ça.", "Un tout petit point, trop petit.", "Au rond point!", "Il manque 1 point.", "À point?", "Jusqu'au moindre point.",
        )) assertEquals(t, Spoken.punctuate(t, "fr"))
        assertEquals("Una virgule.", Spoken.punctuate("Una virgule.", "it"))
    }

    @Test fun liveWaitsForTheFirstSign() {
        assertEquals("Virgule et ensuite", Spoken.punctuate("Virgule et ensuite", "fr", live = true))
        assertEquals("Bonjour, je", Spoken.punctuate("Bonjour virgule je", "fr", live = true))
    }

    @Test fun joinsTheSentenceBefore() {
        assertEquals(1 to ", je serai", Spoken.join("Bonjour Paul.", ", je serai", true, "fr"))
        assertEquals(0 to ", je serai", Spoken.join("Bonjour Paul", ", je serai", false, "fr"))
        assertEquals(1 to " ?", Spoken.join("Tu viens ce soir.", " ?", true, "fr"))
        assertEquals(1 to ".", Spoken.join("À demain.", ".", true, "fr"))
        assertEquals(0 to " je serai en retard.", Spoken.join("Bonjour Paul,", "Je serai en retard.", false, "fr"))
        assertEquals(0 to " Marie arrive.", Spoken.join("Bonjour Paul,", "Marie arrive.", false, "fr"))
        assertEquals(0 to " Je pars.", Spoken.join("À demain.", "Je pars.", true, "fr"))
        assertEquals(0 to "\n", Spoken.join("À demain.", "\n", true, "fr"))
        assertEquals(0 to "Bonsoir", Spoken.join("À demain.\n", "Bonsoir", true, "fr"))
        assertEquals(0 to "Bonsoir", Spoken.join("", "Bonsoir", false, "fr"))
    }

    /** Mesure (TOUCHE_DICTEES = dossier de fichiers « nom<tab>texte ») : écrit ce que donne chaque transcription. */
    @Test fun measure() {
        val dir = System.getenv("TOUCHE_DICTEES")?.let(::File) ?: return
        File(dir, "rapport").writeText(dir.listFiles()!!.filter { it.name.endsWith(".tsv") }.sorted().flatMap { it.readLines() }
            .map { it.substringAfter('\t') to Spoken.punctuate(it.substringAfter('\t'), "fr") }.filter { it.first.trim() != it.second }.joinToString("\n") { "${it.first}\n  → ${it.second.replace("\n", "⏎")}" })
    }
}

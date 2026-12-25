package com.didyme.touche.predict

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Reconnaître un texte déjà français, sur les vrais dictionnaires : le français connaît beaucoup de mots anglais. */
class LooksFrenchTest {
    private fun dict(lang: String) = RandomAccessFile(File("src/main/assets/dict/$lang.dict"), "r").let { Dictionary(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()), lang) }
    private val fr = dict("fr")
    private val en = dict("en")

    @Test fun otherLanguagesAreNotFrench() {
        for (t in listOf("The meeting is pushed back to Thursday.", "Dogs are welcome on the terrace.", "Fresh from the oven", "Open every day except Monday, until we sell out.",
            "Nos vemos mañana a las siete delante de la estación, no te olvides de las llaves.", "Domani mattina porto le chiavi, aspettami davanti alla stazione."))
            assertFalse(t, looksFrench(t, fr, en))
    }

    @Test fun frenchIsFrench() {
        for (t in listOf("On se voit demain à midi.", "Le parking est fermé le week-end.", "Ok pour le brunch de dimanche", "Merci !", "Tu peux passer prendre Giancarlo et Ficella à la gare vers dix-huit heures ?", "Coucou, t'es où ? j'arrive dans cinq min"))
            assertTrue(t, looksFrench(t, fr, en))
    }

    /** Mesure sur des phrases de référence (TOUCHE_PHRASES = dossier de <langue>.txt). */
    @Test fun measure() {
        val dir = System.getenv("TOUCHE_PHRASES")?.let(::File) ?: return
        File(dir, "rapport").writeText(dir.listFiles()!!.filter { it.name.endsWith(".txt") }.sorted().joinToString("\n") { f ->
            val l = f.readLines().filter { it.isNotBlank() }
            fun short(s: String) = s.split(' ').take(4).joinToString(" ")
            "${f.name} n=${l.size} dites françaises : avant ${l.count { looksFrench(it, fr, null) }}, après ${l.count { looksFrench(it, fr, en) }} ; quatre mots : avant ${l.count { looksFrench(short(it), fr, null) }}, après ${l.count { looksFrench(short(it), fr, en) }}"
        })
    }
}

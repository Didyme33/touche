package com.didyme.touche.media

import com.didyme.touche.clip.Clips
import com.didyme.touche.emoji.Emojis
import com.didyme.touche.gif.MyGifs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MediaTest {
    private val emojis = Emojis(File("src/main/assets/emoji/emoji.tsv").readText())
    private fun cp(c: Int) = String(Character.toChars(c))

    @Test fun emojiData() {
        assertTrue(emojis.all.size > 1800)
        assertEquals(9, emojis.all.map { it.group }.distinct().size)
        assertTrue(emojis.find(cp(0x1F44D))!!.variants.size == 5)   // pouce levé : 5 couleurs de peau
    }

    @Test fun skinTones() {
        val thumb = cp(0x1F44D)
        val tones = emojis.tones(thumb)
        assertEquals((0x1F3FB..0x1F3FF).map { thumb + cp(it) }, tones)
        assertEquals(thumb, emojis.baseOf(tones[2]))
        assertEquals(thumb, emojis.baseOf(thumb))
        // Deux personnes : 25 combinaisons, on propose les 5 d'une seule couleur.
        val couple = emojis.all.first { it.name == "deux personnes se tenant la main" }
        assertEquals(25, couple.variants.size)
        val ct = emojis.tones(couple.text)
        assertEquals(5, ct.size)
        assertTrue(ct.all { v -> v.codePoints().filter { it in 0x1F3FB..0x1F3FF }.distinct().count() == 1L })
        assertTrue(ct.all { emojis.baseOf(it) == couple.text })
        // Sans variantes : rien à proposer.
        assertTrue(emojis.tones(cp(0x1F600)).isEmpty())
        assertTrue(emojis.all.count { emojis.tones(it.text).isNotEmpty() } > 300)
    }

    @Test fun searchInFrench() {
        fun top(q: String) = emojis.search(q, 8).map { it.text }
        assertTrue(top("merci").toString(), cp(0x1F64F) in top("merci"))       // mains en prière
        assertTrue(top("coeur rouge").toString(), top("coeur rouge").first().startsWith(cp(0x2764)))
        assertTrue(top("chat").toString(), cp(0x1F431) in top("chat") || cp(0x1F63A) in top("chat"))
        assertTrue(top("mdr").toString(), cp(0x1F602) in top("mdr"))           // visage riant aux larmes
        assertTrue(top("pizza").toString(), cp(0x1F355) in top("pizza"))
        assertTrue(top("fete").toString(), top("fete").isNotEmpty())           // sans accent
    }

    @Test fun clipsExpireUnlessPinned() {
        val c = Clips(ttlMs = 1000)
        c.add("code 1234", 0)
        c.add("adresse", 10)
        c.togglePin("adresse")
        assertEquals(listOf("adresse", "code 1234"), c.list(500).map { it.text })
        assertEquals(listOf("adresse"), c.list(5000).map { it.text })
        val back = Clips(ttlMs = 1000).apply { load(c.serialize()) }
        assertTrue(back.list(5000).single().pinned)
        c.add("multi\nligne\tavec tab", 6000)
        assertTrue(Clips().apply { load(c.serialize()) }.list(6000).any { it.text == "multi\nligne\tavec tab" })
    }

    @Test fun gifKeywords() {
        val dir = Files.createTempDirectory("gifs").toFile()
        val g = MyGifs(dir)
        val a = g.add("GIF89a".byteInputStream(), "image/gif", listOf("Bravo", " génial ", ":champion"), true, 1)!!
        g.add("GIF89a".byteInputStream(), "image/gif", listOf("café"), false, 2)
        assertEquals(a.id, g.matching("bravo").single().id)
        assertEquals(a.id, g.matching("GENIAL").single().id)             // sans accents ni majuscules
        assertEquals(a.id, g.matching("champion").single().id)           // « : » retiré
        assertTrue(g.matching("cafe", onlySuggested = true).isEmpty())   // pas proposé en écrivant
        assertEquals(1, g.matching("cafe").size)
        assertEquals(2, MyGifs(dir).all().size)                          // relu depuis le disque
        g.delete(a.id)
        assertTrue(MyGifs(dir).matching("bravo").isEmpty())
        assertTrue(g.add("x".byteInputStream(), "text/plain", listOf("x"), true, 3) == null)
    }
}

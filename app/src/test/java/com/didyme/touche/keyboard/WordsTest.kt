package com.didyme.touche.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    @Test fun words() {
        val t = "On se voit aujourd'hui, à 20h  "
        assertEquals(5, Words.charsForWords(t, 1))           // « 20h  »
        assertEquals(7, Words.charsForWords(t, 2))           // « à 20h  »
        assertEquals(9, Words.charsForWords(t, 3))           // « , à 20h  »
        assertEquals(20, Words.charsForWords(t, 4))          // « aujourd'hui, à 20h  »
        assertEquals(t.length, Words.charsForWords(t, 99))
        assertEquals(0, Words.charsForWords("", 1))
    }
}

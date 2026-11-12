package com.didyme.touche.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test
import com.didyme.touche.keyboard.Shift.State.*

class ShiftTest {
    @Test fun tapGivesOneCapital() {
        val s = Shift()
        s.down(0); s.up()
        assertEquals(ONCE, s.state)
        s.typed()
        assertEquals(OFF, s.state)
    }

    @Test fun doubleTapLocks() {
        val s = Shift()
        s.down(0); s.up(); s.down(200); s.up()
        assertEquals(LOCKED, s.state)
        s.typed(); s.typed()
        assertEquals(LOCKED, s.state)
        s.down(5000); s.up()
        assertEquals(OFF, s.state)
    }

    @Test fun slowSecondTapCancels() {
        val s = Shift()
        s.down(0); s.up(); s.down(900); s.up()
        assertEquals(OFF, s.state)
    }

    @Test fun heldShiftWorksAsChord() {
        val s = Shift()
        s.down(0)
        s.typed(); s.typed()
        assertEquals(ONCE, s.state)   // tenu : toujours en majuscules
        s.up()
        assertEquals(OFF, s.state)
    }

    @Test fun autoCapsAndCancel() {
        val s = Shift()
        s.autoCaps(true)
        assertEquals(ONCE, s.state)
        s.down(0); s.up()             // l'utilisateur refuse la majuscule auto
        assertEquals(OFF, s.state)
        s.autoCaps(true); s.typed()
        assertEquals(OFF, s.state)
        s.down(0); s.up()
        s.autoCaps(false)             // une majuscule demandée à la main survit
        assertEquals(ONCE, s.state)
    }
}

package com.didyme.touche.keyboard

/**
 * Les majuscules, comme sur Gboard :
 * - un toucher sur ⇧ = une majuscule ; deux touchers rapprochés = verrouillage ;
 * - ⇧ tenu pendant qu'on tape = majuscules tant qu'il est tenu ;
 * - majuscule automatique en début de phrase, qu'un toucher sur ⇧ annule.
 */
class Shift(private val doubleTapMs: Long = 300) {

    enum class State { OFF, ONCE, LOCKED }

    var state = State.OFF
        private set
    /** La majuscule en cours a été posée par le début de phrase, pas par l'utilisateur. */
    private var auto = false
    private var held = false
    private var typedWhileHeld = false
    private var lastOnAt = Long.MIN_VALUE / 2

    val isUpper get() = state != State.OFF

    fun down(now: Long) {
        state = when (state) {
            State.LOCKED -> State.OFF
            State.ONCE -> if (!auto && now - lastOnAt <= doubleTapMs) State.LOCKED else State.OFF
            State.OFF -> { lastOnAt = now; State.ONCE }
        }
        auto = false
        held = true
        typedWhileHeld = false
    }

    fun up() {
        held = false
        if (typedWhileHeld && state == State.ONCE) state = State.OFF
    }

    /** Un caractère vient d'être écrit. */
    fun typed() {
        if (held) {
            typedWhileHeld = true
        } else if (state == State.ONCE) {
            state = State.OFF
            auto = false
        }
    }

    /** Le champ demande (ou non) une majuscule à la position du curseur. */
    fun autoCaps(needed: Boolean) {
        if (held || state == State.LOCKED) return
        if (needed && state == State.OFF) {
            state = State.ONCE
            auto = true
        } else if (!needed && state == State.ONCE && auto) {
            state = State.OFF
            auto = false
        }
    }

    fun reset() {
        state = State.OFF
        auto = false
        held = false
        typedWhileHeld = false
    }
}

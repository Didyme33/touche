package com.didyme.touche.ime

import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputContentInfo
import android.os.Bundle

/**
 * Le champ du bandeau de traduction : un petit éditeur interne au clavier. Toute la frappe
 * (suggestions, correction, effacement) y écrit comme dans le champ d'une app ; il annonce ensuite
 * le curseur comme le ferait une app (après coup, sur le fil principal), pour que la logique du
 * clavier reste la même.
 */
class BandEditor(view: View, private val onChange: (selStart: Int, selEnd: Int, compStart: Int, compEnd: Int) -> Unit) :
    BaseInputConnection(view, true) {

    private val text = SpannableStringBuilder().also { Selection.setSelection(it, 0) }
    private val main = Handler(Looper.getMainLooper())
    private var batch = 0

    override fun getEditable(): Editable = text

    val content: String get() = text.toString()
    val cursor: Int get() = Selection.getSelectionEnd(text).coerceAtLeast(0)
    val composingStart: Int get() = getComposingSpanStart(text)
    val composingEnd: Int get() = getComposingSpanEnd(text)

    fun clear() {
        text.clear()
        removeComposingSpans(text)
        Selection.setSelection(text, 0)
        changed()
    }

    private fun changed() {
        if (batch > 0) return
        val s = Selection.getSelectionStart(text); val e = Selection.getSelectionEnd(text)
        val cs = getComposingSpanStart(text); val ce = getComposingSpanEnd(text)
        main.post { onChange(s, e, cs, ce) }
    }

    override fun beginBatchEdit(): Boolean { batch++; return true }
    override fun endBatchEdit(): Boolean { if (batch > 0) batch--; if (batch == 0) changed(); return batch > 0 }

    override fun commitText(t: CharSequence?, pos: Int) = super.commitText(t, pos).also { changed() }
    override fun setComposingText(t: CharSequence?, pos: Int) = super.setComposingText(t, pos).also { changed() }
    override fun finishComposingText() = super.finishComposingText().also { changed() }
    override fun setComposingRegion(start: Int, end: Int) = super.setComposingRegion(start, end).also { changed() }
    override fun deleteSurroundingText(before: Int, after: Int) = super.deleteSurroundingText(before, after).also { changed() }
    override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) =
        super.deleteSurroundingTextInCodePoints(before, after).also { changed() }
    override fun setSelection(start: Int, end: Int) = super.setSelection(start, end).also { changed() }

    /** Pas de touches système ni d'actions d'app dans le bandeau. */
    override fun sendKeyEvent(event: KeyEvent?) = true
    override fun performEditorAction(actionCode: Int) = true
    override fun commitContent(info: InputContentInfo, flags: Int, opts: Bundle?) = false
}

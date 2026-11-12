package com.didyme.touche.ime

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.text.InputType
import android.view.FrameMetrics
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.didyme.touche.bench.Bench
import com.didyme.touche.keyboard.KeyType
import com.didyme.touche.keyboard.LayoutParser
import com.didyme.touche.keyboard.LayoutSpec
import com.didyme.touche.keyboard.Shift
import com.didyme.touche.keyboard.Words
import com.didyme.touche.ui.SettingsActivity
import kotlin.math.abs

/** Le clavier lui-même : relie la grille des touches au champ de texte de l'app. */
class ToucheService : InputMethodService(), KeyboardView.Host,
    SharedPreferences.OnSharedPreferenceChangeListener {

    override val shift = Shift()

    private lateinit var prefs: Prefs
    private var view: KeyboardView? = null
    private var mode = KeyType.LETTERS

    private val letters by lazy { load("azerty") }
    private val symbols by lazy { load("symbols") }
    private val symbols2 by lazy { load("symbols2") }

    /** Sélection connue du champ, tenue à jour par [onUpdateSelection]. */
    private var selStart = -1
    private var selEnd = -1

    /** Effacement glissé depuis ⌫ : position du curseur et texte qui le précède au départ. */
    private var wordAnchor = -1
    private var wordBefore: CharSequence? = null

    private var frameThread: HandlerThread? = null
    private var framesWindow: Window? = null
    private val frameListener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
        if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        val total = m.getMetric(FrameMetrics.TOTAL_DURATION)
        val deadline = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else 16_666_667L
        Bench.frame(total, total > deadline)
    }

    override fun onCreate() {
        Bench.serviceCreated(System.nanoTime())
        super.onCreate()
        prefs = Prefs(this)
        prefs.sp.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onDestroy() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(this)
        framesWindow?.removeOnFrameMetricsAvailableListener(frameListener)
        frameThread?.quitSafely()
        super.onDestroy()
    }

    private fun load(name: String): LayoutSpec {
        val src = assets.open("layouts/$name.txt").bufferedReader().use { it.readText() }
        val popups = LayoutParser.popupsName(src)?.let { p ->
            LayoutParser.parsePopups(assets.open("popups/$p.txt").bufferedReader().use { it.readText() })
        } ?: emptyMap()
        return LayoutParser.parseLayout(src, popups)
    }

    override fun onCreateInputView(): View {
        val v = KeyboardView(this, this)
        view = v
        applyPrefs()
        v.setLayout(letters, true)
        mode = KeyType.LETTERS
        watchFrames()
        return v
    }

    /** Mesure chaque image de la fenêtre du clavier pour le banc. */
    private fun watchFrames() {
        val w = window?.window ?: return
        if (w === framesWindow) return
        framesWindow?.removeOnFrameMetricsAvailableListener(frameListener)
        val t = frameThread ?: HandlerThread("touche-frames").also { it.start(); frameThread = it }
        w.addOnFrameMetricsAvailableListener(frameListener, Handler(t.looper))
        framesWindow = w
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        Bench.openStarted(System.nanoTime())
        applyPrefs()
        selStart = info.initialSelStart
        selEnd = info.initialSelEnd
        wordBefore = null
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
        switchTo(if (numeric) KeyType.SYMBOLS else KeyType.LETTERS)
        shift.reset()
        view?.enterIcon = enterIconFor(info)
        view?.cancelAll()
        updateAutoCaps()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        view?.cancelAll()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        selEnd = newSelEnd
        // Le curseur a bougé sans nous (toucher dans le champ) : la majuscule auto se recalcule.
        if (wordBefore == null && abs(newSelStart - oldSelStart) > 1) updateAutoCaps()
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val v = view ?: return
        if (v.height == 0) return
        // L'app voit le clavier commencer sous la réserve des aperçus, et peut y recevoir ses touchers.
        val top = v.headroom
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(0, top, v.width, v.height)
    }

    override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) = applyPrefs()

    private fun applyPrefs() {
        view?.configure(
            KeyboardTheme.resolve(this, prefs.theme), prefs.keyHeightDp,
            prefs.vibrate, prefs.sound, prefs.preview,
        )
    }

    // --- Actions des touches -----------------------------------------------------------------

    override fun commitText(text: String) {
        val ic = currentInputConnection ?: return
        ic.commitText(text, 1)
        shift.typed()
        // Après une lettre, jamais de majuscule auto : inutile d'interroger l'app (appel inter-processus).
        if (text.isBlank()) updateAutoCaps() else shift.autoCaps(false)
        view?.invalidate()
    }

    override fun delete() {
        val ic = currentInputConnection ?: return
        val ei = currentInputEditorInfo
        when {
            selStart >= 0 && selStart != selEnd -> ic.commitText("", 1)
            ei == null || ei.inputType == InputType.TYPE_NULL -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            else -> ic.deleteSurroundingTextInCodePoints(1, 0)
        }
        updateAutoCaps()
    }

    override fun enter() {
        val ic = currentInputConnection ?: return
        val ei = currentInputEditorInfo ?: return
        val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
        val noAction = ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        when {
            !noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED ->
                ic.performEditorAction(action)
            ei.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> commitText("\n")
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun enterIconFor(info: EditorInfo): Path {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return Icons.enter
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> Icons.search
            EditorInfo.IME_ACTION_SEND -> Icons.send
            EditorInfo.IME_ACTION_GO, EditorInfo.IME_ACTION_NEXT -> Icons.next
            EditorInfo.IME_ACTION_PREVIOUS -> Icons.previous
            EditorInfo.IME_ACTION_DONE -> Icons.done
            else -> Icons.enter
        }
    }

    override fun shiftDown() {
        shift.down(SystemClock.uptimeMillis())
        view?.invalidate()
    }

    override fun shiftUp() {
        shift.up()
        view?.invalidate()
    }

    override fun switchTo(type: KeyType) {
        mode = type
        val spec = when (type) {
            KeyType.SYMBOLS -> symbols
            KeyType.SYMBOLS2 -> symbols2
            else -> letters
        }
        view?.setLayout(spec, type == KeyType.LETTERS)
        if (type == KeyType.LETTERS) updateAutoCaps()
    }

    override fun moveCursor(steps: Int) {
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
    }

    override fun selectWordsBefore(count: Int) {
        val ic = currentInputConnection ?: return
        if (wordBefore == null) {
            if (selStart < 0) return
            wordAnchor = minOf(selStart, selEnd)
            wordBefore = ic.getTextBeforeCursor(1000, 0) ?: return
        }
        val chars = Words.charsForWords(wordBefore!!, count)
        ic.setSelection(wordAnchor - chars, wordAnchor)
    }

    override fun deleteSelectedWords(count: Int) {
        val ic = currentInputConnection ?: return
        val before = wordBefore ?: return
        val chars = if (count > 0) Words.charsForWords(before, count) else 0
        ic.beginBatchEdit()
        ic.setSelection(wordAnchor, wordAnchor)
        if (chars > 0) ic.deleteSurroundingText(chars, 0)
        ic.endBatchEdit()
        wordBefore = null
        updateAutoCaps()
    }

    override fun pickInputMethod() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    override fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun updateAutoCaps() {
        if (!prefs.autoCaps || mode != KeyType.LETTERS) { shift.autoCaps(false); view?.invalidate(); return }
        val ic = currentInputConnection
        val ei = currentInputEditorInfo
        val needed = ic != null && ei != null && ei.inputType != InputType.TYPE_NULL &&
            ic.getCursorCapsMode(ei.inputType) != 0
        shift.autoCaps(needed)
        view?.invalidate()
    }
}

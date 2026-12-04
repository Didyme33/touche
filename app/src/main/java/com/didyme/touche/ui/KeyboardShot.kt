package com.didyme.touche.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import com.didyme.touche.predict.GesturePath
import com.didyme.touche.ime.KeyboardTheme
import com.didyme.touche.ime.KeyboardView
import com.didyme.touche.keyboard.KeyType
import com.didyme.touche.keyboard.LayoutParser
import com.didyme.touche.keyboard.Shift

/**
 * Captures du vrai clavier pour les réglages : la même vue que celle du service, dessinée
 * hors écran, avec une apparence donnée. Rien n'est figé : chaque vignette suit les réglages.
 */
class KeyboardShot(private val context: Context) {

    /** Une apparence complète. */
    data class Look(
        val palette: String, val dark: Boolean, val accent: String,
        val style: String, val radius: Int, val font: String, val size: Int, val digits: Boolean,
    )

    /** La part du clavier à montrer, en fractions de la zone des touches ; [strip] : avec les suggestions. */
    class Crop(val left: Float, val top: Float, val right: Float, val bottom: Float, val strip: Boolean)

    companion object {
        val FULL = Crop(0f, 0f, 1f, 1f, true)
        /** Le coin haut gauche : forme et coins des touches. */
        val CORNER = Crop(0f, 0f, 0.404f, 0.5f, false)
        /** La 1re rangée de lettres : la police. */
        val ROW = Crop(0f, 0f, 0.604f, 0.26f, false)
    }

    private val view = KeyboardView(context, NoHost).apply {
        shot = true
        val src = context.assets.open("layouts/azerty.txt").bufferedReader().use { it.readText() }
        val popups = LayoutParser.popupsName(src)?.let { p ->
            LayoutParser.parsePopups(context.assets.open("popups/$p.txt").bufferedReader().use { it.readText() })
        } ?: emptyMap()
        setLayout(LayoutParser.parseLayout(src, popups), true)
        setSuggestions(arrayOf("Bonjour", "Bonne", "Bon"), 0)
    }
    private var width = 0

    /**
     * Le clavier dessiné comme sur l'écran de [screenWidth] px, réduit de [scale].
     * [keyHeightDp] : la hauteur des touches réglée.
     */
    fun render(look: Look, keyHeightDp: Int, screenWidth: Int, scale: Float, crop: Crop = FULL): Bitmap {
        val theme = KeyboardTheme.build(context, look.palette, look.dark, look.accent)
        view.configure(theme, keyHeightDp, false, false, false)
        view.configureLook(look.style, look.radius, look.font, look.size, look.digits)
        val r = rect(keyHeightDp, screenWidth, crop)
        val bmp = Bitmap.createBitmap((r.width() * scale).toInt().coerceAtLeast(1), (r.height() * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(scale, scale)
        c.translate(-r.left, -r.top)
        view.draw(c)
        return bmp
    }

    /** Une case vide de la taille qu'aura la capture, en attendant qu'elle soit dessinée. */
    fun placeholder(keyHeightDp: Int, screenWidth: Int, scale: Float, crop: Crop): android.graphics.drawable.Drawable {
        view.configure(KeyboardTheme.LIGHT, keyHeightDp, false, false, false)
        val r = rect(keyHeightDp, screenWidth, crop)
        return android.graphics.drawable.ShapeDrawable().apply {
            intrinsicWidth = (r.width() * scale).toInt()
            intrinsicHeight = (r.height() * scale).toInt()
            paint.color = 0x14000000
        }
    }

    /** La part du clavier à dessiner, en px de l'écran. */
    private fun rect(keyHeightDp: Int, screenWidth: Int, crop: Crop): RectF {
        if (screenWidth != width || view.isLayoutRequested) {
            width = screenWidth
            view.measure(View.MeasureSpec.makeMeasureSpec(screenWidth, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
        val keysTop = view.shotKeysTop
        val keysH = view.shotBottom - keysTop
        return RectF(
            screenWidth * crop.left,
            if (crop.strip) view.shotStripTop else keysTop + keysH * crop.top,
            screenWidth * crop.right,
            keysTop + keysH * crop.bottom,
        )
    }

    /** Un clavier qu'on ne touche pas. */
    private object NoHost : KeyboardView.Host {
        override val shift = Shift()
        override val gesturesAllowed = false
        override fun onChar(text: String, x: Float, y: Float) {}
        override fun onSpace(x: Float, y: Float) {}
        override fun pickSuggestion(slot: Int) {}
        override fun forgetSuggestion(slot: Int) {}
        override fun delete() {}
        override fun enter() {}
        override fun shiftDown() {}
        override fun shiftUp() {}
        override fun switchTo(type: KeyType) {}
        override fun moveCursor(steps: Int) {}
        override fun selectWordsBefore(count: Int) {}
        override fun deleteSelectedWords(count: Int) {}
        override fun pickInputMethod() {}
        override fun openSettings() {}
        override fun openEmoji() {}
        override fun toggleTools() {}
        override fun exitSearch() {}
        override fun pickSearchResult(index: Int) {}
        override fun pickTool(index: Int) {}
        override fun openDictation() {}
        override fun bandLanguages() {}
        override fun swapBand() {}
        override fun closeBand() {}
        override fun gestureStart() {}
        override fun gestureMove(path: GesturePath) {}
        override fun gestureEnd(path: GesturePath) {}
        override fun gestureCancel() {}
    }
}

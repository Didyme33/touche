package com.didyme.touche.scan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * L'image lue, avec ses mots encadrés. Un toucher prend ou rend un mot ; un glissé d'un mot à un
 * autre prend (ou rend) tous ceux d'entre eux, dans l'ordre de lecture. Deux doigts : zoom et
 * déplacement, pour viser un petit texte.
 */
class ScanView(context: Context, private val accent: Int) : View(context) {
    var bitmap: Bitmap? = null
        set(v) { field = v; layout = null; selected = BooleanArray(0); resetZoom(); invalidate() }
    var layout: TextLayout? = null
        set(v) { field = v; selected = BooleanArray(v?.words?.size ?: 0); invalidate() }
    /** Pendant la lecture : l'image est voilée. */
    var busy = false
        set(v) { field = v; invalidate() }
    var onChange: (() -> Unit)? = null

    var selected = BooleanArray(0)
        private set

    private val density = resources.displayMetrics.density
    private val fit = Matrix()
    private val zoom = Matrix()
    private val toImage = Matrix()
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val veil = Paint().apply { color = 0x99000000.toInt() }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = (accent and 0xFFFFFF) or 0x8C000000.toInt() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (accent and 0xFFFFFF) or 0x55000000 }
    private val path = Path()

    fun selectAll(on: Boolean) { selected.fill(on); invalidate(); onChange?.invoke() }

    /** Le texte choisi : les lignes d'un même bloc se suivent, les blocs vont à la ligne. */
    fun selectedText(): String {
        val l = layout ?: return ""
        val runs = ArrayList<String>()
        var i = 0
        while (i < selected.size) {
            if (!selected[i]) { i++; continue }
            var j = i
            while (j + 1 < selected.size && selected[j + 1]) j++
            runs += l.text(Selection(i, j), joinLines = true).replace("\n\n", "\n")
            i = j + 1
        }
        return runs.joinToString(" ")
    }

    val selectedCount get() = selected.count { it }

    private fun resetZoom() { zoom.reset() }

    override fun onDraw(c: Canvas) {
        val b = bitmap ?: return
        val k = min(width / b.width.toFloat(), height / b.height.toFloat())
        fit.setScale(k, k)
        fit.postTranslate((width - b.width * k) / 2, (height - b.height * k) / 2)
        fit.postConcat(zoom)
        fit.invert(toImage)
        c.save()
        c.concat(fit)
        c.drawBitmap(b, 0f, 0f, bmpPaint)
        val l = layout
        if (l != null && !busy) {
            val scale = fit.mapRadius(1f)
            box.strokeWidth = 1.2f * density / scale
            for (w in l.words) quad(c, w.quad, box)
            var i = 0
            while (i < selected.size) {
                if (!selected[i]) { i++; continue }
                var j = i
                while (j + 1 < selected.size && selected[j + 1]) j++
                for (q in l.highlight(Selection(i, j))) quad(c, q, fill)
                i = j + 1
            }
        }
        c.restore()
        if (busy) c.drawPaint(veil)
    }

    private fun quad(c: Canvas, q: Quad, p: Paint) {
        path.reset()
        path.moveTo(q.tl.x, q.tl.y); path.lineTo(q.tr.x, q.tr.y); path.lineTo(q.br.x, q.br.y); path.lineTo(q.bl.x, q.bl.y); path.close()
        c.drawPath(path, p)
    }

    // --- Toucher -------------------------------------------------------------------------------

    private var anchor = -1
    private var mode = true
    private var before = BooleanArray(0)
    private var moved = false
    private var downX = 0f
    private var downY = 0f
    private var twoFingers = false
    private var lastFx = 0f
    private var lastFy = 0f

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val now = currentScale()
            val f = (now * d.scaleFactor).coerceIn(1f, 8f) / now
            zoom.postScale(f, f, d.focusX, d.focusY)
            invalidate()
            return true
        }
    })

    private fun currentScale(): Float { val v = FloatArray(9); zoom.getValues(v); return v[Matrix.MSCALE_X] }

    private fun imagePoint(x: Float, y: Float): Pt {
        val p = floatArrayOf(x, y); toImage.mapPoints(p); return Pt(p[0], p[1])
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val l = layout
        if (l == null || busy) return true
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                twoFingers = false; moved = false
                downX = e.x; downY = e.y
                val slop = 24 * density / fit.mapRadius(1f)
                anchor = l.wordAt(imagePoint(e.x, e.y), slop)?.index ?: -1
                if (anchor >= 0) { mode = !selected[anchor]; before = selected.copyOf() }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Deux doigts : on zoome, le premier doigt ne choisit plus rien.
                if (anchor >= 0) { selected = before; anchor = -1; invalidate() }
                twoFingers = true
                lastFx = (e.getX(0) + e.getX(1)) / 2; lastFy = (e.getY(0) + e.getY(1)) / 2
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFingers && e.pointerCount >= 2) {
                    val fx = (e.getX(0) + e.getX(1)) / 2; val fy = (e.getY(0) + e.getY(1)) / 2
                    zoom.postTranslate(fx - lastFx, fy - lastFy); lastFx = fx; lastFy = fy
                    clampZoom(); invalidate()
                } else if (anchor >= 0) {
                    if (!moved && hypot(e.x - downX, e.y - downY) < 8 * density) return true
                    moved = true
                    val to = l.nearestWord(imagePoint(e.x, e.y))?.index ?: return true
                    val s = before.copyOf()
                    for (i in min(anchor, to)..max(anchor, to)) s[i] = mode
                    selected = s
                    invalidate(); onChange?.invoke()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (anchor >= 0 && !moved && !twoFingers) {
                    selected[anchor] = mode
                    invalidate(); onChange?.invoke()
                }
                anchor = -1
                if (currentScale() <= 1.01f) zoom.reset()
            }
            MotionEvent.ACTION_CANCEL -> { if (anchor >= 0) selected = before; anchor = -1; invalidate() }
        }
        return true
    }

    /** Pas de déplacement au-delà des bords de l'image agrandie. */
    private fun clampZoom() {
        val s = currentScale()
        val v = FloatArray(9); zoom.getValues(v)
        val minX = width * (1 - s); val minY = height * (1 - s)
        v[Matrix.MTRANS_X] = v[Matrix.MTRANS_X].coerceIn(minX, 0f)
        v[Matrix.MTRANS_Y] = v[Matrix.MTRANS_Y].coerceIn(minY, 0f)
        zoom.setValues(v)
    }
}

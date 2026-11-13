package com.didyme.touche.scan

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * PaddleOCR PP-OCRv5, repris de Glyphe : détection DBNet mobile + reconnaissance latine mobile
 * (32 langues, dont français, anglais, allemand, espagnol, tchèque, polonais), LiteRT sur le CPU,
 * XNNPack sur 4 cœurs. Glyphe : 0,76 % d'erreur par caractère sur sa page d'essai.
 *
 * Les modèles sont dans l'APK (12 Mo) : Réserve ne télécharge que depuis Hugging Face, où ces
 * conversions ne sont pas publiées. Appels bloquants, sur un seul fil à la fois.
 */
class Paddle(private val context: Context) {
    private var det: Interpreter? = null
    private var rec: Interpreter? = null

    /** Le texte de [bitmap] et le temps passé, étape par étape (ms). */
    class Result(val layout: TextLayout, val loadMs: Long, val readMs: Long)

    @Synchronized
    fun recognize(bitmap: Bitmap): Result {
        val t0 = SystemClock.elapsedRealtime()
        val det = det ?: Interpreter(map(DET_FP32), Interpreter.Options().setNumThreads(4)).also { det = it }
        val rec = rec ?: Interpreter(map(REC_FP32), Interpreter.Options().setNumThreads(4)).also { rec = it }
        val t1 = SystemClock.elapsedRealtime()
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
        val k = DET_SIZE.toFloat() / max(w, h)
        val prob = FloatArray(DET_SIZE * DET_SIZE)
        val detOut = ByteBuffer.allocateDirect(prob.size * 4).order(ByteOrder.nativeOrder())
        det.run(detInput(bitmap, k), detOut)
        detOut.rewind()
        detOut.asFloatBuffer().get(prob)
        val lines = DbPostprocess.mergeRows(DbPostprocess.run(prob, DET_SIZE, k, w, h))

        val outShape = rec.getOutputTensor(0).shape() // [1, T, C]
        val steps = outShape[1]
        val classes = outShape[2]
        val ctc = Ctc(charset)
        val recIn = ByteBuffer.allocateDirect(REC_H * REC_W * 3 * 4).order(ByteOrder.nativeOrder())
        val recOut = ByteBuffer.allocateDirect(steps * classes * 4).order(ByteOrder.nativeOrder())
        val logits = FloatArray(steps * classes)
        val recognized = ArrayList<List<Pair<String, Quad>>>()
        for (line in lines) {
            val words = ArrayList<Pair<String, Quad>>()
            for (piece in split(line.quad, pixels, w, h)) {
                val cropW = sampleLine(piece, pixels, w, h, recIn)
                recOut.rewind()
                rec.run(recIn, recOut)
                recOut.rewind()
                recOut.asFloatBuffer().get(logits)
                words += Ctc.words(ctc.decode(logits, steps, classes), piece, REC_W.toFloat() / steps, cropW)
            }
            if (words.isNotEmpty()) recognized += words
        }
        val b = TextLayoutBuilder(w, h)
        for (block in Blocks.group(recognized)) b.reflowedBlock(block)
        return Result(b.build(), t1 - t0, SystemClock.elapsedRealtime() - t1)
    }

    @Synchronized
    fun close() {
        det?.close(); rec?.close()
        det = null; rec = null
    }

    private val charset by lazy {
        Ctc.charsetOf(context.assets.open("paddle/latin_dict.txt").readBytes().toString(Charsets.UTF_8))
    }

    private fun map(asset: String): MappedByteBuffer {
        val fd = context.assets.openFd(asset)
        FileInputStream(fd.fileDescriptor).use { input ->
            return input.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    }

    /** L'image réduite (côté long 960), en BGR normalisé ImageNet, complétée de zéros. */
    private fun detInput(bitmap: Bitmap, k: Float): ByteBuffer {
        val nw = max(1, (bitmap.width * k).roundToInt())
        val nh = max(1, (bitmap.height * k).roundToInt())
        val small = Bitmap.createScaledBitmap(bitmap, nw, nh, true)
        val px = IntArray(nw * nh).also { small.getPixels(it, 0, nw, 0, 0, nw, nh) }
        if (small !== bitmap) small.recycle()
        // Rempli dans un tableau puis copié d'un bloc : un `put` par valeur coûte cher.
        val a = FloatArray(DET_SIZE * DET_SIZE * 3)
        for (y in 0 until nh) {
            var o = y * DET_SIZE * 3
            var i = y * nw
            for (x in 0 until nw) {
                val c = px[i++]
                a[o++] = ((c and 0xFF) / 255f - 0.485f) / 0.229f
                a[o++] = ((c shr 8 and 0xFF) / 255f - 0.456f) / 0.224f
                a[o++] = ((c shr 16 and 0xFF) / 255f - 0.406f) / 0.225f
            }
        }
        val buf = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(a)
        return buf
    }

    /**
     * Échantillonne la ligne en 48 px de haut, BGR normalisé [-1, 1], bilinéaire, dans [out].
     * La largeur utile est rendue ; le reste de l'entrée est rempli de zéros (le gris moyen).
     */
    private fun sampleLine(q: Quad, px: IntArray, w: Int, h: Int, out: ByteBuffer): Int {
        val top = hypot(q.tr.x - q.tl.x, q.tr.y - q.tl.y)
        val side = hypot(q.bl.x - q.tl.x, q.bl.y - q.tl.y)
        val cw = min(REC_W, max(1, (REC_H * top / max(side, 1f)).roundToInt()))
        out.rewind()
        val f = out.asFloatBuffer()
        for (yy in 0 until REC_H) {
            val v = if (REC_H == 1) 0f else yy / (REC_H - 1f)
            for (xx in 0 until REC_W) {
                if (xx >= cw) { f.put(0f); f.put(0f); f.put(0f); continue }
                val u = if (cw == 1) 0f else xx / (cw - 1f)
                val sx = (1 - v) * ((1 - u) * q.tl.x + u * q.tr.x) + v * ((1 - u) * q.bl.x + u * q.br.x)
                val sy = (1 - v) * ((1 - u) * q.tl.y + u * q.tr.y) + v * ((1 - u) * q.bl.y + u * q.br.y)
                val fx = sx.coerceIn(0f, w - 1.001f)
                val fy = sy.coerceIn(0f, h - 1.001f)
                val ix = fx.toInt()
                val iy = fy.toInt()
                val dx = fx - ix
                val dy = fy - iy
                val c00 = px[iy * w + ix]
                val c10 = px[iy * w + ix + 1]
                val c01 = px[(iy + 1) * w + ix]
                val c11 = px[(iy + 1) * w + ix + 1]
                val w00 = (1 - dx) * (1 - dy)
                val w10 = dx * (1 - dy)
                val w01 = (1 - dx) * dy
                val w11 = dx * dy
                var shift = 0
                while (shift <= 16) { // B, G, R : l'ordre des canaux d'entraînement de PaddleOCR
                    val a = (c00 shr shift and 0xFF) * w00 + (c10 shr shift and 0xFF) * w10 +
                        (c01 shr shift and 0xFF) * w01 + (c11 shr shift and 0xFF) * w11
                    f.put(a / 127.5f - 1f)
                    shift += 8
                }
            }
        }
        return cw
    }

    /**
     * Une ligne très longue (plus de deux fois l'entrée du modèle une fois ramenée à 48 px
     * de haut) est coupée en morceaux, chacun à l'endroit le plus vide autour de la coupe
     * idéale, pour ne pas trancher un mot. En deçà, la réduction horizontale est tolérée :
     * sur la page de test, des lignes réduites de 1,7× se lisent sans perte.
     */
    private fun split(q: Quad, px: IntArray, w: Int, h: Int): List<Quad> {
        val top = hypot(q.tr.x - q.tl.x, q.tr.y - q.tl.y)
        val side = max(1f, hypot(q.bl.x - q.tl.x, q.bl.y - q.tl.y))
        val natural = REC_H * top / side
        if (natural <= 2 * REC_W) return listOf(q)
        val n = ceil(natural / (1.6f * REC_W)).toInt()
        // Contraste de chaque colonne de la ligne, échantillonnée à la hauteur du modèle.
        val cols = natural.roundToInt()
        val contrast = FloatArray(cols) { c ->
            val u = c / (cols - 1f)
            var lo = 255f
            var hi = 0f
            for (r in 0 until REC_H step 3) {
                val v = r / (REC_H - 1f)
                val sx = ((1 - v) * ((1 - u) * q.tl.x + u * q.tr.x) + v * ((1 - u) * q.bl.x + u * q.br.x)).coerceIn(0f, w - 1f)
                val sy = ((1 - v) * ((1 - u) * q.tl.y + u * q.tr.y) + v * ((1 - u) * q.bl.y + u * q.br.y)).coerceIn(0f, h - 1f)
                val c0 = px[sy.toInt() * w + sx.toInt()]
                val l = 0.299f * (c0 shr 16 and 0xFF) + 0.587f * (c0 shr 8 and 0xFF) + 0.114f * (c0 and 0xFF)
                lo = min(lo, l); hi = max(hi, l)
            }
            hi - lo
        }
        val cuts = ArrayList<Float>()
        cuts += 0f
        for (i in 1 until n) {
            val ideal = (cols * i / n.toFloat()).roundToInt()
            val radius = (cols / n / 6).coerceAtLeast(4)
            var best = ideal
            for (c in max(1, ideal - radius)..min(cols - 2, ideal + radius)) if (contrast[c] < contrast[best]) best = c
            cuts += best / (cols - 1f)
        }
        cuts += 1f
        return (0 until n).map { Ctc.sub(q, cuts[it], cuts[it + 1]) }
    }

    companion object {
        const val DET_SIZE = 960
        const val REC_H = 48
        const val REC_W = 640
        const val DET_FP32 = "paddle/det_fp32.tflite"
        const val REC_FP32 = "paddle/rec_fp32.tflite"
    }
}

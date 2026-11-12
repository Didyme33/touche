package com.didyme.touche.moteurs

import android.content.Context
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.Closeable

const val SAMPLE_RATE = 16000

/**
 * Les moteurs de la dictée, gardés en mémoire entre deux dictées (Parakeet met plusieurs
 * secondes à se charger) : Parakeet v3 (hors ligne, ponctué, 25 langues) et Kroko par langue
 * (vrai direct, FR/EN/DE/ES). Mêmes réglages que Verbatim.
 */
class Recognizers(private val ctx: Context) : Closeable {
    private var parakeet: OfflineRecognizer? = null
    private val kroko = HashMap<String, OnlineRecognizer>()

    fun parakeet(): OfflineRecognizer = parakeet ?: run {
        val m = Catalog.get(ctx).getValue(Catalog.PARAKEET)
        val d = Lend.dir(ctx, m, "Dictée")
        OfflineRecognizer(config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(numThreads = THREADS).apply {
                transducer = OfflineTransducerModelConfig("$d/${m.path("encoder")}", "$d/${m.path("decoder")}", "$d/${m.path("joiner")}")
                tokens = "$d/${m.path("tokens")}"
                modelType = "nemo_transducer"
            },
        )).also { parakeet = it }
    }

    fun kroko(lang: String): OnlineRecognizer? {
        kroko[lang]?.let { return it }
        val m = Catalog.get(ctx)["kroko-$lang"] ?: return null
        val d = Lend.dir(ctx, m, "Dictée en direct")
        return OnlineRecognizer(config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig("$d/${m.path("encoder")}", "$d/${m.path("decoder")}", "$d/${m.path("joiner")}"),
                tokens = "$d/${m.path("tokens")}",
                numThreads = 2,
            ),
            // On découpe nous-mêmes (Silero) : Kroko ne clôt jamais un énoncé seul.
            enableEndpoint = false,
            endpointConfig = EndpointConfig(rule1 = EndpointRule(false, 2.4f, 0f), rule2 = EndpointRule(true, 1.2f, 0f), rule3 = EndpointRule(false, 0f, 20f)),
        )).also { kroko[lang] = it }
    }

    override fun close() {
        parakeet?.release(); parakeet = null
        kroko.values.forEach { it.release() }; kroko.clear()
    }

    companion object { const val THREADS = 4 }
}

/**
 * Une dictée : Silero VAD découpe aux pauses ; pendant la parole, Kroko donne le texte en direct ;
 * à chaque pause, Parakeet relit le segment (majuscules, ponctuation, mots corrigés) et ce texte
 * remplace le direct. Sans Kroko (langues autres que FR/EN/DE/ES), le texte arrive à chaque pause.
 * Toujours depuis le même fil.
 */
class Dictation(ctx: Context, private val engines: Recognizers, lang: String, private val onPartial: (String) -> Unit, private val onFinal: (String) -> Unit) : Closeable {
    private val vad = Vad(ctx.assets, VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(
            model = "silero_vad.onnx", threshold = 0.5f, minSilenceDuration = 0.6f, minSpeechDuration = 0.25f,
            windowSize = WINDOW, maxSpeechDuration = 15f,
        ),
        sampleRate = SAMPLE_RATE, numThreads = 1,
    ))
    private val live = engines.kroko(lang)
    private var stream: OnlineStream? = live?.createStream()
    private val window = FloatArray(WINDOW)
    private var filled = 0
    private var partial = ""
    private val agc = Agc()

    val hasLive get() = live != null

    fun accept(input: FloatArray) {
        val x = agc.process(input)
        stream?.let { s ->
            s.acceptWaveform(input, SAMPLE_RATE)
            val r = live!!
            while (r.isReady(s)) r.decode(s)
            val text = r.getResult(s).text.trim()
            if (text != partial && vad.isSpeechDetected()) { partial = text; onPartial(text) }
        }
        var i = 0
        while (i < x.size) {
            val take = minOf(WINDOW - filled, x.size - i)
            System.arraycopy(x, i, window, filled, take)
            filled += take; i += take
            if (filled == WINDOW) { vad.acceptWaveform(window); filled = 0 }
        }
        if (stream == null && vad.isSpeechDetected() && partial.isEmpty()) { partial = "…"; onPartial(partial) }
        drain()
    }

    /** Fin de la dictée : le dernier segment est relu. */
    fun finish() { vad.flush(); drain() }

    private fun drain() {
        while (!vad.empty()) {
            val seg = vad.front().samples
            vad.pop()
            val text = transcribe(seg)
            // Le direct repart de zéro pour la phrase suivante.
            stream?.let { live!!.reset(it) }
            partial = ""
            if (text.isNotBlank()) onFinal(text) else onPartial("")
        }
    }

    private fun transcribe(samples: FloatArray): String {
        val r = engines.parakeet()
        val s = r.createStream()
        try {
            s.acceptWaveform(samples, SAMPLE_RATE)
            r.decode(s)
            return r.getResult(s).text.trim()
        } finally { s.release() }
    }

    override fun close() { stream?.release(); stream = null; vad.release() }

    companion object { const val WINDOW = 512 }
}

/**
 * Contrôle automatique de gain (repris de Verbatim) : ramène la crête des 5 dernières secondes
 * vers 0,5 pour Silero, qui ignore la parole très faible. Gain plafonné (≈ +44 dB).
 */
class Agc {
    private val peaks = FloatArray(50)
    private var n = 0

    fun process(x: FloatArray): FloatArray {
        val y = FloatArray(x.size)
        var i = 0
        while (i < x.size) {
            val end = minOf(x.size, i + SAMPLE_RATE / 10)
            var peak = 0f
            for (k in i until end) peak = maxOf(peak, kotlin.math.abs(x[k]))
            peaks[n++ % peaks.size] = peak
            var recent = 0f
            for (k in 0 until minOf(n, peaks.size)) recent = maxOf(recent, peaks[k])
            val gain = 0.5f / maxOf(recent, 0.003f)
            for (k in i until end) y[k] = (x[k] * gain).coerceIn(-1f, 1f)
            i = end
        }
        return y
    }
}

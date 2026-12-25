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
    /** Parakeet est en mémoire (pour le diagnostic : sinon, la relecture attend son chargement). */
    val parakeetReady get() = parakeet != null
    private val kroko = HashMap<String, OnlineRecognizer>()
    /** Chargement de Parakeet en cours, sur un fil à part (plusieurs secondes : 670 Mo). */
    private var loading: java.util.concurrent.Future<OfflineRecognizer>? = null

    /** Lance le chargement de Parakeet sans attendre : Kroko écrit déjà pendant ce temps. */
    @Synchronized fun preloadParakeet() {
        if (parakeet != null || loading != null) return
        loading = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "parakeet").apply { priority = Thread.NORM_PRIORITY - 1 } }
            .submit<OfflineRecognizer> {
                val t0 = System.nanoTime()
                loadParakeet().also { android.util.Log.i("Touche", "dictée : Parakeet chargé en ${(System.nanoTime() - t0) / 1_000_000} ms") }
            }
    }

    /** Parakeet, en attendant la fin de son chargement s'il le faut (à la première pause seulement). */
    fun parakeet(): OfflineRecognizer {
        parakeet?.let { return it }
        val f = synchronized(this) { loading ?: run { preloadParakeet(); loading!! } }
        return f.get().also { synchronized(this) { parakeet = it; loading = null } }
    }

    private fun loadParakeet(): OfflineRecognizer = run {
        val m = Catalog.get(ctx).getValue(Catalog.PARAKEET)
        val d = Lend.dir(ctx, m, "Dictée")
        OfflineRecognizer(config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(numThreads = THREADS).apply {
                transducer = OfflineTransducerModelConfig("$d/${m.path("encoder")}", "$d/${m.path("decoder")}", "$d/${m.path("joiner")}")
                tokens = "$d/${m.path("tokens")}"
                modelType = "nemo_transducer"
            },
        ))
    }

    /** Le dernier appel à [kroko] : temps de chargement (0 : il était déjà en mémoire). */
    var krokoLoadMs = 0L
        private set

    fun kroko(lang: String): OnlineRecognizer? {
        kroko[lang]?.let { krokoLoadMs = 0; return it }
        val m = Catalog.get(ctx)["kroko-$lang"] ?: return null
        val t0 = System.nanoTime()
        return loadKroko(lang, m).also { krokoLoadMs = (System.nanoTime() - t0) / 1_000_000 }
    }

    private fun loadKroko(lang: String, m: ModelSpec): OnlineRecognizer {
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

    override fun close() = close(keep = null)

    /** Libère tout, sauf le Kroko de la langue [keep] (dictée toujours prête). */
    fun close(keep: String?) {
        runCatching { loading?.get() }.getOrNull()?.release(); loading = null
        parakeet?.release(); parakeet = null
        kroko.keys.filter { it != keep }.forEach { kroko.remove(it)?.release() }
    }

    companion object { const val THREADS = 4 }
}

/**
 * Une dictée : Silero VAD découpe aux pauses ; pendant la parole, Kroko donne le texte en direct ;
 * à chaque pause, Parakeet relit le segment (majuscules, ponctuation, mots corrigés) et ce texte
 * remplace le direct. Sans Kroko (langues autres que FR/EN/DE/ES), le texte arrive à chaque pause.
 * Appelée toujours depuis le même fil ; la relecture tourne sur un fil à part, pour que le direct
 * continue pendant ce temps : le texte « en cours » envoyé au clavier comprend alors les phrases
 * qui attendent leur relecture, suivies du direct.
 */
class Dictation(
    ctx: Context, private val engines: Recognizers, private val lang: String,
    private val onPartial: (String) -> Unit, private val onFinal: (String) -> Unit,
    /** Diagnostic (« direct », « parole », « relecture » → ce que fait chaque moteur) ; appelé depuis deux fils. */
    private val onDiag: (String, String) -> Unit = { _, _ -> },
    /** Temps passé par la demande dans la file des moteurs (une préparation la précédait ?). */
    queuedMs: Long = 0,
) : Closeable {
    private val vad = Vad(ctx.assets, VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(
            model = "silero_vad.onnx", threshold = 0.5f, minSilenceDuration = 0.6f, minSpeechDuration = 0.25f,
            windowSize = WINDOW, maxSpeechDuration = 15f,
        ),
        sampleRate = SAMPLE_RATE, numThreads = 1,
    ))
    private val live = engines.kroko(lang)
    private var stream: OnlineStream? = live?.createStream()
    /** Les relectures en cours, dans l'ordre, avec le direct qu'elles remplaceront. */
    private val reading = ArrayDeque<Pair<java.util.concurrent.Future<String>, String>>()
    private val reader = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "relecture") }
    private val window = FloatArray(WINDOW)
    private var filled = 0
    private var partial = ""
    private val agc = Agc()
    /**
     * Tout l'audio depuis la dernière phrase relue. Silero repère la parole parfois en retard (le
     * début d'une phrase lui échappe) : il dit seulement QUAND relire ; Parakeet relit tout ceci.
     */
    private var utterance = FloatArray(SAMPLE_RATE * 4)
    private var length = 0
    /** Kroko a entendu quelque chose depuis la dernière phrase relue. */
    private var heard = false

    val hasLive get() = live != null
    private val liveName = "Kroko ${lang.uppercase()}"
    private var speaking = false

    init {
        // D'où vient l'attente au démarrage : Kroko déjà en mémoire, ou chargé maintenant ; et
        // depuis quand le processus des moteurs tourne (relancé par Android ?).
        val age = (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) / 1000
        val since = if (age < 120) "$age s" else "${age / 60} min"
        val load = engines.krokoLoadMs
        fun s(ms: Long) = String.format(java.util.Locale.FRANCE, "%.1f s", ms / 1000f)
        onDiag("moteurs", "lancés il y a $since · " + when {
            live == null -> "pas de Kroko"
            load == 0L -> "Kroko en mémoire"
            else -> "Kroko chargé en ${s(load)}"
        } + if (queuedMs >= 300) " · attente ${s(queuedMs)}" else "")
        onDiag("direct", if (live != null) "$liveName · prêt" else "aucun (pas de Kroko en ${lang.uppercase()}) : texte à chaque pause")
        onDiag("parole", "Silero VAD · silence")
        onDiag("relecture", "$PARAKEET_NAME · " + if (engines.parakeetReady) "prêt" else "chargement…")
    }

    private fun words(t: String) = t.split(' ').count { w -> w.any { it.isLetterOrDigit() } }

    fun accept(input: FloatArray) {
        heardSamples += input.size
        val x = agc.process(input)
        // Parakeet relit le son tel quel ; le gain automatique ne sert qu'à Silero.
        if (length + input.size > utterance.size) utterance = utterance.copyOf(maxOf(utterance.size * 2, length + input.size))
        System.arraycopy(input, 0, utterance, length, input.size); length += input.size
        stream?.let { s ->
            s.acceptWaveform(input, SAMPLE_RATE)
            val r = live!!
            while (r.isReady(s)) r.decode(s)
            val text = clean(r.getResult(s).text)
            heard = text.isNotEmpty()
            if (text != partial) {
                partial = text; sendPartial()
                onDiag("direct", "$liveName · " + if (text.isEmpty()) "écoute" else "${words(text)} mots en direct")
            }
        }
        var i = 0
        while (i < x.size) {
            val take = minOf(WINDOW - filled, x.size - i)
            System.arraycopy(x, i, window, filled, take)
            filled += take; i += take
            if (filled == WINDOW) { vad.acceptWaveform(window); filled = 0 }
        }
        if (stream == null && vad.isSpeechDetected() && partial.isEmpty()) { partial = "…"; sendPartial() }
        val sp = vad.isSpeechDetected()
        if (sp != speaking) { speaking = sp; onDiag("parole", "Silero VAD · " + if (sp) "parole" else "silence") }
        drain()
        deliver(wait = false)
        // Long silence sans parole (ni Silero ni Kroko n'entendent rien) : on garde les 5 dernières
        // secondes, Silero repérant parfois le début d'une phrase avec plusieurs secondes de retard.
        if (!vad.isSpeechDetected() && !heard && partial.let { it.isEmpty() || it == "…" } && length > SAMPLE_RATE * 10) {
            val keep = SAMPLE_RATE * 5
            System.arraycopy(utterance, length - keep, utterance, 0, keep); length = keep
        }
        // Phrase sans pause depuis 25 s : relue quand même, pour ne pas grossir sans fin.
        if (length > SAMPLE_RATE * 25) closeUtterance()
    }

    /** Le direct sans ponctuation en tête (reste parfois de la phrase d'avant). */
    private fun clean(t: String) = t.trim().trimStart('.', ',', '!', '?', ' ')

    /** Fin de la dictée : le dernier segment est relu. */
    fun finish() { vad.flush(); while (!vad.empty()) vad.pop(); closeUtterance(); deliver(wait = true) }

    /** Le texte en cours : phrases en relecture, puis le direct. */
    private fun sendPartial() = onPartial(Spoken.punctuate((reading.map { it.second } + partial).filter { it.isNotEmpty() }.joinToString(" "), lang, live = true).also {
        if (com.didyme.touche.BuildConfig.DEBUG) android.util.Log.d("Touche", "direct @${"%.1f".format(heardSamples / SAMPLE_RATE.toFloat())} s : $it")
    })
    /** Son reçu depuis le début (journal de mise au point : décalage du direct). */
    private var heardSamples = 0L

    /** Les relectures terminées, dans l'ordre, remplacent leur direct. */
    private fun deliver(wait: Boolean) {
        while (reading.isNotEmpty() && (wait || reading.first().first.isDone)) {
            val (job, _) = reading.removeFirst()
            val text = try { job.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            if (text.any { it.isLetterOrDigit() }) onFinal(Spoken.punctuate(text, lang))
            sendPartial()
        }
    }

    /** Une pause : la phrase est relue en entier. */
    private fun drain() {
        var pause = false
        while (!vad.empty()) { vad.pop(); pause = true }
        if (pause) closeUtterance()
    }

    private fun closeUtterance() {
        if (length == 0) return
        val audio = utterance.copyOf(length)
        length = 0
        // Kroko attend la suite du son pour écrire les derniers mots : la phrase étant finie, il les
        // écrit tout de suite, en attendant la relecture.
        stream?.let { s ->
            s.acceptWaveform(FloatArray(SAMPLE_RATE * 6 / 10), SAMPLE_RATE)
            s.inputFinished()
            while (live!!.isReady(s)) live.decode(s)
            partial = clean(live.getResult(s).text)
        }
        val direct = partial
        // Le direct repart d'un flux neuf : `reset` garde le son pas encore décodé et l'état du
        // modèle, et Kroko réécrivait alors la fin de la phrase précédente (« un plan un plan »).
        stream?.let { it.release(); stream = live!!.createStream() }
        partial = ""
        heard = false
        val sec = String.format(java.util.Locale.FRANCE, "%.1f", audio.size / SAMPLE_RATE.toFloat())
        if (live != null) onDiag("direct", "$liveName · écoute")
        onDiag("relecture", "$PARAKEET_NAME · relit $sec s" + if (engines.parakeetReady) "…" else " (attend son chargement)…")
        // Une « phrase » sans lettre (« . » sur un silence) n'est pas écrite.
        reading.addLast(reader.submit<String> {
            val t0 = System.nanoTime()
            val relu = transcribe(audio)
            val ms = (System.nanoTime() - t0) / 1_000_000
            choose(relu, direct).also { text ->
                android.util.Log.i("Touche", "dictée : $sec s relues → « $relu » en $ms ms" + if (text != relu) " ; direct gardé" else "")
                onDiag("relecture", if (text == relu) "$PARAKEET_NAME · $sec s relues en $ms ms"
                    else "$liveName gardé : $PARAKEET_NAME n'a rendu que ${words(relu)} mots sur ${words(direct)} ($ms ms)")
            }
        } to direct.takeIf { it != "…" }.orEmpty())
        sendPartial()
    }

    /**
     * La relecture de Parakeet, sauf si elle a nettement moins de mots que le direct de Kroko
     * (moins des trois quarts) : elle a alors sans doute manqué un passage, on garde le direct,
     * avec une majuscule et un point.
     */
    private fun choose(relu: String, direct: String): String {
        if (live == null || direct.isBlank() || words(relu) * 4 >= words(direct) * 3) return relu
        val d = direct.trim().replaceFirstChar { it.uppercase() }
        return if (d.last() in ".!?…") d else "$d."
    }

    private fun transcribe(raw: FloatArray): String {
        // Un seul gain pour toute la phrase (crête ramenée à 0,5, au plus ×30) : un son très faible
        // est remonté sans les variations d'un gain automatique, qui gênent Parakeet.
        var peak = 0f
        for (v in raw) peak = maxOf(peak, kotlin.math.abs(v))
        val gain = (0.5f / maxOf(peak, 1e-4f)).coerceIn(1f, 30f)
        val samples = if (gain == 1f) raw else FloatArray(raw.size) { raw[it] * gain }
        val r = engines.parakeet()
        val s = r.createStream()
        try {
            s.acceptWaveform(samples, SAMPLE_RATE)
            r.decode(s)
            return r.getResult(s).text.trim()
        } finally { s.release() }
    }

    override fun close() {
        reader.shutdown()
        // Une relecture en cours se termine (Parakeet ne s'interrompt pas) avant de libérer.
        reader.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS)
        stream?.release(); stream = null; vad.release()
    }

    companion object {
        const val WINDOW = 512
        const val PARAKEET_NAME = "Parakeet v3"
    }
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

package com.didyme.touche.moteurs

import com.didyme.touche.L
import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.util.Log

/**
 * Les moteurs (Bergamot, Kroko, Parakeet) dans leur propre processus, `:moteurs` : la frappe ne
 * ralentit jamais, et si la mémoire manque, c'est ce processus qu'Android arrête, pas le clavier.
 * Échanges par messages ([Msg]) ; tout s'exécute sur un seul fil. Les modèles se libèrent après
 * [IDLE_MS] sans usage.
 */
class EngineService : Service() {
    private val thread = HandlerThread("moteurs").apply { start() }
    private lateinit var handler: Handler
    private val translator by lazy { Translator(this) }
    private val recognizers by lazy { Recognizers(this) }
    private var dictation: Dictation? = null
    /** Dictée toujours prête : la langue dont Kroko reste en mémoire. */
    private var keepLang: String? = null
    private val release = Runnable { translator.unload(); dictation?.close(); dictation = null; recognizers.close(keep = keepLang) }

    /** Gemma a son propre fil : son chargement (plusieurs secondes) ne bloque ni la dictée ni la traduction. */
    private val gemmaThread = HandlerThread("gemma").apply { start() }
    private val gemma = Handler(gemmaThread.looper)
    private val rewriter by lazy { Rewriter(this) }
    /** Gemma (≈ 2 Go) part 5 min après le dernier usage. */
    private val releaseGemma = Runnable { rewriter.close() }

    override fun onCreate() {
        super.onCreate()
        handler = object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) {
                removeCallbacks(release)
                try { handle(msg) } catch (e: Throwable) {
                    Log.w("Touche", "moteurs", e)
                    reply(msg, Msg.ERROR, Bundle().apply { putInt("seq", msg.arg1); putString("error", e.message ?: e.toString()) })
                }
                postDelayed(release, IDLE_MS)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = Messenger(handler).binder

    override fun onDestroy() { release.run(); gemma.post(releaseGemma); thread.quitSafely(); gemmaThread.quitSafely(); super.onDestroy() }

    private fun reply(msg: Message, what: Int, data: Bundle) {
        val m = Message.obtain(null, what, msg.arg1, 0).apply { this.data = data }
        try { msg.replyTo?.send(m) } catch (_: Exception) {}
    }

    private var client: Messenger? = null

    private fun handle(msg: Message) {
        val d = msg.data
        when (msg.what) {
            Msg.TRANSLATE -> {
                val src = d.getString("src")!!; val tgt = d.getString("tgt")!!
                val missing = translator.missing(src, tgt, Models.installed(this))
                if (missing.isNotEmpty()) return reply(msg, Msg.MISSING, Bundle().apply { putStringArray("ids", missing.toTypedArray()) })
                val text = d.getString("text")!!
                val parts = Translator.sentences(text)
                // Les phrases sont traduites sans leurs espaces ; on les remet.
                val out = translator.translate(parts.map { it.trim() }, src, tgt)
                val joined = parts.zip(out).joinToString("") { (p, t) -> (if (p.startsWith(' ')) " " else "") + t + (if (p.endsWith(' ') || p.endsWith('\n')) p.takeLastWhile { it.isWhitespace() } else "") }
                reply(msg, Msg.TRANSLATED, Bundle().apply { putString("text", joined) })
            }
            Msg.DICT_START -> {
                dictation?.close()
                val lang = d.getString("lang")!!
                val needed = Catalog.dictation(Catalog.get(this), lang)
                val missing = needed.filterNot { it in Models.installed(this) }
                if (missing.isNotEmpty()) return reply(msg, Msg.MISSING, Bundle().apply { putStringArray("ids", missing.toTypedArray()) })
                client = msg.replyTo
                val c = client
                fun send(what: Int, text: String) = try { c?.send(Message.obtain(null, what).apply { data = Bundle().apply { putString("text", text) } }) } catch (_: Exception) {}
                // Parakeet (le plus long) se charge à part ; Kroko suffit pour commencer à écrire.
                val t0 = System.nanoTime()
                fun diag(key: String, text: String) = try { c?.send(Message.obtain(null, Msg.DIAG).apply { data = Bundle().apply { putString("key", key); putString("text", text) } }) } catch (_: Exception) {}
                // Le temps passé dans la file : une préparation (Kroko) en cours fait attendre la dictée.
                val queued = android.os.SystemClock.uptimeMillis() - msg.`when`
                dictation = Dictation(this, recognizers, lang, { send(Msg.PARTIAL, it) }, { send(Msg.FINAL, it) }, ::diag, queued)
                recognizers.preloadParakeet()
                Log.i("Touche", "dictée : prête (Kroko ${if (dictation!!.hasLive) "chargé" else "absent"}) en ${(System.nanoTime() - t0) / 1_000_000} ms")
                reply(msg, Msg.READY, Bundle().apply { putBoolean("live", dictation!!.hasLive) })
            }
            Msg.DICT_AUDIO -> dictation?.accept(d.getFloatArray("pcm")!!)
            Msg.DICT_STOP -> {
                dictation?.finish(); dictation?.close(); dictation = null
                reply(msg, Msg.DONE, Bundle())
            }
            Msg.RESET -> { Lend.forget(); release.run(); gemma.post(releaseGemma) }
            // Le message d'origine est recyclé au retour de handleMessage : le fil de Gemma travaille sur une copie.
            Msg.REWRITE_PREPARE -> onGemma(msg) { m ->
                if (rewriter.gpuInterrupted()) return@onGemma reply(m, Msg.REWRITE_ERROR, Bundle().apply {
                    putString("error", L("La première préparation du GPU a été interrompue par le pilote graphique. Réessayez : c'est réglé.", "The graphics driver interrupted the GPU's first preparation. Try again: it is fixed now."))
                })
                rewriter.prepare(m.data.getBoolean("gpu"))
                reply(m, Msg.REWRITE_READY, Bundle().apply { putString("unit", rewriter.unit) })
            }
            Msg.REWRITE -> onGemma(msg) { m ->
                val t0 = System.nanoTime()
                val data = m.data
                var last = 0L
                val text = data.getString("text")!!
                val message = data.getString("to")?.let { Rewriter.translation(text, data.getString("from"), it) }
                    ?: Rewriter.message(text, data.getString("instruction")!!, data.getString("lang"))
                val out = rewriter.rewrite(text, message, data.getInt("variant"), data.getBoolean("gpu")) { partial ->
                    // Au plus un envoi toutes les 50 ms : le clavier n'a pas à tout redessiner à chaque jeton.
                    val now = System.nanoTime()
                    if (now - last > 50_000_000L) { last = now; reply(m, Msg.REWRITE_PARTIAL, Bundle().apply { putString("text", partial); putString("unit", rewriter.unit) }) }
                }
                reply(m, Msg.REWRITE_DONE, Bundle().apply { putString("text", out); putString("unit", rewriter.unit); putLong("ms", (System.nanoTime() - t0) / 1_000_000) })
            }
            Msg.REWRITE_STOP -> rewriter.cancel()
            Msg.ASK -> onGemma(msg) { m ->
                val t0 = System.nanoTime()
                val data = m.data
                var last = 0L
                val out = rewriter.ask(data.getString("question")!!, data.getString("attached"), data.getString("attachedName") ?: "",
                    data.getBoolean("fresh"), data.getBoolean("brief"), data.getString("date"), data.getBoolean("gpu")) { partial ->
                    val now = System.nanoTime()
                    if (now - last > 50_000_000L) { last = now; reply(m, Msg.REWRITE_PARTIAL, Bundle().apply { putString("text", partial); putString("unit", rewriter.unit) }) }
                }
                // Seulement des durées dans le journal : ni la question, ni la réponse.
                Log.i("Touche", "question : réponse en ${(System.nanoTime() - t0) / 1_000_000} ms (${out.length} caractères)")
                reply(m, Msg.REWRITE_DONE, Bundle().apply { putString("text", out); putString("unit", rewriter.unit); putLong("ms", (System.nanoTime() - t0) / 1_000_000) })
            }
            // Sur le fil de Gemma, après une éventuelle réponse en cours (déjà interrompue par REWRITE_STOP).
            Msg.ASK_END -> gemma.post { rewriter.endAsk() }
            Msg.PREWARM -> {
                // Sans langue : fin de « toujours prête ».
                val lang = d.getString("lang") ?: run { keepLang = null; return }
                keepLang = lang.takeIf { d.getBoolean("keep") }
                if ("kroko-$lang" in Models.installed(this)) {
                    val t0 = System.nanoTime()
                    recognizers.kroko(lang)
                    Log.i("Touche", "dictée : Kroko préparé d'avance en ${(System.nanoTime() - t0) / 1_000_000} ms")
                }
            }
        }
    }

    /** Exécute [work] sur le fil de Gemma ; une erreur est renvoyée au clavier. */
    private fun onGemma(msg: Message, work: (Message) -> Unit) {
        val m = Message.obtain(msg)
        gemma.post {
            gemma.removeCallbacks(releaseGemma)
            try {
                // Celui de la puce d'IA est là, mais elle l'a refusé : c'est l'ordinaire qui manque.
                if (rewriter.missing()) reply(m, Msg.MISSING, Bundle().apply {
                    putStringArray("ids", arrayOf(if (Gemma.installed(this@EngineService)) Gemma.MODEL else Gemma.toInstall(this@EngineService)))
                })
                else work(m)
            } catch (e: Throwable) {
                Log.w("Touche", "reformulation", e)
                reply(m, Msg.REWRITE_ERROR, Bundle().apply { putString("error", e.message ?: e.toString()) })
            }
            gemma.postDelayed(releaseGemma, GEMMA_IDLE_MS)
        }
    }

    /**
     * Les modèles restent en mémoire 10 min après le dernier usage : la dictée suivante démarre
     * aussitôt. Kroko de [keepLang], lui, reste tant que le clavier le demande.
     */
    companion object {
        const val IDLE_MS = 10 * 60_000L
        const val GEMMA_IDLE_MS = 5 * 60_000L
    }
}

/** Les messages entre le clavier et `:moteurs`. arg1 = numéro de requête (traduction). */
object Msg {
    const val TRANSLATE = 1
    const val DICT_START = 2
    const val DICT_AUDIO = 3
    const val DICT_STOP = 4
    const val RESET = 5
    const val PREWARM = 6
    const val REWRITE_PREPARE = 7
    const val REWRITE = 8
    const val REWRITE_STOP = 9
    const val TRANSLATED = 10
    const val MISSING = 11
    const val ERROR = 12
    const val READY = 13
    const val PARTIAL = 14
    const val FINAL = 15
    const val DONE = 16
    const val REWRITE_READY = 17
    const val REWRITE_PARTIAL = 18
    const val REWRITE_DONE = 19
    const val REWRITE_ERROR = 20
    const val DIAG = 21
    /** Une question à Gemma ; la réponse revient comme une reformulation (PARTIAL, DONE, ERROR). */
    const val ASK = 22
    /** L'Aide IA est fermée : la conversation est oubliée. */
    const val ASK_END = 23
}

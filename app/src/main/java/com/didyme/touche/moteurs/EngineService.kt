package com.didyme.touche.moteurs

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.didyme.reserve.client.Reserve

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

    override fun onDestroy() { release.run(); thread.quitSafely(); super.onDestroy() }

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
                val missing = translator.missing(src, tgt, Reserve.installed(this))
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
                val missing = needed.filterNot { it in Reserve.installed(this) }
                if (missing.isNotEmpty()) return reply(msg, Msg.MISSING, Bundle().apply { putStringArray("ids", missing.toTypedArray()) })
                client = msg.replyTo
                val c = client
                fun send(what: Int, text: String) = try { c?.send(Message.obtain(null, what).apply { data = Bundle().apply { putString("text", text) } }) } catch (_: Exception) {}
                // Parakeet (le plus long) se charge à part ; Kroko suffit pour commencer à écrire.
                val t0 = System.nanoTime()
                dictation = Dictation(this, recognizers, lang, { send(Msg.PARTIAL, it) }, { send(Msg.FINAL, it) })
                recognizers.preloadParakeet()
                Log.i("Touche", "dictée : prête (Kroko ${if (dictation!!.hasLive) "chargé" else "absent"}) en ${(System.nanoTime() - t0) / 1_000_000} ms")
                reply(msg, Msg.READY, Bundle().apply { putBoolean("live", dictation!!.hasLive) })
            }
            Msg.DICT_AUDIO -> dictation?.accept(d.getFloatArray("pcm")!!)
            Msg.DICT_STOP -> {
                dictation?.finish(); dictation?.close(); dictation = null
                reply(msg, Msg.DONE, Bundle())
            }
            Msg.RESET -> { Lend.forget(); release.run() }
            Msg.PREWARM -> {
                // Sans langue : fin de « toujours prête ».
                val lang = d.getString("lang") ?: run { keepLang = null; return }
                keepLang = lang.takeIf { d.getBoolean("keep") }
                if ("kroko-$lang" in Reserve.installed(this)) {
                    val t0 = System.nanoTime()
                    recognizers.kroko(lang)
                    Log.i("Touche", "dictée : Kroko préparé d'avance en ${(System.nanoTime() - t0) / 1_000_000} ms")
                }
            }
        }
    }

    /**
     * Les modèles restent en mémoire 10 min après le dernier usage : la dictée suivante démarre
     * aussitôt. Kroko de [keepLang], lui, reste tant que le clavier le demande.
     */
    companion object { const val IDLE_MS = 10 * 60_000L }
}

/** Les messages entre le clavier et `:moteurs`. arg1 = numéro de requête (traduction). */
object Msg {
    const val TRANSLATE = 1
    const val DICT_START = 2
    const val DICT_AUDIO = 3
    const val DICT_STOP = 4
    const val RESET = 5
    const val PREWARM = 6
    const val TRANSLATED = 10
    const val MISSING = 11
    const val ERROR = 12
    const val READY = 13
    const val PARTIAL = 14
    const val FINAL = 15
    const val DONE = 16
}

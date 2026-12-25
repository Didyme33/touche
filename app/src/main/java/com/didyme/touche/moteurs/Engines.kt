package com.didyme.touche.moteurs

import com.didyme.touche.L
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger

/**
 * Côté clavier : parle au processus `:moteurs`. Les réponses arrivent sur le fil principal.
 * Lié à la demande, délié après quelques minutes sans usage (les moteurs libèrent alors la mémoire).
 */
class Engines(private val ctx: Context) {
    interface Listener {
        fun onTranslated(seq: Int, text: String) {}
        fun onMissing(ids: List<String>) {}
        fun onError(seq: Int, error: String) {}
        fun onReady(live: Boolean) {}
        fun onPartial(text: String) {}
        fun onFinal(text: String) {}
        /** Dictée : ce que fait chaque moteur ([key] : « direct », « parole », « relecture »). */
        fun onDiag(key: String, text: String) {}
        fun onDone() {}
        fun onRewriteReady() {}
        fun onRewrite(seq: Int, text: String, done: Boolean, ms: Long) {}
        fun onRewriteError(seq: Int, error: String) {}
    }

    var listener: Listener? = null
    /** Ce qui calcule pour Gemma (voir [Rewriter.unit]), connu dès qu'il est prêt. */
    var gemmaUnit: String? = null
        private set
    private val main = Handler(Looper.getMainLooper())
    private var service: Messenger? = null
    private var bound = false
    private val queue = ArrayList<Message>()
    /** Dictée toujours prête : on reste lié, pour que `:moteurs` garde Kroko. */
    private var keep = false
    private val unbind = Runnable { if (bound) { ctx.unbindService(conn); bound = false; service = null } }

    private val replies = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val l = listener ?: return
            val d = msg.data
            d.getString("unit")?.let { gemmaUnit = it }
            when (msg.what) {
                Msg.TRANSLATED -> l.onTranslated(msg.arg1, d.getString("text") ?: "")
                Msg.MISSING -> l.onMissing(d.getStringArray("ids")?.toList() ?: emptyList())
                Msg.ERROR -> l.onError(d.getInt("seq"), d.getString("error") ?: "")
                Msg.READY -> l.onReady(d.getBoolean("live"))
                Msg.PARTIAL -> l.onPartial(d.getString("text") ?: "")
                Msg.FINAL -> l.onFinal(d.getString("text") ?: "")
                Msg.DIAG -> l.onDiag(d.getString("key") ?: "", d.getString("text") ?: "")
                Msg.DONE -> l.onDone()
                Msg.REWRITE_READY -> l.onRewriteReady()
                Msg.REWRITE_PARTIAL -> l.onRewrite(msg.arg1, d.getString("text") ?: "", false, 0)
                Msg.REWRITE_DONE -> l.onRewrite(msg.arg1, d.getString("text") ?: "", true, d.getLong("ms"))
                Msg.REWRITE_ERROR -> l.onRewriteError(msg.arg1, d.getString("error") ?: "")
            }
        }
    })

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = Messenger(binder)
            queue.forEach { runCatching { service!!.send(it) } }
            queue.clear()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            // Processus arrêté (mémoire, plantage) : on se reliera à la prochaine demande. Rester lié ferait
            // attendre la relance d'Android, de plus en plus tardive après chaque arrêt.
            service = null
            if (bound) { runCatching { ctx.unbindService(this) }; bound = false }
            listener?.onError(0, L("Les moteurs ont été arrêtés par Android ; réessayez.", "Android stopped the engines; try again."))
        }
    }

    private fun send(what: Int, data: Bundle, seq: Int = 0) {
        main.removeCallbacks(unbind)
        if (!keep) main.postDelayed(unbind, 11 * 60_000L)
        val m = Message.obtain(null, what, seq, 0).apply { this.data = data; replyTo = replies }
        val s = service
        if (s != null) { runCatching { s.send(m) }; return }
        queue += m
        if (!bound) bound = ctx.bindService(Intent(ctx, EngineService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

    fun translate(seq: Int, text: String, src: String, tgt: String) =
        send(Msg.TRANSLATE, Bundle().apply { putString("text", text); putString("src", src); putString("tgt", tgt) }, seq)

    /**
     * Prépare le modèle du direct (Kroko) en arrière-plan, sans écouter. `keep` : il reste en
     * mémoire ensuite (dictée toujours prête) ; sinon il part après 10 min sans usage.
     */
    fun prewarm(lang: String, keep: Boolean) {
        this.keep = keep
        send(Msg.PREWARM, Bundle().apply { putString("lang", lang); putBoolean("keep", keep) })
    }

    /** Fin de « toujours prête » : les moteurs se libèrent après 10 min sans usage. */
    fun release() { keep = false; if (service != null) send(Msg.PREWARM, Bundle()) }

    fun startDictation(lang: String) = send(Msg.DICT_START, Bundle().apply { putString("lang", lang) })
    fun audio(pcm: FloatArray) = send(Msg.DICT_AUDIO, Bundle().apply { putFloatArray("pcm", pcm) })
    fun stopDictation() = send(Msg.DICT_STOP, Bundle())
    /** Charge Gemma en avance (à l'ouverture de l'Aide IA). */
    fun rewritePrepare(gpu: Boolean) = send(Msg.REWRITE_PREPARE, Bundle().apply { putBoolean("gpu", gpu) })

    /** Réécrit [text] selon [instruction], dans sa langue [lang] (voir [Rewriter.message]) ; la réponse arrive au fil de l'eau ([Listener.onRewrite]). */
    fun rewrite(seq: Int, text: String, instruction: String, lang: String?, variant: Int, gpu: Boolean) = send(Msg.REWRITE, Bundle().apply {
        putString("text", text); putString("instruction", instruction); putString("lang", lang); putInt("variant", variant); putBoolean("gpu", gpu)
    }, seq)

    /** Traduit [text] ; [from] (null : inconnue) et [to] : les noms des langues en français. Réponse par [Listener.onRewrite]. */
    fun translate(seq: Int, text: String, from: String?, to: String, gpu: Boolean) = send(Msg.REWRITE, Bundle().apply {
        putString("text", text); putString("from", from); putString("to", to); putBoolean("gpu", gpu)
    }, seq)

    /** Une question ; [attached] seulement avec la première ([fresh]). Réponse par [Listener.onRewrite]. */
    fun ask(seq: Int, question: String, attached: String?, attachedName: String, fresh: Boolean, brief: Boolean, date: String?, gpu: Boolean) =
        send(Msg.ASK, Bundle().apply {
            putString("question", question); putString("attached", attached); putString("attachedName", attachedName)
            putBoolean("fresh", fresh); putBoolean("brief", brief); putString("date", date); putBoolean("gpu", gpu)
        }, seq)

    fun askEnd() { if (service != null) send(Msg.ASK_END, Bundle()) }

    fun rewriteStop() { if (service != null) send(Msg.REWRITE_STOP, Bundle()) }

    /** Réserve a changé : les moteurs empruntent à nouveau. */
    fun reset() { if (service != null) send(Msg.RESET, Bundle()) }
}

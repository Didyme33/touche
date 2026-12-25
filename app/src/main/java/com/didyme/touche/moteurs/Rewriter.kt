package com.didyme.touche.moteurs

import com.didyme.touche.L
import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * La reformulation : Gemma 4 E2B (LiteRT-LM, comme les résumés de Verbatim), emprunté à Réserve.
 * Sur le CPU par défaut ; le GPU au choix. Appelé depuis un seul fil (celui de Gemma, dans
 * `:moteurs`) ; seul [cancel] vient d'ailleurs.
 */
class Rewriter(private val ctx: Context) {
    private var engine: Engine? = null
    private var gpu = false
    @Volatile private var current: Conversation? = null

    /** Préparation de LiteRT-LM, chez Touche (≈ 790 Mo) : hors du cache Android, vidé quand le stockage est plein. */
    private val cache get() = File(ctx.noBackupFilesDir, "litertlm-cache").apply { mkdirs() }

    /**
     * Témoin d'une préparation du GPU en cours : s'il existe encore au lancement suivant, le
     * processus a été tué net. Sur le Pixel, le pilote graphique Mali plante parfois une fois, à la
     * toute première préparation (protection mémoire de GrapheneOS) ; la fois suivante marche.
     */
    private val gpuMarker get() = File(ctx.noBackupFilesDir, "gemma-gpu-preparing")

    val loaded get() = engine != null

    /** Une préparation du GPU a été interrompue net (voir [gpuMarker]) ; le témoin est effacé. */
    fun gpuInterrupted(): Boolean = gpuMarker.exists().also { if (it) gpuMarker.delete() }

    /** Charge Gemma (rien si c'est déjà fait sur la même unité). */
    fun prepare(useGpu: Boolean) {
        if (engine != null && gpu == useGpu) return
        close()
        val m = Catalog.get(ctx).getValue(MODEL)
        val dir = Lend.dir(ctx, m, "Reformulation")
        purgeOtherUnit(useGpu)
        val t0 = System.nanoTime()
        if (useGpu) gpuMarker.writeText("1")
        try {
            engine = Engine(EngineConfig(
                modelPath = "$dir/${m.path("model")}",
                backend = if (useGpu) Backend.GPU() else Backend.CPU(threadCount = THREADS),
                maxNumTokens = CONTEXT,
                cacheDir = cache.absolutePath,
            )).apply { initialize() }
        } finally { gpuMarker.delete() }
        gpu = useGpu
        Log.i("Touche", "reformulation : Gemma ${if (useGpu) "GPU" else "CPU"} prêt en ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    /** Le cache de l'autre unité (GPU ou CPU) ne sert plus : jusqu'à 800 Mo libérés. */
    private fun purgeOtherUnit(useGpu: Boolean) {
        cache.listFiles()?.forEach { f -> if (f.name.endsWith(".xnnpack_cache") == useGpu) f.delete() }
    }

    /**
     * Réécrit [text] selon [message] (voir [message] et [translation]) ; [onText] reçoit le texte complet à chaque morceau.
     * [variant] > 0 : une autre version (tirage différent).
     */
    fun rewrite(text: String, message: String, variant: Int, onText: (String) -> Unit): String {
        val e = engine ?: error(L("Gemma n'est pas chargé", "Gemma is not loaded"))
        val config = ConversationConfig(
            systemInstruction = Contents.of(SYSTEM),
            samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = if (variant == 0) 0.4 else 0.8, seed = 1234 + variant * 7919),
            maxOutputToken = (text.length / 2 + 200).coerceAtMost(CONTEXT / 2),
        )
        return e.createConversation(config).use { conv ->
            current = conv
            val out = StringBuilder()
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            conv.sendMessageAsync(message, object : MessageCallback {
                override fun onMessage(message: Message) {
                    out.append(message.toString())
                    try { onText(clean(out.toString())) } catch (t: Throwable) { failure = t; conv.cancelProcess() }
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { if (failure == null) failure = throwable; done.countDown() }
            })
            done.await()
            current = null
            failure?.let { throw it }
            clean(out.toString())
        }
    }

    /**
     * Les questions : une conversation gardée tant que le panneau Demander est ouvert, pour que la
     * suite ne relise pas tout. Rien n'en est écrit nulle part.
     */
    private var asking: Conversation? = null

    /**
     * Répond à [question] ; [attached] (le texte joint) n'accompagne que la première question.
     * [fresh] : nouvelle conversation. [date] : la date du jour, en toutes lettres, ou null.
     */
    fun ask(question: String, attached: String?, attachedName: String, fresh: Boolean, brief: Boolean, date: String?, onText: (String) -> Unit): String {
        val e = engine ?: error(L("Gemma n'est pas chargé", "Gemma is not loaded"))
        if (fresh || asking == null) {
            endAsk()
            asking = e.createConversation(ConversationConfig(
                systemInstruction = Contents.of(askSystem(brief, date)),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.9, temperature = 0.5, seed = 4321),
                maxOutputToken = if (brief) BRIEF_TOKENS else DETAILED_TOKENS,
            ))
        }
        val conv = asking!!
        val prompt = if (attached != null) "Texte joint ($attachedName) :\n«\n$attached\n»\n\nQuestion : $question" else question
        current = conv
        val out = StringBuilder()
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        conv.sendMessageAsync(prompt, object : MessageCallback {
            override fun onMessage(message: Message) {
                out.append(message.toString())
                try { onText(plain(clean(out.toString()))) } catch (t: Throwable) { failure = t; conv.cancelProcess() }
            }
            override fun onDone() { done.countDown() }
            override fun onError(throwable: Throwable) { if (failure == null) failure = throwable; done.countDown() }
        })
        done.await()
        current = null
        // Interrompue, la conversation n'est plus sûre : la question suivante en ouvre une autre.
        failure?.let { endAsk(); throw it }
        return plain(clean(out.toString()))
    }

    fun endAsk() { asking?.close(); asking = null }

    fun cancel() { current?.cancelProcess() }

    fun close() { endAsk(); engine?.close(); engine = null }

    companion object {
        const val MODEL = "gemma-4-e2b-litert"
        /** Contexte : texte + réponse. Au moins 2 048 (en dessous, LiteRT-LM refuse d'allouer). */
        const val CONTEXT = 2048
        /** Au-delà, le texte ne tient pas avec sa réécriture dans le contexte. */
        const val MAX_CHARS = 2400
        const val THREADS = 4

        private val SYSTEM = """
            Tu aides à écrire des messages. On te donne une consigne et un texte.
            Réponds uniquement par le texte réécrit selon la consigne : pas de guillemets, pas de titre, pas de commentaire, pas d'explication.
            Écris dans la langue du texte, sauf si la consigne demande une autre langue.
            Garde le sens : une question reste une question, une demande reste une demande.
            Garde les noms, les chiffres, les dates et les liens exacts.
        """.trimIndent()

        const val BRIEF_TOKENS = 320
        const val DETAILED_TOKENS = 800

        private fun askSystem(brief: Boolean, date: String?) = buildString {
            append("Tu es un assistant intégré au clavier d'un téléphone. Tu fonctionnes sans Internet.\n")
            append("Réponds dans la langue de la question, directement, sans préambule ni formule de politesse.\n")
            append(if (brief) "Réponds brièvement : quelques phrases, moins de 100 mots, sauf si on te demande de rédiger un texte.\n"
                else "Réponds de façon complète mais claire, en moins de 350 mots.\n")
            append("Écris du texte simple, sans Markdown : ni astérisques, ni titres ; des tirets pour une liste.\n")
            append("Si on te demande de rédiger un message, réponds uniquement par ce message.\n")
            append("Si tu ne sais pas, ou si la question porte sur l'actualité, dis-le simplement : n'invente pas.")
            if (date != null) append("\nNous sommes le $date.")
        }

        /** Sans Markdown : Gemma met volontiers du gras et des titres malgré la consigne. */
        fun plain(s: String) = s
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace(Regex("(?m)^(\\s*)[*•]\\s+"), "$1- ")

        /** Les styles du panneau (libellé dans la langue de l'interface), et leur consigne à Gemma (en français). */
        val STYLES get() = linkedMapOf(
            L("Corriger", "Fix") to "Corrige l'orthographe, la grammaire, les accents et la ponctuation, sans changer les mots, le ton ni le sens.",
            L("Plus pro", "More formal") to "Réécris ce message dans un registre professionnel et courtois, clair et concis.",
            L("Plus court", "Shorter") to "Raccourcis ce message en gardant l'essentiel et le ton.",
            L("Chaleureux", "Warmer") to "Réécris ce message sur un ton chaleureux et amical, naturel.",
            L("Résumer", "Summarize") to "Résume ce texte en quelques phrases.",
        )

        /** Une consigne quelconque, puis le texte. */
        fun message(text: String, instruction: String) = "Consigne : $instruction\n\nTexte :\n$text"

        /**
         * Traduire [text], de [from] vers [to] (noms en français, en minuscules). La langue d'arrivée est redite après
         * le texte : sans cela, Gemma rendait telles quelles des phrases espagnoles, porté par ce qu'il venait de lire.
         */
        fun translation(text: String, from: String, to: String): String {
            fun vowel(s: String) = s.first() in "aeiou"
            val pair = (if (vowel(from)) "de l’$from" else "du $from") + " vers " + (if (vowel(to)) "l’$to" else "le $to")
            return "Consigne : Traduis ce message $pair. " +
                "Écris comme une personne dont c'est la langue maternelle : naturel et idiomatique, même ton et même registre " +
                "(un message familier reste familier). Garde la ponctuation, les emoji, les noms et les chiffres. " +
                "Réponds uniquement par la traduction.\n\nTexte en $from :\n$text\n\nTraduction en $to :"
        }

        /** Sans jetons de contrôle, ni guillemets autour de toute la réponse. */
        fun clean(out: String): String {
            var s = out
                .replace(Regex("<\\|channel>.*?<channel\\|>", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("<\\|[a-z_]+\\|?>|<[a-z_]+\\|>|<(start|end)_of_turn>"), "")
                .trim()
            for ((a, b) in listOf("«" to "»", "\"" to "\"", "“" to "”")) {
                if (s.length > 2 && s.startsWith(a) && s.endsWith(b) && s.indexOf(b, 1) == s.length - b.length) s = s.substring(a.length, s.length - b.length).trim()
            }
            return s
        }
    }
}

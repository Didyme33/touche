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
 * Sur le CPU par défaut ; le GPU au choix ; ou sur la puce d'IA d'un Tensor G6, si le Gemma fait pour
 * elle est là (voir [Gemma]). Si elle le refuse, le Gemma ordinaire prend la suite. Appelé depuis un seul fil (celui de Gemma, dans
 * `:moteurs`) ; seul [cancel] vient d'ailleurs.
 */
class Rewriter(private val ctx: Context) {
    private var engine: Engine? = null
    private var gpu = false
    /** Gemma est chargé sur la puce d'IA. */
    private var onChip = false
    /** Refusée par LiteRT-LM depuis le lancement de `:moteurs` : on ne la redemande pas. */
    private var chipRefused = false
    /** Une réponse est déjà sortie de la puce depuis le chargement. */
    private var chipProven = false
    private val guard by lazy { Gemma.guard(ctx) }
    @Volatile private var cancelled = false
    @Volatile private var current: Conversation? = null

    /** Préparation de LiteRT-LM, chez Touche (≈ 790 Mo) : hors du cache Android, vidé quand le stockage est plein. */
    private val cache get() = File(ctx.noBackupFilesDir, "litertlm-cache").apply { mkdirs() }

    /**
     * Témoin d'une préparation du GPU en cours : s'il existe encore au lancement suivant, le
     * processus a été tué net. Sur le Pixel, le pilote graphique Mali plante parfois une fois, à la
     * toute première préparation (protection mémoire de GrapheneOS) ; la fois suivante marche.
     */
    private val gpuMarker get() = File(ctx.noBackupFilesDir, "gemma-gpu-preparing")

    /** Ce qui calcule : « CPU », « GPU » ou « puce ». */
    val unit get() = if (onChip) CHIP_UNIT else if (gpu) "GPU" else "CPU"

    /** Le Gemma à charger, null s'il en manque un ; [another] : pour « Autre version ». */
    private fun chosen(another: Boolean) = Gemma.choose(Models.installed(ctx), !chipRefused && Gemma.chipOk(ctx), another)

    fun missing() = chosen(false) == null

    /** Une préparation du GPU a été interrompue net (voir [gpuMarker]) ; le témoin est effacé. */
    fun gpuInterrupted(): Boolean = gpuMarker.exists().also { if (it) gpuMarker.delete() }

    /** Charge Gemma (rien si c'est déjà fait sur la même unité). Un refus de la puce d'IA : le Gemma ordinaire. */
    fun prepare(useGpu: Boolean, another: Boolean = false) {
        val id = chosen(another) ?: error(L("Gemma n'est pas installé", "Gemma is not installed"))
        try { load(id, useGpu) } catch (e: Exception) {
            if (id != Gemma.CHIP) throw e
            refuse(e)
            load(chosen(false) ?: throw e, useGpu)
        }
    }

    private fun load(id: String, useGpu: Boolean) {
        val chip = id == Gemma.CHIP
        if (engine != null && onChip == chip && (chip || gpu == useGpu)) return
        close()
        val m = Catalog.get(ctx).getValue(id)
        val dir = Lend.dir(ctx, m, "Reformulation")
        if (!chip) purgeOtherUnit(useGpu)
        val t0 = System.nanoTime()
        if (chip) guard.starting() else if (useGpu) gpuMarker.writeText("1")
        try {
            engine = Engine(EngineConfig(
                modelPath = "$dir/${m.path("model")}",
                backend = when {
                    chip -> Backend.NPU(nativeLibraryDir = ctx.applicationInfo.nativeLibraryDir)
                    useGpu -> Backend.GPU()
                    else -> Backend.CPU(threadCount = THREADS)
                },
                // Le Gemma de la puce d'IA est préparé pour 4 096 jetons, sans autre choix.
                maxNumTokens = if (chip) 4096 else CONTEXT,
                cacheDir = (if (chip) File(cache, "puce").apply { mkdirs() } else cache).absolutePath,
            )).apply { initialize() }
        } finally { if (chip) guard.loaded() else gpuMarker.delete() }
        onChip = chip; chipProven = false
        gpu = useGpu
        Log.i("Touche", "reformulation : Gemma ($unit) prêt en ${(System.nanoTime() - t0) / 1_000_000} ms")
    }

    private fun refuse(e: Throwable) {
        Log.w("Touche", "reformulation : la puce d'IA refuse Gemma", e)
        chipRefused = true
        guard.passed()
        close()
    }

    /** [work], surveillé si c'est la première réponse de la puce d'IA depuis son chargement. */
    private fun guarded(work: () -> String): String {
        if (!onChip || chipProven) return work()
        guard.starting()
        // Rendue, annulée ou refusée : tout sauf un arrêt brutal du processus.
        return try { work().also { chipProven = true } } finally { guard.passed() }
    }

    /** La puce d'IA choisit elle-même ses mots : elle n'accepte pas ces réglages. */
    private fun sampler(temperature: Double, seed: Int) =
        if (onChip) null else SamplerConfig(topK = 40, topP = 0.9, temperature = temperature, seed = seed)

    /** Le cache de l'autre unité (GPU ou CPU) ne sert plus : jusqu'à 800 Mo libérés. */
    private fun purgeOtherUnit(useGpu: Boolean) {
        cache.listFiles()?.forEach { f -> if (f.isFile && f.name.endsWith(".xnnpack_cache") == useGpu) f.delete() }
    }

    /**
     * Réécrit [text] selon [message] (voir [message] et [translation]) ; [onText] reçoit le texte complet à chaque morceau.
     * [variant] > 0 : une autre version (tirage différent).
     */
    fun rewrite(text: String, message: String, variant: Int, useGpu: Boolean, onText: (String) -> Unit): String {
        prepare(useGpu, another = variant > 0)
        val chip = onChip
        cancelled = false
        return try { guarded { write(text, message, variant, onText) } } catch (e: Exception) {
            if (!chip || cancelled) throw e
            refuse(e)
            prepare(useGpu)
            write(text, message, variant, onText)
        }
    }

    private fun write(text: String, message: String, variant: Int, onText: (String) -> Unit): String {
        val e = engine ?: error(L("Gemma n'est pas chargé", "Gemma is not loaded"))
        val config = ConversationConfig(
            systemInstruction = Contents.of(SYSTEM),
            samplerConfig = sampler(if (variant == 0) 0.4 else 0.8, 1234 + variant * 7919),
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
    fun ask(question: String, attached: String?, attachedName: String, fresh: Boolean, brief: Boolean, date: String?, useGpu: Boolean, onText: (String) -> Unit): String {
        // Une conversation ouverte garde son Gemma, même si un autre vient d'arriver.
        if (fresh || asking == null) prepare(useGpu)
        val chip = onChip
        cancelled = false
        return try { guarded { answer(question, attached, attachedName, fresh, brief, date, onText) } } catch (e: Exception) {
            if (!chip || cancelled) throw e
            refuse(e)
            // La suite d'un échange est perdue avec la puce : la question suivante en ouvrira un autre.
            if (!fresh) throw e
            prepare(useGpu)
            answer(question, attached, attachedName, true, brief, date, onText)
        }
    }

    private fun answer(question: String, attached: String?, attachedName: String, fresh: Boolean, brief: Boolean, date: String?, onText: (String) -> Unit): String {
        val e = engine ?: error(L("Gemma n'est pas chargé", "Gemma is not loaded"))
        if (fresh || asking == null) {
            endAsk()
            asking = e.createConversation(ConversationConfig(
                systemInstruction = Contents.of(askSystem(brief, date)),
                samplerConfig = sampler(0.5, 4321),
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

    fun cancel() { cancelled = true; current?.cancelProcess() }

    fun close() { endAsk(); engine?.close(); engine = null; onChip = false }

    companion object {
        /** [unit] quand Gemma tourne sur la puce d'IA. */
        const val CHIP_UNIT = "puce"
        /** Contexte : texte + réponse. Au moins 2 048 (en dessous, LiteRT-LM refuse d'allouer). */
        const val CONTEXT = 2048
        /** Au-delà, le texte ne tient pas avec sa réécriture dans le contexte. */
        const val MAX_CHARS = 2400
        const val THREADS = 4

        /**
         * Gemma vaut Bergamot dans ce sens. Pas en tchèque, en slovaque ni vers l'ukrainien : mesuré le 25/12/2026 sur
         * PC (12 phrases FLEURS par sens, chrF), il y perd 6 à 22 points et fait des contresens.
         */
        fun suits(src: String, tgt: String) = src !in WEAK && tgt !in WEAK && tgt != "uk"
        private val WEAK = setOf("cs", "sk")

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

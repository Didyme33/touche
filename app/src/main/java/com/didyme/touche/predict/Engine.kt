package com.didyme.touche.predict

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * Charge les dictionnaires une fois par processus, hors du fil principal, et garde les mots
 * appris. Partagé par le clavier et l'écran des réglages.
 */
object Engine {
    /** Langues embarquées, la première est la langue principale. */
    val LANGS = listOf("fr", "en")

    @Volatile var suggest: Suggest? = null
        private set
    /** Appelé (sur le fil de chargement) quand les dictionnaires sont prêts. */
    @Volatile var onReady: (() -> Unit)? = null
    val user = UserWords()

    private var store: UserStore? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "touche-dict").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var started = false
    private var savedChanges = 0

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        io.execute {
            store = UserStore(app).also { it.load(user) }
            savedChanges = user.changes
            val s = Suggest(LANGS.map { open(app, it) }, user)
            suggest = s
            onReady?.invoke()
            // Pour le geste : les mots à apostrophe, repérés d'avance (20 à 30 ms par langue).
            s.dicts.forEach { it.apostropheNodes }
        }
    }

    /**
     * Le dictionnaire est recopié de l'APK (où il est compressé) vers un fichier, puis projeté en
     * mémoire : rien n'est chargé dans le tas, le système ne garde en RAM que les pages lues.
     */
    private fun open(ctx: Context, lang: String): Dictionary {
        val dir = File(ctx.noBackupFilesDir, "dict").apply { mkdirs() }
        val stamp = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
        val f = File(dir, "$lang-$stamp.dict")
        if (!f.exists()) {
            dir.listFiles { x -> x.name.startsWith("$lang-") }?.forEach { it.delete() }
            val tmp = File(dir, "$lang.tmp")
            ctx.assets.open("dict/$lang.dict").use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 16) } }
            tmp.renameTo(f)
        }
        RandomAccessFile(f, "r").use { raf ->
            val buf = raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
            return Dictionary(buf, lang)
        }
    }

    /** Enregistre les mots appris s'ils ont changé (en arrière-plan). */
    fun saveUser() {
        if (user.changes == savedChanges) return
        savedChanges = user.changes
        io.execute { store?.save(user) }
    }

    fun clearUser() {
        user.clear()
        savedChanges = user.changes
        io.execute { store?.save(user) }
    }
}

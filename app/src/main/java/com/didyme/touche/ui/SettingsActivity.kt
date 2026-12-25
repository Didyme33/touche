package com.didyme.touche.ui

import com.didyme.touche.L
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.didyme.touche.BuildConfig
import com.didyme.touche.R
import com.didyme.touche.bench.Bench
import com.didyme.touche.ime.KeyboardTheme
import com.didyme.touche.ime.Prefs
import com.didyme.touche.predict.Engine
import java.util.Locale

/** L'app : activer le clavier, le régler, et lire le banc de fluidité. */
class SettingsActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }


    private lateinit var prefs: Prefs
    private lateinit var report: TextView
    private val refresh = object : Runnable {
        override fun run() {
            report.text = buildReport()
            report.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)
        report = findViewById(R.id.report)

        findViewById<TextView>(R.id.subtitle).text = L("Clavier hors ligne · ", "Offline keyboard · ") + BuildConfig.VERSION_NAME
        buildHome()
        findViewById<View>(R.id.pageBack).setOnClickListener { home() }
        // Le Labo (banc de fluidité, carnet des ratés) ne s'affiche pas : appui long sur la version.
        findViewById<TextView>(R.id.versionRow).apply {
            text = "Touche ${BuildConfig.VERSION_NAME} · " + if (BuildConfig.AUTONOMOUS) L("version autonome", "standalone version") else L("avec Réserve", "with Réserve")
            setOnLongClickListener { open(Section.LAB); true }
        }
        savedInstanceState?.getString(KEY_SECTION)?.let { n -> Section.entries.firstOrNull { it.name == n } }?.let(::open)
        findViewById<TextView>(R.id.enable).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<TextView>(R.id.pick).setOnClickListener {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }

        bindSwitch(R.id.vibrate, prefs.vibrate) { prefs.vibrate = it }
        bindSwitch(R.id.sound, prefs.sound) { prefs.sound = it }
        bindSwitch(R.id.autoCaps, prefs.autoCaps) { prefs.autoCaps = it }
        bindSwitch(R.id.preview, prefs.preview) { prefs.preview = it }
        bindSwitch(R.id.suggestions, prefs.suggestions) { prefs.suggestions = it }
        bindSwitch(R.id.autoCorrect, prefs.autoCorrect) { prefs.autoCorrect = it }
        bindSwitch(R.id.doubleSpace, prefs.doubleSpacePeriod) { prefs.doubleSpacePeriod = it }
        bindSwitch(R.id.learn, prefs.learn) { prefs.learn = it }
        bindSwitch(R.id.gestures, prefs.gestures) { prefs.gestures = it }
        bindSwitch(R.id.gestureTrace, prefs.gestureTrace) { prefs.gestureTrace = it }
        bindSwitch(R.id.gesturePreview, prefs.gesturePreview) { prefs.gesturePreview = it }
        bindSwitch(R.id.gestureDelete, prefs.gestureDeleteWord) { prefs.gestureDeleteWord = it }
        bindSwitch(R.id.fastScreen, prefs.fastScreen) { prefs.fastScreen = it }
        bindSwitch(R.id.clipHistory, prefs.clipHistory) { prefs.clipHistory = it }
        bindSwitch(R.id.gifColon, prefs.gifColonOnly) { prefs.gifColonOnly = it }
        bindSwitch(R.id.micInStrip, prefs.micInStrip) { prefs.micInStrip = it }
        bindSwitch(R.id.dictationReady, prefs.dictationReady) { prefs.dictationReady = it }
        bindSwitch(R.id.dictationDiag, prefs.dictationDiag) { prefs.dictationDiag = it }
        bindSwitch(R.id.rewriteGpu, prefs.rewriteGpu) { prefs.rewriteGpu = it }
        bindSwitch(R.id.translateGemma, prefs.translateGemma) { prefs.translateGemma = it }
        bindSwitch(R.id.askDetailed, prefs.askDetailed) { prefs.askDetailed = it }
        bindSwitch(R.id.askDate, prefs.askDate) { prefs.askDate = it }
        findViewById<TextView>(R.id.rewriteClearCache).setOnClickListener {
            java.io.File(noBackupFilesDir, "litertlm-cache").deleteRecursively()
            updateRewrite()
        }
        findViewById<TextView>(R.id.rewriteClearRecent).setOnClickListener { prefs.rewriteRecent = emptyList(); updateRewrite() }
        findViewById<TextView>(R.id.openReserve).setOnClickListener {
            if (com.didyme.touche.BuildConfig.AUTONOMOUS) manageModels()
            else packageManager.getLaunchIntentForPackage(com.didyme.reserve.client.Reserve.PACKAGE)?.let { startActivity(it) }
        }
        com.didyme.touche.gif.Media.loadClips(this)
        findViewById<TextView>(R.id.clearClips).setOnClickListener {
            com.didyme.touche.gif.Media.clips.clear()
            com.didyme.touche.gif.Media.saveClips()
        }
        findViewById<TextView>(R.id.manageGifs).setOnClickListener {
            startActivity(Intent(this, GifsActivity::class.java))
        }
        bindSwitch(R.id.missTouches, prefs.missTouches) { prefs.missTouches = it }
        val missLog = findViewById<Switch>(R.id.missLog)
        missLog.isChecked = prefs.missLog
        missLog.setOnCheckedChangeListener { _, v ->
            prefs.missLog = v
            // Éteindre propose d'effacer ce qui a été noté.
            if (!v) Thread {
                val n = com.didyme.touche.ime.Carnet.get(this).size()
                if (n > 0) runOnUiThread {
                    android.app.AlertDialog.Builder(this)
                        .setMessage(L("Effacer les $n ratés notés ?", "Clear the $n logged misses?"))
                        .setPositiveButton(L("Effacer", "Clear")) { _, _ -> clearMisses() }
                        .setNegativeButton(L("Garder", "Keep"), null)
                        .show()
                }
            }.start()
        }
        findViewById<TextView>(R.id.missOpen).setOnClickListener { startActivity(Intent(this, CarnetActivity::class.java)) }
        findViewById<TextView>(R.id.missExport).setOnClickListener { CarnetActivity.export(this) }
        findViewById<TextView>(R.id.missClear).setOnClickListener { clearMisses() }
        findViewById<TextView>(R.id.manageStickers).setOnClickListener {
            startActivity(Intent(this, GifsActivity::class.java).putExtra(GifsActivity.EXTRA_STICKERS, true))
        }
        Engine.start(this)
        findViewById<TextView>(R.id.forget).setOnClickListener {
            Engine.clearUser()
            updateLearned()
        }

        val heightLabel = findViewById<TextView>(R.id.heightLabel)
        val height = findViewById<SeekBar>(R.id.height)
        height.max = Prefs.KEY_HEIGHT_MAX - Prefs.KEY_HEIGHT_MIN
        height.progress = prefs.keyHeightDp - Prefs.KEY_HEIGHT_MIN
        heightLabel.text = L("Hauteur des touches : ", "Key height: ") + "${prefs.keyHeightDp} dp"
        height.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                heightLabel.text = L("Hauteur des touches : ", "Key height: ") + "${p + Prefs.KEY_HEIGHT_MIN} dp"
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) { prefs.keyHeightDp = s.progress + Prefs.KEY_HEIGHT_MIN; refreshLook() }
        })

        val theme = findViewById<RadioGroup>(R.id.theme)
        theme.check(
            when (prefs.theme) {
                Prefs.THEME_LIGHT -> R.id.themeLight
                Prefs.THEME_DARK -> R.id.themeDark
                else -> R.id.themeSystem
            }
        )
        theme.setOnCheckedChangeListener { _, id ->
            prefs.theme = when (id) {
                R.id.themeLight -> Prefs.THEME_LIGHT
                R.id.themeDark -> Prefs.THEME_DARK
                else -> Prefs.THEME_SYSTEM
            }
            refreshLook()
        }

        // Langue de l'interface : « Téléphone » dit ce qu'il donne ici (FR ou EN).
        findViewById<RadioButton>(R.id.uiLangAuto).text = getString(R.string.ui_lang_phone) + if (com.didyme.touche.Lang.system() == "fr") " · FR" else " · EN"
        val uiLang = findViewById<RadioGroup>(R.id.uiLang)
        uiLang.check(when (com.didyme.touche.Lang.parse(prefs.uiLang)) {
            com.didyme.touche.Lang.Choice.FR -> R.id.uiLangFr
            com.didyme.touche.Lang.Choice.EN -> R.id.uiLangEn
            else -> R.id.uiLangAuto
        })
        uiLang.setOnCheckedChangeListener { _, id ->
            val code = when (id) { R.id.uiLangFr -> "fr"; R.id.uiLangEn -> "en"; else -> "auto" }
            if (code != prefs.uiLang) { prefs.uiLang = code; recreate() }
        }

        bindLook()

        findViewById<TextView>(R.id.openTry).setOnClickListener {
            startActivity(Intent(this, TryActivity::class.java))
        }
        findViewById<TextView>(R.id.copy).setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(L("Rapport Touche", "Touche report"), buildReport()))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, L("Rapport copié", "Report copied"), Toast.LENGTH_SHORT).show()
        }
        findViewById<TextView>(R.id.clear).setOnClickListener {
            Bench.clear()
            report.text = buildReport()
        }
        findViewById<TextView>(R.id.privacy).text = privacyText()
    }

    /** Un groupe de boutons radio lié à une préférence : [items] = (bouton, valeur). */
    private fun <T> bindRadio(group: Int, items: List<Pair<Int, T>>, current: T, set: (T) -> Unit) {
        val g = findViewById<RadioGroup>(group)
        g.check(items.firstOrNull { it.second == current }?.first ?: items.first().first)
        g.setOnCheckedChangeListener { _, id -> items.firstOrNull { it.first == id }?.let { set(it.second) } }
    }

    /** La section Apparence : de vraies captures du clavier à choisir. Le clavier suit en direct. */
    private fun bindLook() {
        findViewById<TextView>(R.id.lookTry).setOnClickListener { startActivity(Intent(this, TryActivity::class.java)) }
        bindRadio(R.id.letterSize, listOf(R.id.sizeSmall to 0, R.id.sizeNormal to 1, R.id.sizeLarge to 2), prefs.letterSize) { prefs.letterSize = it; refreshLook() }
        bindSwitch(R.id.digits, prefs.digits) { prefs.digits = it; refreshLook() }
        updateAccents()
        // Les tailles des vignettes ne sont connues qu'après la mise en page.
        findViewById<View>(R.id.paletteGrid).post { refreshLook() }
    }

    private val shot by lazy { KeyboardShot(this) }

    private fun look(palette: String = prefs.palette, style: String = prefs.keyStyle, radius: Int = prefs.keyRadius, font: String = prefs.keyFont) =
        KeyboardShot.Look(palette, KeyboardTheme.isDark(this, prefs.theme), prefs.accent, style, radius, font, prefs.letterSize, prefs.digits)

    /** Les captures se dessinent sur ce fil : le toucher reste immédiat, les images suivent. */
    private val lookExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val lookGen = java.util.concurrent.atomic.AtomicInteger()
    private var grids: List<TileGrid<*>> = emptyList()

    /** Redessine l'aperçu et toutes les vignettes avec les réglages du moment. */
    private fun refreshLook() {
        val box = findViewById<android.widget.LinearLayout>(R.id.paletteGrid)
        if (box.width == 0) return
        val w = resources.displayMetrics.widthPixels
        val kh = prefs.keyHeightDp
        val preview = findViewById<android.widget.ImageView>(R.id.lookPreview)
        // L'aperçu a ses marges propres (il est collé en haut de la page Apparence).
        val pw = preview.width.takeIf { it > 0 } ?: (preview.parent as View).let { it.width - it.paddingLeft - it.paddingRight }
        val first = grids.isEmpty()
        if (first) {
            preview.clipToOutline = true
            preview.outlineProvider = rounded(12f)
            grids = listOf(
                TileGrid(R.id.paletteGrid, 2, PALETTES, KeyboardShot.FULL, { prefs.palette }, { look(palette = it) },
                    enabled = { it != "fond" || Build.VERSION.SDK_INT >= 31 }) { prefs.palette = it; prefs.accent = "auto"; updateAccents() },
                TileGrid(R.id.styleGrid, 3, STYLES, KeyboardShot.CORNER, { prefs.keyStyle }, { look(style = it) }) { prefs.keyStyle = it },
                TileGrid(R.id.radiusGrid, 3, RADII, KeyboardShot.CORNER, { prefs.keyRadius }, { look(radius = it) }) { prefs.keyRadius = it },
                TileGrid(R.id.fontGrid, 2, FONTS, KeyboardShot.ROW, { prefs.keyFont }, { look(font = it) }) { prefs.keyFont = it },
            )
            // L'aperçu tout de suite, pour que la page ne saute pas.
            preview.setImageBitmap(shot.render(look(), kh, w, pw.toFloat() / w))
        }
        for (g in grids) g.select()
        // Les apparences se lisent ici ; le dessin se fait sur l'autre fil, aperçu d'abord.
        val jobs = ArrayList<Pair<android.widget.ImageView, () -> android.graphics.Bitmap>>()
        if (!first) { val l = look(); jobs += preview to { shot.render(l, kh, w, pw.toFloat() / w) } }
        for (g in grids) jobs += g.jobs(kh, w)
        val gen = lookGen.incrementAndGet()
        lookExec.execute {
            val t0 = System.nanoTime()
            for ((iv, job) in jobs) {
                if (lookGen.get() != gen) return@execute
                val b = job()
                runOnUiThread { if (lookGen.get() == gen) iv.setImageBitmap(b) }
            }
            android.util.Log.i("Touche", "réglages : ${jobs.size} captures en ${(System.nanoTime() - t0) / 1_000_000} ms")
        }
    }

    override fun onDestroy() {
        lookExec.shutdownNow()
        super.onDestroy()
    }

    /** Une option à vignette : valeur, nom, précision (ou null). */
    private class Opt<T>(val value: T, val name: String, val note: String? = null)

    // --- Rubriques --------------------------------------------------------------------------
    //
    // L'accueil liste les rubriques avec leur état en une ligne ; chacune ouvre sa page (un bloc
    // de activity_settings.xml) sous une barre de retour. Rien d'autre ne change : chaque réglage
    // garde ses vues et son code.

    private enum class Section(val page: Int, val icon: Int) {
        LOOK(R.id.pageLook, R.drawable.ic_r_look), TYPING(R.id.pageTyping, R.drawable.ic_r_typing),
        PREDICT(R.id.pagePredict, R.drawable.ic_r_predict), MEDIA(R.id.pageMedia, R.drawable.ic_r_media),
        DICT(R.id.pageDict, R.drawable.ic_r_dict), GEMMA(R.id.pageGemma, R.drawable.ic_r_gemma),
        PRIVACY(R.id.pagePrivacy, R.drawable.ic_r_privacy), HELP(R.id.pageHelp, R.drawable.ic_r_help),
        LAB(R.id.pageLab, R.drawable.ic_r_lab),
    }

    private fun title(s: Section) = when (s) {
        Section.LOOK -> L("Apparence", "Appearance")
        Section.TYPING -> L("Frappe et gestes", "Typing and gestures")
        Section.PREDICT -> L("Prédiction", "Prediction")
        Section.MEDIA -> L("Emoji, GIF et copies", "Emoji, GIFs and copies")
        Section.DICT -> L("Dictée et traduction", "Dictation and translation")
        Section.GEMMA -> L("Aide IA", "AI help")
        Section.PRIVACY -> L("Confidentialité", "Privacy")
        Section.HELP -> L("Aide et version", "Help and version")
        Section.LAB -> L("Labo", "Lab")
    }

    /** La rubrique ouverte, ou null sur l'accueil. */
    private var section: Section? = null
    private val summaries = HashMap<Section, TextView>()

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun buildHome() {
        fillGroup(R.id.homeMain, listOf(Section.LOOK, Section.TYPING, Section.PREDICT, Section.MEDIA, Section.DICT, Section.GEMMA))
        fillGroup(R.id.homeMore, listOf(Section.PRIVACY, Section.HELP))
    }

    private fun fillGroup(id: Int, items: List<Section>) {
        val g = findViewById<android.widget.LinearLayout>(id)
        g.removeAllViews()
        items.forEachIndexed { i, s ->
            if (i > 0) g.addView(View(this).apply { setBackgroundColor(getColor(R.color.line)) },
                android.widget.LinearLayout.LayoutParams(-1, maxOf(1, dp(0.6f))).apply { marginStart = dp(66f) })
            g.addView(row(s))
        }
    }

    /** Une rubrique de l'accueil : icône, titre, état en une ligne, chevron. */
    private fun row(s: Section): View {
        val ripple = android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }
        return android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(64f)
            setPadding(dp(16f), dp(12f), dp(14f), dp(12f))
            setBackgroundResource(ripple.resourceId)
            isClickable = true; isFocusable = true
            setOnClickListener { open(s) }
            addView(android.widget.FrameLayout(this@SettingsActivity).apply {
                background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor(getColor(R.color.icon_bg)) }
                addView(android.widget.ImageView(this@SettingsActivity).apply {
                    setImageResource(s.icon)
                    imageTintList = android.content.res.ColorStateList.valueOf(getColor(if (s == Section.PRIVACY || s == Section.HELP) R.color.muted else R.color.accent))
                }, android.widget.FrameLayout.LayoutParams(dp(20f), dp(20f), android.view.Gravity.CENTER))
            }, android.widget.LinearLayout.LayoutParams(dp(36f), dp(36f)))
            addView(android.widget.LinearLayout(this@SettingsActivity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(TextView(this@SettingsActivity).apply { text = title(s); textSize = 16f; setTextColor(getColor(R.color.ink)) })
                addView(TextView(this@SettingsActivity).apply {
                    textSize = 13f; setTextColor(getColor(R.color.muted)); maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    summaries[s] = this
                })
            }, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14f); marginEnd = dp(8f) })
            addView(android.widget.ImageView(this@SettingsActivity).apply {
                setImageResource(R.drawable.ic_chevron)
                imageTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.chevron))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, android.widget.LinearLayout.LayoutParams(dp(16f), dp(16f)))
        }
    }

    private fun open(s: Section) {
        section = s
        findViewById<View>(R.id.home).visibility = View.GONE
        findViewById<View>(R.id.page).visibility = View.VISIBLE
        Section.entries.forEach { findViewById<View>(it.page).visibility = if (it == s) View.VISIBLE else View.GONE }
        findViewById<TextView>(R.id.pageTitle).text = title(s)
        findViewById<View>(R.id.lookPreview).visibility = if (s == Section.LOOK) View.VISIBLE else View.GONE
        findViewById<android.widget.ScrollView>(R.id.pageScroll).scrollTo(0, 0)
        // Les vignettes et l'aperçu se dessinent à la largeur de la page : une fois celle-ci mise en page.
        if (s == Section.LOOK) findViewById<View>(R.id.paletteGrid).post { refreshLook() }
    }

    private fun home() {
        section = null
        findViewById<View>(R.id.page).visibility = View.GONE
        findViewById<View>(R.id.home).visibility = View.VISIBLE
        updateHome()
    }

    @Deprecated("API Activity simple, sans AndroidX")
    override fun onBackPressed() {
        if (section != null) home() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        section?.let { out.putString(KEY_SECTION, it.name) }
    }

    /** L'état de chaque rubrique, en une ligne sous son titre. */
    private fun updateHome() {
        fun set(s: Section, t: String) { summaries[s]?.text = t }
        val palette = PALETTES.firstOrNull { it.value == prefs.palette }?.name ?: prefs.palette
        val mode = when (prefs.theme) { Prefs.THEME_LIGHT -> L("clair", "light"); Prefs.THEME_DARK -> L("sombre", "dark"); else -> L("mode du système", "system mode") }
        set(Section.LOOK, "$palette, $mode")
        val typing = listOfNotNull(L("vibration", "vibration").takeIf { prefs.vibrate }, L("son", "sound").takeIf { prefs.sound },
            L("écrire en glissant", "swipe typing").takeIf { prefs.gestures })
        set(Section.TYPING, typing.joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { L("Sans vibration ni son", "No vibration or sound") })
        set(Section.PREDICT, if (!prefs.suggestions) L("Suggestions coupées", "Suggestions off")
            else L("Suggestions, ${Engine.user.size} mots appris", "Suggestions, ${Engine.user.size} words learned"))
        val g = com.didyme.touche.gif.Media.gifs(this).all().size; val st = com.didyme.touche.gif.Media.stickers(this).all().size
        set(Section.MEDIA, L("$g GIF, $st stickers", "$g GIFs, $st stickers"))
        set(Section.PRIVACY, if (BuildConfig.AUTONOMOUS) L("Réseau : modèles seulement", "Network: models only") else L("Aucune permission Réseau", "No Network permission"))
        set(Section.HELP, L("Gestes du clavier · ", "Keyboard gestures · ") + BuildConfig.VERSION_NAME)
        // Les modèles se lisent hors du fil principal (Réserve répond par un fournisseur).
        Thread {
            val inst = com.didyme.touche.moteurs.Models.installed(this)
            val cat = com.didyme.touche.moteurs.Catalog.get(this)
            val dict = com.didyme.touche.moteurs.Catalog.dictation(cat, prefs.dictationLang).all(inst::contains)
            val langs = LANGS_TO.keys.count { c -> com.didyme.touche.moteurs.Catalog.translation(cat, "fr", c).let { it.isNotEmpty() && it.all(inst::contains) } }
            val gemma = com.didyme.touche.moteurs.Gemma.choose(inst, com.didyme.touche.moteurs.Gemma.chipOk(this), false)
            val unit = if (gemma == com.didyme.touche.moteurs.Gemma.CHIP) "Tensor G6" else if (prefs.rewriteGpu) "GPU" else "CPU"
            runOnUiThread {
                set(Section.DICT, (if (dict) L("Dictée prête", "Dictation ready") else L("Dictée à installer", "Dictation to install")) +
                    " · " + L("traduction : $langs langue${if (langs > 1) "s" else ""}", "translation: $langs language${if (langs == 1) "" else "s"}"))
                set(Section.GEMMA, (if (gemma != null) L("Gemma prêt", "Gemma ready") else L("Gemma à installer", "Gemma to install")) + " · $unit")
            }
        }.start()
    }

    /** Une grille de [cols] vignettes ; celle de la valeur [current] est cerclée. */
    private inner class TileGrid<T>(
        container: Int, cols: Int, private val opts: List<Opt<T>>, private val crop: KeyboardShot.Crop,
        private val current: () -> T, private val lookOf: (T) -> KeyboardShot.Look,
        private val enabled: (T) -> Boolean = { true }, private val pick: (T) -> Unit,
    ) {
        private val d = resources.displayMetrics.density
        private val ring = (3 * d).toInt()
        private val images = ArrayList<android.widget.ImageView>()
        private val frames = ArrayList<View>()
        private val titles = ArrayList<TextView>()
        private val cells = ArrayList<View>()
        private val scale: Float

        init {
            val box = findViewById<android.widget.LinearLayout>(container)
            box.removeAllViews()
            val gap = (10 * d).toInt()
            val cellW = (box.width - gap * (cols - 1)) / cols
            scale = (cellW - 2 * ring) / (resources.displayMetrics.widthPixels * (crop.right - crop.left))
            val atkinson = resources.getFont(R.font.atkinson_next)
            var row: android.widget.LinearLayout? = null
            for ((i, o) in opts.withIndex()) {
                if (i % cols == 0) {
                    row = android.widget.LinearLayout(this@SettingsActivity).also {
                        box.addView(it, android.widget.LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = (12 * d).toInt() })
                    }
                }
                val ok = enabled(o.value)
                val cell = android.widget.LinearLayout(this@SettingsActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    alpha = if (ok) 1f else 0.35f
                    isEnabled = ok
                    if (ok) setOnClickListener { pick(o.value); refreshLook() }
                }
                val frame = android.widget.FrameLayout(this@SettingsActivity).apply { setPadding(ring, ring, ring, ring) }
                val img = android.widget.ImageView(this@SettingsActivity).apply {
                    adjustViewBounds = true
                    clipToOutline = true
                    outlineProvider = rounded(10f)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                // En attendant la capture, la case a déjà la bonne hauteur (celle de l'aperçu).
                img.setImageDrawable(shot.placeholder(prefs.keyHeightDp, resources.displayMetrics.widthPixels, scale, crop))
                frame.addView(img, android.widget.FrameLayout.LayoutParams(-1, -2))
                cell.addView(frame, android.widget.LinearLayout.LayoutParams(-1, -2))
                val title = TextView(this@SettingsActivity).apply {
                    text = o.name
                    textSize = 14f
                    typeface = atkinson
                    setPadding(0, (6 * d).toInt(), 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                cell.addView(title)
                o.note?.let { n ->
                    cell.addView(TextView(this@SettingsActivity).apply {
                        text = n
                        typeface = atkinson
                        textSize = 12.5f
                        setTextColor(getColor(R.color.muted))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    })
                }
                row!!.addView(cell, android.widget.LinearLayout.LayoutParams(0, -2, 1f).apply { if (i % cols > 0) marginStart = gap })
                images += img; frames += frame; titles += title; cells += cell
            }
            // Dernière rangée incomplète : des cases vides gardent la largeur des vignettes.
            repeat((cols - opts.size % cols) % cols) {
                row!!.addView(View(this@SettingsActivity), android.widget.LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap })
            }
        }

        fun select() {
            val cur = current()
            val atkinson = resources.getFont(R.font.atkinson_next)
            for ((i, o) in opts.withIndex()) {
                val on = o.value == cur
                frames[i].background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 13 * d
                    if (on) setStroke(ring, getColor(R.color.accent)) else setStroke((1 * d).toInt(), getColor(R.color.line))
                }
                titles[i].setTypeface(atkinson, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                titles[i].setTextColor(getColor(if (on) R.color.accent else R.color.ink))
                cells[i].isSelected = on
                cells[i].contentDescription = o.name + (o.note?.let { ", $it" } ?: "") + if (on) L(", choisi", ", selected") else ""
            }
        }

        fun jobs(kh: Int, w: Int): List<Pair<android.widget.ImageView, () -> android.graphics.Bitmap>> =
            opts.mapIndexed { i, o -> val l = lookOf(o.value); images[i] to { shot.render(l, kh, w, scale, crop) } }
    }

    private fun rounded(radiusDp: Float) = object : android.view.ViewOutlineProvider() {
        override fun getOutline(v: View, o: android.graphics.Outline) {
            o.setRoundRect(0, 0, v.width, v.height, radiusDp * resources.displayMetrics.density)
        }
    }

    /**
     * Les pastilles d'accent : la 1re est celle du thème (« auto »), puis six couleurs,
     * grisées quand le thème impose la sienne.
     */
    private fun updateAccents() {
        val row = findViewById<android.widget.LinearLayout>(R.id.accentRow)
        val locked = prefs.palette in setOf("graphite", "contraste", "fond")
        findViewById<TextView>(R.id.accentNote).text =
            if (locked) L("Ce thème a sa propre couleur d'accent.", "This theme has its own accent color.") else L("Le premier rond : la couleur du thème.", "The first circle: the theme's color.")
        row.removeAllViews()
        val d = resources.displayMetrics.density
        val own = KeyboardTheme.build(this, prefs.palette, false, "auto").accent
        for (name in listOf("auto") + KeyboardTheme.ACCENTS) {
            val auto = name == "auto"
            val on = if (locked) auto else name == prefs.accent || (auto && prefs.accent !in KeyboardTheme.ACCENTS)
            val dot = View(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (auto) own else KeyboardTheme.accentSwatch(name))
                    if (on) setStroke((3 * d).toInt(), getColor(R.color.ink))
                }
                alpha = if (locked && !auto) 0.3f else 1f
                isEnabled = !locked
                isSelected = on
                contentDescription = (if (auto) L("Couleur du thème", "Theme color") else name) + if (on) L(", choisie", ", selected") else ""
                setOnClickListener { prefs.accent = name; updateAccents(); refreshLook() }
            }
            row.addView(dot, android.widget.LinearLayout.LayoutParams((34 * d).toInt(), (34 * d).toInt()).apply {
                marginEnd = ((if (auto) 14 else 8) * d).toInt(); gravity = android.view.Gravity.CENTER_VERTICAL
            })
        }
    }

    private fun clearMisses() {
        Thread { com.didyme.touche.ime.Carnet.clear(this); runOnUiThread { updateMisses() } }.start()
    }

    private fun updateMisses() {
        val label = findViewById<TextView>(R.id.missCount)
        Thread {
            val n = com.didyme.touche.ime.Carnet.get(this).size()
            runOnUiThread {
                label.text = when (n) { 0 -> L("Aucun raté noté.", "No misses logged."); 1 -> L("1 raté noté.", "1 miss logged."); else -> L("$n ratés notés.", "$n misses logged.") }
            }
        }.start()
    }

    private fun bindSwitch(id: Int, value: Boolean, set: (Boolean) -> Unit) {
        val s = findViewById<Switch>(id)
        s.isChecked = value
        s.setOnCheckedChangeListener { _, v -> set(v) }
    }

    /** Ce qui est prêt pour la dictée et la traduction (modèles empruntés à Réserve, ou téléchargés). */
    private fun updateAi() {
        val view = findViewById<TextView>(R.id.aiStatus)
        if (com.didyme.touche.BuildConfig.AUTONOMOUS) { updateAiAutonomous(view); return }
        if (!com.didyme.reserve.client.Reserve.available(this)) {
            view.text = L("Réserve n'est pas installée : c'est elle qui télécharge et prête les modèles de dictée et de traduction. Touche n'a pas la permission Réseau.", "Réserve is not installed: it is the app that downloads and lends the dictation and translation models. Touche has no Network permission.")
            findViewById<TextView>(R.id.openReserve).visibility = TextView.GONE
            return
        }
        Thread {
            val inst = com.didyme.reserve.client.Reserve.installed(this)
            val cat = com.didyme.touche.moteurs.Catalog.get(this)
            val names = LANGS_TO
            val ready = names.filterKeys { c -> com.didyme.touche.moteurs.Catalog.translation(cat, "fr", c).let { it.isNotEmpty() && it.all(inst::contains) } }.values
            val dict = com.didyme.touche.moteurs.Catalog.dictation(cat, prefs.dictationLang).all(inst::contains)
            val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val text = buildString {
                append(L("Dictée", "Dictation") + " (${prefs.dictationLang.uppercase()})" + L(" : ", ": ")).append(if (dict) L("prête", "ready") else L("modèles à installer dans Réserve", "models to install in Réserve")).append('\n')
                append(L("Micro : ", "Microphone: ")).append(if (mic) L("autorisé, seulement pendant la dictée", "allowed, only during dictation") else L("pas encore autorisé (demandé au premier usage)", "not allowed yet (asked on first use)")).append('\n')
                append(L("Traduction depuis le français : ", "Translation from French: ")).append(if (ready.isEmpty()) L("aucune langue prête", "no language ready") else ready.joinToString(", ")).append('\n')
                append(L("Les modèles sont dans Réserve, partagés avec Verbatim.", "The models are in Réserve, shared with Verbatim."))
            }
            runOnUiThread { view.text = text }
        }.start()
    }

    /** Gemma (dans Réserve, ou téléchargé), la préparation propre à Touche, les consignes retenues. */
    private fun updateRewrite() {
        val view = findViewById<TextView>(R.id.rewriteStatus)
        Thread {
            val id = com.didyme.touche.moteurs.Gemma.MODEL
            val chip = com.didyme.touche.moteurs.Catalog.get(this)[com.didyme.touche.moteurs.Gemma.CHIP]
            val size = mo(com.didyme.touche.moteurs.Catalog.get(this)[id]?.sizeBytes ?: 0L)
            val all = com.didyme.touche.moteurs.Models.installed(this)
            val inst = id in all
            val cache = java.io.File(noBackupFilesDir, "litertlm-cache").walk().filter { it.isFile }.sumOf { it.length() }
            val recent = prefs.rewriteRecent
            val text = buildString {
                append("Gemma 4 E2B : ").append(when {
                    com.didyme.touche.BuildConfig.AUTONOMOUS -> if (inst) L("téléchargé ($size)", "downloaded ($size)") else L("à télécharger ($size), proposé au premier usage", "to download ($size), offered on first use")
                    inst -> L("dans Réserve, partagé avec Verbatim ($size)", "in Réserve, shared with Verbatim ($size)")
                    else -> L("à installer dans Réserve ($size), proposé au premier usage", "to install in Réserve ($size), offered on first use")
                }).append('\n')
                if (chip != null) append(L("Gemma pour Tensor G6 (${mo(chip.sizeBytes)}) : ", "Gemma for Tensor G6 (${mo(chip.sizeBytes)}): ")).append(when {
                    chip.id !in all -> if (com.didyme.touche.BuildConfig.AUTONOMOUS) L("à télécharger", "to download") else L("à installer dans Réserve", "to install in Réserve")
                    !com.didyme.touche.moteurs.Gemma.chipOk(this@SettingsActivity) -> L("mis de côté pour une journée, après deux arrêts brutaux", "set aside for a day, after two crashes")
                    else -> L("en service ; « Autre version » reste au Gemma ordinaire, s'il est installé", "in use; “Another version” stays with the usual Gemma, if installed")
                }).append('\n')
                append(L("Préparation du modèle chez Touche : ", "Touche's model preparation: ")).append(if (cache == 0L) L("aucune (refaite au prochain usage)", "none (redone on next use)") else mo(cache)).append('\n')
                append(L("Consignes récentes : ", "Recent instructions: ")).append(if (recent.isEmpty()) L("aucune", "none") else recent.joinToString(", ") { L("« $it »", "“$it”") })
            }
            runOnUiThread { view.text = text; updateChip(chip.takeIf { chip?.id !in all }) }
        }.start()
    }

    /** Version autonome, sur un Tensor G6 : télécharger le Gemma de la puce d'IA ([chip], null s'il est déjà là). */
    private fun updateChip(chip: com.didyme.touche.moteurs.ModelSpec?) {
        val b = findViewById<TextView>(R.id.chipDownload)
        val q = com.didyme.touche.moteurs.Autonomy.downloads(this)
        b.visibility = if (q == null || chip == null) TextView.GONE else TextView.VISIBLE
        if (q == null || chip == null) return
        val d = q.snapshot()[chip.id]
        b.text = when {
            d == null -> L("Gemma pour Tensor G6 · presque deux fois plus rapide · télécharger ", "Gemma for Tensor G6 · almost twice as fast · download ") + mo(chip.sizeBytes)
            d.error != null -> L("Réessayer", "Try again") + " (${d.error.take(60)})"
            d.waitingNetwork -> L("En attente du réseau · toucher pour arrêter", "Waiting for the network · tap to stop")
            else -> (100 * d.done / chip.sizeBytes).let { L("Téléchargement · $it % · toucher pour arrêter", "Downloading · $it% · tap to stop") }
        }
        b.setOnClickListener { if (d != null && d.error == null) q.cancel(chip.id) else q.enqueue(listOf(chip)) }
    }

    private val downloadsChanged: () -> Unit = { updateRewrite() }

    private fun mo(b: Long) = com.didyme.touche.sizeLabel(b)

    /** Version autonome : ce qui est téléchargé, sans parler de Réserve (elle sert si elle est là). */
    private fun updateAiAutonomous(view: TextView) {
        Thread {
            val inst = com.didyme.touche.moteurs.Models.installed(this)
            val local = com.didyme.touche.moteurs.Models.local(this)
            val cat = com.didyme.touche.moteurs.Catalog.get(this)
            val names = LANGS_TO
            val ready = names.filterKeys { c -> com.didyme.touche.moteurs.Catalog.translation(cat, "fr", c).let { it.isNotEmpty() && it.all(inst::contains) } }.values
            val dictIds = com.didyme.touche.moteurs.Catalog.dictation(cat, prefs.dictationLang)
            val dict = dictIds.all(inst::contains)
            val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val used = local.sumOf { cat[it]?.sizeBytes ?: 0L }
            val text = buildString {
                append(L("Dictée", "Dictation") + " (${prefs.dictationLang.uppercase()})" + L(" : ", ": ")).append(if (dict) L("prête", "ready") else L("téléchargée au premier usage", "downloaded on first use") + " (${mo(dictIds.sumOf { cat[it]?.sizeBytes ?: 0L })})").append('\n')
                append(L("Micro : ", "Microphone: ")).append(if (mic) L("autorisé, seulement pendant la dictée", "allowed, only during dictation") else L("pas encore autorisé (demandé au premier usage)", "not allowed yet (asked on first use)")).append('\n')
                append(L("Traduction depuis le français : ", "Translation from French: ")).append(if (ready.isEmpty()) L("aucune langue prête", "no language ready") else ready.joinToString(", ")).append('\n')
                append(L("Modèles téléchargés : ", "Downloaded models: ")).append(if (local.isEmpty()) L("aucun", "none") else "${local.size}, ${mo(used)}").append('\n')
                append(L("Les modèles viennent de Hugging Face uniquement et sont vérifiés fichier par fichier. Le réseau ne sert qu'à ça.", "Models come from Hugging Face only and are checked file by file. The network is used for nothing else."))
            }
            runOnUiThread {
                view.text = text
                findViewById<TextView>(R.id.openReserve).apply {
                    this.text = L("Gérer les modèles téléchargés", "Manage downloaded models")
                    visibility = if (local.isEmpty()) TextView.GONE else TextView.VISIBLE
                }
            }
        }.start()
    }

    /** Version autonome : choisir des modèles téléchargés à supprimer (ils se retéléchargeront au besoin). */
    private fun manageModels() {
        val cat = com.didyme.touche.moteurs.Catalog.get(this)
        val local = com.didyme.touche.moteurs.Models.local(this).sortedBy { cat[it]?.name ?: it }
        if (local.isEmpty()) return
        val checked = BooleanArray(local.size)
        android.app.AlertDialog.Builder(this)
            .setTitle(L("Modèles téléchargés", "Downloaded models"))
            .setMultiChoiceItems(local.map { "${cat[it]?.name ?: it} · ${mo(cat[it]?.sizeBytes ?: 0L)}" }.toTypedArray(), checked) { _, i, v -> checked[i] = v }
            .setPositiveButton(L("Supprimer", "Delete")) { _, _ ->
                local.filterIndexed { i, _ -> checked[i] }.forEach { com.didyme.touche.moteurs.Models.delete(this, it) }
                updateAi(); updateRewrite()
            }
            .setNegativeButton(L("Annuler", "Cancel"), null)
            .show()
    }

    private fun updateLearned() {
        val u = Engine.user
        val n = u.size
        findViewById<TextView>(R.id.learned).text = buildString {
            append(when (n) { 0 -> L("Aucun mot nouveau appris", "No new words learned"); 1 -> L("1 mot nouveau appris", "1 new word learned"); else -> L("$n mots nouveaux appris", "$n new words learned") })
            append(L(" · ${u.usedCount} mots favoris", " · ${u.usedCount} favorite words"))
            append(L(" · ${u.touchSamples} frappes pour apprendre où tombe votre doigt.", " · ${u.touchSamples} keystrokes to learn where your finger lands."))
            append(L("\nTout reste chiffré sur le téléphone. Appui long sur une suggestion pour l'oublier.", "\nEverything stays encrypted on the phone. Long-press a suggestion to forget it."))
        }
    }

    override fun onResume() {
        super.onResume()
        com.didyme.touche.moteurs.Autonomy.downloads(this)?.addListener(downloadsChanged)
        updateAi()
        updateRewrite()
        updateStatus()
        updateLearned()
        updateHome()
        val n = com.didyme.touche.gif.Media.gifs(this).all().size
        findViewById<TextView>(R.id.gifCount).text = when (n) {
            0 -> L("Mes GIF : aucun. Depuis n'importe quelle app, « Partager » → « Ajouter à Touche ».", "My GIFs: none. From any app, “Share” → “Add to Touche”.")
            1 -> L("Mes GIF : 1 GIF.", "My GIFs: 1 GIF.")
            else -> L("Mes GIF : $n GIF.", "My GIFs: $n GIFs.")
        }
        updateMisses()
        val ns = com.didyme.touche.gif.Media.stickers(this).all().size
        findViewById<TextView>(R.id.stickerCount).text = when (ns) {
            0 -> L("Mes stickers : aucun. Partagez une image PNG ou WebP vers « Ajouter à Touche ».", "My stickers: none. Share a PNG or WebP image to “Add to Touche”.")
            1 -> L("Mes stickers : 1 sticker.", "My stickers: 1 sticker.")
            else -> L("Mes stickers : $ns stickers.", "My stickers: $ns stickers.")
        }
        report.post(refresh)
    }

    override fun onPause() {
        report.removeCallbacks(refresh)
        com.didyme.touche.moteurs.Autonomy.downloads(this)?.removeListener(downloadsChanged)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Au retour du sélecteur de clavier, qui ne met pas l'activité en pause.
        if (hasFocus) updateStatus()
    }

    private fun isEnabled(): Boolean =
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.any { it.packageName == packageName }

    private fun isCurrent(): Boolean =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true

    private fun updateStatus() {
        val enabled = isEnabled()
        val current = isCurrent()
        findViewById<TextView>(R.id.status).text = when {
            current -> L("✓ Touche est votre clavier actuel.", "✓ Touche is your current keyboard.")
            enabled -> L("Touche est activé. Choisissez-le comme clavier actuel.", "Touche is enabled. Choose it as your current keyboard.")
            else -> L("Touche n'est pas encore activé dans les réglages d'Android.", "Touche is not enabled in Android settings yet.")
        }
        findViewById<TextView>(R.id.enable).visibility = if (enabled) TextView.GONE else TextView.VISIBLE
        // Le clavier est actif : une pastille suffit ; sinon la carte pour l'activer, en tête.
        findViewById<View>(R.id.activateCard).visibility = if (current) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.statusPill).apply {
            visibility = if (current) View.VISIBLE else View.GONE
            text = "✓ " + L("Clavier actif", "Keyboard active")
        }
        findViewById<TextView>(R.id.pick).visibility = if (current) TextView.GONE else TextView.VISIBLE
    }

    private fun hasNetworkPermission(): Boolean {
        // Pendant une désinstallation ou une mise à jour, le paquet peut être momentanément introuvable.
        val requested = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
        } catch (_: PackageManager.NameNotFoundException) { return false }
        return requested?.contains(Manifest.permission.INTERNET) == true ||
            checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED
    }

    private fun privacyText(): String {
        val net = when {
            com.didyme.touche.BuildConfig.AUTONOMOUS -> L("✓ Permission Réseau : seulement pour télécharger les modèles (Hugging Face)", "✓ Network permission: only to download models (Hugging Face)")
            hasNetworkPermission() -> L("✗ Permission Réseau : PRÉSENTE (anomalie)", "✗ Network permission: PRESENT (anomaly)")
            else -> L("✓ Permission Réseau : absente", "✓ Network permission: none")
        }
        return "$net\n" + L("Ce que vous tapez ne quitte jamais le téléphone. Touche n'embarque aucune bibliothèque " +
            "tierce : aucun service Google, aucune statistique d'usage.",
            "What you type never leaves the phone. Touche includes no third-party library: no Google services, no usage statistics.")
    }

    private fun refreshRate(): Float {
        val d = if (Build.VERSION.SDK_INT >= 30) display else {
            @Suppress("DEPRECATION") windowManager.defaultDisplay
        }
        return d?.refreshRate ?: 60f
    }

    private fun buildReport(): String {
        val hz = refreshRate()
        val frameNs = (1e9 / hz).toLong()
        val soc = if (Build.VERSION.SDK_INT >= 31) " (${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL})" else ""
        val frames = Bench.frames.sorted()
        val open = Bench.open.sorted()
        val ours = Bench.receiveToDraw.sorted()
        val p95 = if (ours.isEmpty()) 0 else com.didyme.touche.bench.Samples.percentile(ours, 95)
        val sug = Bench.suggest.sorted()
        val p95sug = if (sug.isEmpty()) 0 else com.didyme.touche.bench.Samples.percentile(sug, 95)
        val p50open = if (open.isEmpty()) 0 else com.didyme.touche.bench.Samples.percentile(open, 50)
        fun verdict(ok: Boolean, has: Boolean) = if (!has) "—" else if (ok) "✓" else "✗"
        val jankPct = if (frames.isEmpty()) 0.0 else 100.0 * Bench.jankyFrames / frames.size
        return buildString {
            appendLine("Touche ${BuildConfig.VERSION_NAME} · rapport du banc")
            appendLine("Appareil : ${Build.MANUFACTURER} ${Build.MODEL}$soc")
            appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine(String.format(Locale.FRANCE, "Écran : %.0f Hz, soit %s ms par image", hz, Bench.ms(frameNs)))
            val dicts = Engine.suggest?.let { "FR + EN chargés" } ?: "dictionnaires en chargement"
            appendLine("Prédiction : $dicts · ${Engine.user.size} mots appris")
            appendLine("Touches ${prefs.keyHeightDp} dp · vibration ${oui(prefs.vibrate)} · son ${oui(prefs.sound)} · aperçu ${oui(prefs.preview)} · geste ${oui(prefs.gestures)} · 120 Hz demandé ${oui(prefs.fastScreen)}")
            appendLine(when {
                com.didyme.touche.BuildConfig.AUTONOMOUS -> "Permission Réseau : version autonome (modèles seulement)"
                hasNetworkPermission() -> "Permission Réseau : PRÉSENTE ✗"
                else -> "Permission Réseau : absente ✓"
            })
            appendLine()
            appendLine(Bench.line("Android : toucher → Touche", Bench.dispatch))
            appendLine(Bench.line("Touche : réception → dessin", Bench.receiveToDraw))
            // Le toucher arrive n'importe quand : il faut attendre le prochain rafraîchissement
            // (jusqu'à une image), puis dessiner. Plancher physique : une image + le dessin.
            appendLine("  cible : 95 % ≤ ${Bench.ms(frameNs + 2_000_000)} ms (une image d'attente + 2 ms de dessin) ${verdict(p95 <= frameNs + 2_000_000, ours.isNotEmpty())}")
            // Le même, selon la fréquence de l'écran au moment du toucher : à 60 Hz, l'attente
            // de la prochaine image double.
            for ((label, s, period) in listOf(
                Triple("  dont écran à 120 Hz", Bench.receiveToDrawFast, 8_333_333L),
                Triple("  dont écran à 60 Hz ou moins", Bench.receiveToDrawSlow, 16_666_667L),
            )) {
                val v = s.sorted()
                if (v.isEmpty()) continue
                val limit = period + 2_000_000
                appendLine(Bench.line(label, s) + " · cible 95 % ≤ ${Bench.ms(limit)} ${verdict(com.didyme.touche.bench.Samples.percentile(v, 95) <= limit, true)}")
            }
            appendLine(Bench.line("Total toucher → dessin", Bench.touchToDraw))
            if (Bench.touchesWithoutRedraw > 0) appendLine("  touchers sans rien à redessiner (non mesurés) : ${Bench.touchesWithoutRedraw}")
            appendLine(Bench.line("Traitement du toucher", Bench.touchHandling))
            appendLine(Bench.line("Suggestions par lettre", Bench.suggest))
            appendLine("  cible : 95 % < 4 ms ${verdict(p95sug < 4_000_000, sug.isNotEmpty())}")
            appendLine(Bench.line("Action du clavier (fil principal)", Bench.action))
            val gs = Bench.gesture.sorted()
            appendLine(Bench.line("Geste → mot écrit", Bench.gesture))
            appendLine("  cible : 95 % < 30 ms ${verdict(gs.isNotEmpty() && com.didyme.touche.bench.Samples.percentile(gs, 95) < 30_000_000, gs.isNotEmpty())}")
            appendLine(Bench.line("  dont calcul", Bench.gestureDecode))
            if (Bench.gestures > 0) appendLine(String.format(Locale.FRANCE, "  mots tracés : %d · changés ensuite : %d (%.0f %%)",
                Bench.gestures, Bench.gesturesChanged, 100.0 * Bench.gesturesChanged / Bench.gestures))
            val gl = Bench.gestureChangeLog()
            if (gl.isNotEmpty()) appendLine("  derniers changés (tracé → choisi) : " + gl.joinToString(" ; "))
            val tl = Bench.gestureTraceLog()
            if (tl.isNotEmpty()) {
                appendLine("  tracés des derniers changés (pixels de la zone des touches ; ${Bench.gestureGeometry}) :")
                tl.forEach { (label, trace) -> appendLine("    · $label : $trace") }
                // Les décalages appris de la frappe s'appliquent aussi au geste : utiles pour rejouer.
                val offs = "azertyuiopqsdfghjklmwxcvbn".mapNotNull { c ->
                    val dx = Engine.user.offsetX(c); val dy = Engine.user.offsetY(c)
                    if (dx == 0f && dy == 0f) null else String.format(Locale.FRANCE, "%c %+.2f/%+.2f", c, dx, dy)
                }
                appendLine("  décalages appris (touche, en largeur/hauteur) : " + offs.ifEmpty { listOf("aucun") }.joinToString(" · "))
            }
            appendLine(Bench.line("Images pendant la frappe", Bench.frames))
            appendLine(String.format(Locale.FRANCE, "  images en retard : %d (%.1f %%) · cible 0 %s",
                Bench.jankyFrames, jankPct, verdict(Bench.jankyFrames == 0, frames.isNotEmpty())))
            val vs = Bench.vsync.sorted()
            if (vs.isNotEmpty()) {
                val fast = vs.count { it < 10_000_000 }
                appendLine(String.format(Locale.FRANCE,
                    "  écran pendant la frappe : %.0f Hz en médiane, %d %% des touchers à 120 Hz (n=%d)",
                    1e9 / com.didyme.touche.bench.Samples.percentile(vs, 50), 100 * fast / vs.size, vs.size))
            }
            val fd = Bench.frameDraw.sorted()
            val fg = Bench.frameGpu.sorted()
            if (fd.isNotEmpty()) appendLine("  médianes : dessin ${Bench.ms(com.didyme.touche.bench.Samples.percentile(fd, 50))} ms" +
                (if (fg.isNotEmpty()) " · GPU ${Bench.ms(com.didyme.touche.bench.Samples.percentile(fg, 50))} ms" else ""))
            appendLine(Bench.line("Ouverture du clavier", Bench.open))
            appendLine("  cible : médiane < 150 ms ${verdict(p50open < 150_000_000, open.isNotEmpty())}")
            val cold = Bench.coldStartNs
            val log = Bench.correctionLog()
            appendLine(if (log.isEmpty()) "Corrections récentes : aucune" else "Corrections récentes : " + log.joinToString(" ; "))
            val inc = Bench.incidentLog()
            if (inc.isEmpty()) appendLine("Incidents : aucun")
            else { appendLine("Incidents (${inc.size} derniers, + : secondes depuis l'ouverture du clavier) :"); inc.forEach { appendLine("  · $it") } }
            append(if (cold > 0) "Création du clavier → 1er dessin : ${Bench.ms(cold)} ms" else "Démarrage à froid : pas encore mesuré")
        }
    }

    private fun oui(b: Boolean) = if (b) "oui" else "non"

    private companion object {
        const val KEY_SECTION = "rubrique"

        /** Les langues d'arrivée de la traduction, en minuscules dans le texte. */
        val LANGS_TO get() = if (com.didyme.touche.Lang.french) mapOf("en" to "anglais", "es" to "espagnol", "de" to "allemand", "it" to "italien", "pt" to "portugais", "nl" to "néerlandais", "pl" to "polonais", "cs" to "tchèque", "uk" to "ukrainien", "ru" to "russe")
            else mapOf("en" to "English", "es" to "Spanish", "de" to "German", "it" to "Italian", "pt" to "Portuguese", "nl" to "Dutch", "pl" to "Polish", "cs" to "Czech", "uk" to "Ukrainian", "ru" to "Russian")

        // Des getters : les noms suivent la langue de l'interface.
        val PALETTES get() = listOf(
            Opt("cobalt", "Cobalt", L("le thème d'origine", "the original theme")), Opt("graphite", "Graphite", L("sobre, sans couleur", "plain, no color")),
            Opt("nuit", L("Nuit", "Night"), L("noir pur, écran OLED", "pure black, OLED screen")), Opt("papier", L("Papier", "Paper"), L("crème, encre brune", "cream, brown ink")),
            Opt("contraste", L("Contraste élevé", "High contrast"), L("noir et blanc francs", "stark black and white")), Opt("fond", L("Fond d'écran", "Wallpaper"), L("les couleurs d'Android", "Android's colors")),
        )
        val STYLES get() = listOf(Opt(Prefs.STYLE_FILLED, L("Pleines", "Filled")), Opt(Prefs.STYLE_OUTLINE, L("Contour", "Outline")), Opt(Prefs.STYLE_FLAT, L("Sans bord", "Borderless")))
        val RADII get() = listOf(Opt(3, L("Carrés", "Square")), Opt(8, L("Arrondis", "Rounded")), Opt(14, L("Ronds", "Round")))
        val FONTS = listOf(
            Opt("atkinson", "Atkinson Hyperlegible"), Opt("inter", "Inter"), Opt("roboto", "Roboto"),
            Opt("nunito", "Nunito"), Opt("mono", "JetBrains Mono"),
        )
    }
}

package com.didyme.touche.scan

import com.didyme.touche.L
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.didyme.touche.ime.Icons
import com.didyme.touche.ime.KeyboardTheme
import com.didyme.touche.ime.Prefs
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Le scanner : une photo (ou une image de la galerie), PaddleOCR la lit, on choisit les mots au
 * doigt, puis on revient au champ avec le texte. La photo reste en mémoire, jamais enregistrée.
 * Ouvert par le clavier, qui écrit le texte au retour ([Scanned]).
 */
class ScanActivity : Activity(), LifecycleOwner {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val paddle by lazy { Paddle(applicationContext) }
    private lateinit var theme: KeyboardTheme
    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private lateinit var root: FrameLayout
    private lateinit var camLayer: FrameLayout
    private lateinit var preview: PreviewView
    private lateinit var camNote: TextView
    private lateinit var readLayer: LinearLayout
    private lateinit var scan: ScanView
    private lateinit var count: TextView
    private lateinit var result: TextView
    private lateinit var foot: TextView
    private val actions = ArrayList<TextView>()

    private var capture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var torch = false
    private var seq = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registry.currentState = Lifecycle.State.CREATED
        theme = KeyboardTheme.resolve(this, Prefs(this).theme)
        window.statusBarColor = 0xFF000000.toInt()
        window.navigationBarColor = theme.background
        root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom); insets
        }
        buildCamera()
        buildRead()
        setContentView(root)
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        // La lecture se prépare pendant qu'on vise : le premier chargement des modèles prend un peu.
        worker.execute { runCatching { paddle.recognize(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)) } }
    }

    override fun onStart() { super.onStart(); registry.currentState = Lifecycle.State.STARTED }
    override fun onResume() { super.onResume(); registry.currentState = Lifecycle.State.RESUMED }
    override fun onPause() { registry.currentState = Lifecycle.State.STARTED; super.onPause() }
    override fun onStop() { registry.currentState = Lifecycle.State.CREATED; super.onStop() }
    override fun onDestroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        worker.execute { paddle.close() }
        worker.shutdown()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else camNote.apply { text = L("Caméra refusée : choisissez une image avec le bouton de gauche.", "Camera refused: choose an image with the left button."); visibility = View.VISIBLE }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (readLayer.visibility == View.VISIBLE) showCamera() else super.onBackPressed()
    }

    // --- Viseur --------------------------------------------------------------------------------

    private fun buildCamera() {
        camLayer = FrameLayout(this)
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        camLayer.addView(preview, FrameLayout.LayoutParams(-1, -1))
        camNote = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 14f; gravity = Gravity.CENTER
            setPadding(dp(32f), 0, dp(32f), 0); visibility = View.GONE
        }
        camLayer.addView(camNote, FrameLayout.LayoutParams(-1, -1))
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8f), dp(6f), dp(8f), 0) }
        top.addView(iconButton(Icons.close, 0xFFFFFFFF.toInt()) { finish() })
        top.addView(TextView(this).apply {
            text = "Scanner · Touche"; setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(iconButton(Icons.flash, 0xFFFFFFFF.toInt()) { v ->
            torch = !torch
            boundCamera?.cameraControl?.enableTorch(torch)
            (v as ImageView).alpha = if (torch) 1f else 0.6f
        }.apply { alpha = 0.6f })
        camLayer.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(28f), 0, dp(28f), dp(28f)) }
        bottom.addView(iconButton(Icons.image, 0xFFFFFFFF.toInt()) { pickImage() }.apply {
            background = round(0x33FFFFFF, 14f); setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }, LinearLayout.LayoutParams(dp(52f), dp(52f)))
        bottom.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bottom.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()); setStroke(dp(5f), 0x66FFFFFF) }
            contentDescription = L("Prendre la photo", "Take the photo")
            setOnClickListener { takePhoto() }
        }, LinearLayout.LayoutParams(dp(72f), dp(72f)))
        bottom.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bottom.addView(View(this), LinearLayout.LayoutParams(dp(52f), dp(52f)))
        camLayer.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.addView(camLayer, FrameLayout.LayoutParams(-1, -1))
    }

    private var boundCamera: androidx.camera.core.Camera? = null

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val p = runCatching { future.get() }.getOrNull() ?: return@addListener noCamera()
            provider = p
            val pv = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            val ic = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
            try {
                p.unbindAll()
                boundCamera = p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, ic)
                capture = ic
            } catch (e: Exception) {
                Log.w("Touche", "scanner : caméra indisponible", e)
                noCamera()
            }
        }, mainExecutor)
    }

    private fun noCamera() {
        camNote.text = L("Pas de caméra disponible : choisissez une image avec le bouton de gauche.", "No camera available: choose an image with the left button.")
        camNote.visibility = View.VISIBLE
    }

    private fun takePhoto() {
        val ic = capture ?: return
        ic.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                val rot = image.imageInfo.rotationDegrees
                val raw = image.toBitmap()
                image.close()
                val upright = if (rot == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
                read(limit(upright))
            }
            override fun onError(e: ImageCaptureException) { Log.w("Touche", "scanner : photo ratée", e) }
        })
        // Retour immédiat : l'image figée s'affiche dès qu'elle arrive.
        preview.alpha = 0.4f
    }

    private fun pickImage() {
        val i = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES)
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*")
        try { startActivityForResult(i, REQ_IMAGE) } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_IMAGE || resultCode != RESULT_OK || uri == null) return
        worker.execute { decode(uri)?.let { read(it) } }
    }

    private fun decode(uri: Uri): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = info.size
            val k = MAX_SIDE.toFloat() / max(s.width, s.height)
            if (k < 1f) d.setTargetSize((s.width * k).toInt(), (s.height * k).toInt())
        }
    } catch (e: Exception) { Log.w("Touche", "scanner : image illisible", e); null }

    /** Assez grand pour les petits caractères, sans tableaux de pixels démesurés. */
    private fun limit(b: Bitmap): Bitmap {
        val k = MAX_SIDE.toFloat() / max(b.width, b.height)
        val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
        return if (k >= 1f) soft else Bitmap.createScaledBitmap(soft, (soft.width * k).toInt(), (soft.height * k).toInt(), true)
    }

    private fun showCamera() {
        readLayer.visibility = View.GONE
        camLayer.visibility = View.VISIBLE
        preview.alpha = 1f
        scan.bitmap = null
    }

    // --- Lecture et choix ----------------------------------------------------------------------

    private fun buildRead() {
        readLayer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(theme.background); visibility = View.GONE }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6f), dp(4f), dp(12f), dp(4f)) }
        bar.addView(iconButton(Icons.back, theme.legend) { showCamera() })
        bar.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Scanner"; setTextColor(theme.legend); textSize = 16f; paint.isFakeBoldText = true })
            addView(TextView(context).apply { text = L("Touchez ou glissez sur les mots · deux doigts pour zoomer", "Tap or slide over the words · two fingers to zoom"); setTextColor(theme.legendMuted); textSize = 11.5f })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        readLayer.addView(bar)
        scan = ScanView(this, theme.accent).apply { onChange = ::updateChoice }
        readLayer.addView(scan, LinearLayout.LayoutParams(-1, 0, 1f))

        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12f), dp(10f), dp(12f), dp(10f)) }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        count = TextView(this).apply { setTextColor(theme.legendMuted); textSize = 10.5f; letterSpacing = 0.06f; typeface = android.graphics.Typeface.MONOSPACE }
        row.addView(count, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(chip(L("Tout", "All")) { scan.selectAll(true) })
        row.addView(chip(L("Aucun", "None")) { scan.selectAll(false) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6f) })
        panel.addView(row)
        result = TextView(this).apply {
            setTextColor(theme.legend); textSize = 14f; maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END
            background = round(theme.key, 10f); setPadding(dp(12f), dp(10f), dp(12f), dp(10f)); minHeight = dp(52f)
        }
        panel.addView(result, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        val buttons = LinearLayout(this)
        listOf(L("Insérer", "Insert") to { finishWith(false) }, L("Traduire et insérer", "Translate and insert") to { finishWith(true) }, L("Copier", "Copy") to { copy() }).forEachIndexed { i, (label, act) ->
            val b = TextView(this).apply {
                text = label; gravity = Gravity.CENTER; textSize = 13.5f; minHeight = dp(46f)
                setPadding(dp(6f), 0, dp(6f), 0)
                setTextColor(if (i == 0) theme.accentInk else theme.legend)
                background = round(if (i == 0) theme.accent else theme.keyMod, 10f)
                if (i == 0) paint.isFakeBoldText = true
                setOnClickListener { if (scan.selectedCount > 0) act() }
            }
            actions += b
            buttons.addView(b, LinearLayout.LayoutParams(0, -2, if (i == 1) 1.4f else 1f).apply { if (i > 0) marginStart = dp(6f) })
        }
        panel.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        foot = TextView(this).apply { setTextColor(theme.legendMuted); textSize = 9.5f; letterSpacing = 0.06f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE }
        panel.addView(foot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        readLayer.addView(panel)
        root.addView(readLayer, FrameLayout.LayoutParams(-1, -1))
    }

    private fun read(b: Bitmap) {
        val mine = ++seq
        main.post {
            camLayer.visibility = View.GONE
            readLayer.visibility = View.VISIBLE
            scan.bitmap = b
            scan.busy = true
            count.text = L("LECTURE…", "READING…")
            result.text = ""
            foot.text = ""
            updateButtons()
        }
        worker.execute {
            val r = runCatching { paddle.recognize(b) }
            main.post {
                if (mine != seq || scan.bitmap !== b) return@post
                scan.busy = false
                r.onSuccess { res ->
                    scan.layout = res.layout
                    // Peu de texte : tout est pris d'office ; sinon on choisit.
                    if (res.layout.words.size in 1..12) scan.selectAll(true)
                    foot.text = "PADDLEOCR · ${"%.1f".format(com.didyme.touche.Lang.locale, res.readMs / 1000f)} S · " + L("SUR LE TÉLÉPHONE · PHOTO NON ENREGISTRÉE", "ON THE PHONE · PHOTO NOT SAVED")
                    Log.i("Touche", "scanner : ${res.layout.words.size} mots, ${b.width}×${b.height}, chargement ${res.loadMs} ms, lecture ${res.readMs} ms")
                    updateChoice()
                }.onFailure { e ->
                    Log.w("Touche", "scanner : lecture impossible", e)
                    count.text = L("LECTURE IMPOSSIBLE", "COULD NOT READ")
                    result.text = e.message ?: e.toString()
                }
            }
        }
    }

    private fun updateChoice() {
        val n = scan.layout?.words?.size ?: 0
        count.text = when {
            n == 0 -> L("AUCUN TEXTE TROUVÉ", "NO TEXT FOUND")
            else -> L("${scan.selectedCount} MOT${if (scan.selectedCount > 1) "S" else ""} SUR $n", "${scan.selectedCount} WORD${if (scan.selectedCount > 1) "S" else ""} OF $n")
        }
        val t = scan.selectedText()
        result.text = t.ifEmpty { if (n == 0) L("Essayez une photo plus nette, ou plus près du texte.", "Try a sharper photo, or closer to the text.") else L("Touchez les mots à garder.", "Tap the words to keep.") }
        result.setTextColor(if (t.isEmpty()) theme.legendMuted else theme.legend)
        updateButtons()
    }

    private fun updateButtons() { val on = scan.selectedCount > 0; actions.forEach { it.alpha = if (on) 1f else 0.4f } }

    private fun finishWith(translate: Boolean) {
        Scanned.put(scan.selectedText(), translate, intent.getStringExtra(EXTRA_APP))
        finish()
    }

    private fun copy() {
        val cm = getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText(L("Texte scanné", "Scanned text"), scan.selectedText()))
        finish()
    }

    // --- Petits éléments -----------------------------------------------------------------------

    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = r * density }

    private fun chip(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 12.5f; setTextColor(theme.legend)
        background = round(theme.keyMod, 99f); setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
        setOnClickListener { onClick() }
    }

    private fun iconButton(path: android.graphics.Path, color: Int, onClick: (View) -> Unit) = ImageView(this).apply {
        setImageDrawable(IconDrawable(path, color, density))
        setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
        setOnClickListener(onClick)
    }

    companion object {
        const val EXTRA_APP = "app"
        private const val REQ_CAMERA = 1
        private const val REQ_IMAGE = 2
        /** Côté long de l'image lue : 3 000 px gardent lisibles les petits caractères d'une photo. */
        private const val MAX_SIDE = 3000
    }
}

/** Un pictogramme de [Icons] (grille 24 × 24), tracé au trait. */
private class IconDrawable(private val path: android.graphics.Path, color: Int, density: Float) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.8f; strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND; this.color = color
    }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        c.save(); c.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2); c.scale(s, s); c.drawPath(path, paint); c.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Le texte choisi dans le scanner, en attente du retour au champ : le clavier l'écrit à la
 * réouverture (même processus). Oublié au bout de 2 minutes, ou s'il revient dans une autre app.
 */
object Scanned {
    class Pending(val text: String, val translate: Boolean, val app: String?, val time: Long)
    @Volatile private var pending: Pending? = null

    fun put(text: String, translate: Boolean, app: String?) {
        pending = Pending(text, translate, app, System.currentTimeMillis())
    }

    fun take(app: String?): Pending? {
        val p = pending ?: return null
        pending = null
        return p.takeIf { System.currentTimeMillis() - it.time < 120_000 && (it.app == null || it.app == app) }
    }
}

package com.didyme.touchegif

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * L'écran de Touche GIF : votre clé Klipy (collée par vous), le filtre de contenu, ce qui part
 * sur le réseau, et le compteur du jour. Pas d'historique de recherche.
 */
class MainActivity : Activity() {
    private lateinit var klipy: Klipy
    private lateinit var keyField: EditText
    private lateinit var status: TextView
    private lateinit var today: TextView
    private val segs = ArrayList<TextView>()
    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        klipy = Klipy(this)
        window.statusBarColor = BG; window.navigationBarColor = BG
        val bars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.decorView.post { window.insetsController?.setSystemBarsAppearance(bars, bars) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(16f), dp(20f), dp(28f)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); addView(col) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(0, b.top, 0, b.bottom); insets
        }

        col.addView(text("Touche GIF", 26f, INK, bold = true))
        col.addView(text("Cherche les GIF de Klipy pour le clavier Touche, qui n'a pas le réseau.", 14f, MUTED).apply { setPadding(0, dp(4f), 0, 0) })

        col.addView(label("Clé Klipy"))
        keyField = EditText(this).apply {
            setText(klipy.key); hint = "Collez votre clé ici"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE; textSize = 14f; setTextColor(INK); isSingleLine = true
            background = round(CARD, 12f); setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        col.addView(keyField)
        val row = LinearLayout(this).apply { setPadding(0, dp(10f), 0, 0) }
        row.addView(button("Coller", false) {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            clip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()?.let { keyField.setText(it) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("Enregistrer et vérifier", true) { saveAndCheck() }, LinearLayout.LayoutParams(0, -2, 2f).apply { marginStart = dp(8f) })
        col.addView(row)
        status = text("", 13f, MUTED).apply { setPadding(0, dp(8f), 0, 0) }
        col.addView(status)
        col.addView(text("Pas encore de clé ? Créez-la gratuitement sur partner.klipy.com (menu API Keys). En mode test, elle permet 100 recherches par heure.", 13f, MUTED).apply { setPadding(0, dp(6f), 0, 0) })
        col.addView(button("Ouvrir partner.klipy.com", false) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://partner.klipy.com/"))) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })

        col.addView(label("Filtre de contenu"))
        val seg = LinearLayout(this).apply { background = round(CARD, 12f) }
        listOf("off" to "Aucun", "low" to "Léger", "medium" to "Moyen", "high" to "Strict").forEach { (v, l) ->
            val t = text(l, 13.5f, INK).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(10f), 0, dp(10f)); tag = v
                setOnClickListener { klipy.filter = v; showFilter() }
            }
            segs += t; seg.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        col.addView(seg)
        showFilter()

        col.addView(label("Ce qui part sur le réseau"))
        col.addView(card("Vers api.klipy.com : le mot cherché, la langue (fr), le filtre, votre clé et votre adresse IP. Jamais d'identifiant d'utilisateur, ni ce que vous tapez ailleurs.\n\nLes vignettes et le GIF choisi sont lus depuis les adresses de Klipy, sans copie : le clavier garde le GIF le temps de l'envoyer, puis l'efface."))

        col.addView(label("Aujourd'hui"))
        today = card("")
        col.addView(today)

        col.addView(button("Effacer la clé", false) {
            klipy.key = ""; keyField.setText(""); status.text = "Clé effacée : l'onglet Klipy du clavier est désactivé."; status.setTextColor(MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20f) })
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        val s = klipy.searchesToday; val g = klipy.sentToday
        today.text = "$s recherche${if (s > 1) "s" else ""} · $g GIF envoyé${if (g > 1) "s" else ""}"
        if (klipy.key.isNotEmpty() && status.text.isEmpty()) { status.text = "Clé enregistrée."; status.setTextColor(MUTED) }
    }

    private fun saveAndCheck() {
        val k = keyField.text.toString().trim()
        klipy.key = k
        if (k.isEmpty()) { status.text = "Collez d'abord votre clé."; status.setTextColor(RED); return }
        status.text = "Vérification…"; status.setTextColor(MUTED)
        Thread {
            val err = klipy.check()
            runOnUiThread {
                if (err == null) { status.text = "✓ Clé valide : l'onglet Klipy du clavier est prêt."; status.setTextColor(GREEN) }
                else { status.text = "Clé enregistrée, mais : $err"; status.setTextColor(RED) }
                onResume()
            }
        }.start()
    }

    private fun showFilter() {
        segs.forEach {
            val on = it.tag == klipy.filter
            it.background = if (on) round(ACCENT, 12f) else null
            it.setTextColor(if (on) 0xFFFFFFFF.toInt() else INK)
            it.paint.isFakeBoldText = on
        }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun label(s: String) = text(s.uppercase(), 11f, MUTED).apply {
        letterSpacing = 0.08f; typeface = Typeface.MONOSPACE; setPadding(0, dp(24f), 0, dp(8f))
    }

    private fun card(s: String) = text(s, 13.5f, INK).apply {
        background = round(CARD, 12f); setPadding(dp(14f), dp(12f), dp(14f), dp(12f)); setLineSpacing(0f, 1.25f)
    }

    private fun button(s: String, primary: Boolean, onClick: () -> Unit) = text(s, 14.5f, if (primary) 0xFFFFFFFF.toInt() else ACCENT, bold = primary).apply {
        gravity = Gravity.CENTER; setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        background = if (primary) round(ACCENT, 12f) else round(0, 12f).apply { setStroke(dp(1.2f), ACCENT) }
        setOnClickListener { onClick() }
    }

    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = r * density }

    companion object {
        private const val BG = 0xFFF7F7F9.toInt()
        private const val CARD = 0xFFE8EAEE.toInt()
        private const val INK = 0xFF15181D.toInt()
        private const val MUTED = 0xFF6A7180.toInt()
        private const val ACCENT = 0xFF2C55E0.toInt()
        private const val GREEN = 0xFF2E8B57.toInt()
        private const val RED = 0xFFC0392B.toInt()
    }
}

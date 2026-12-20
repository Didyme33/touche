package com.didyme.touche.ui

import com.didyme.touche.L
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import com.didyme.touche.R
import com.didyme.touche.ime.Carnet
import com.didyme.touche.predict.Miss

/** Le carnet des ratés : les plus récents d'abord ; toucher pour écrire ce que vous vouliez. */
class CarnetActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        com.didyme.touche.Lang.override()?.let { applyOverrideConfiguration(it) }
    }

    private var items: List<Miss> = emptyList()
    private lateinit var empty: TextView
    private lateinit var help: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_carnet)
        empty = findViewById(R.id.empty)
        help = findViewById(R.id.help)
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, p, _ -> edit(items[p]) }
        findViewById<TextView>(R.id.export).setOnClickListener { export(this) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        Thread {
            val all = Carnet.get(this).all()
            runOnUiThread {
                items = all
                help.text = L("${all.size} raté${if (all.size > 1) "s" else ""} · toucher pour ajouter ce que vous vouliez écrire, ou supprimer.", "${all.size} miss${if (all.size > 1) "es" else ""} · tap to add what you meant to write, or delete.")
                empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
                adapter.notifyDataSetChanged()
            }
        }.start()
    }

    private fun edit(m: Miss) {
        val field = EditText(this).apply {
            setText(m.note); hint = L("Ce que je voulais écrire", "What I meant to write")
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field) }
        AlertDialog.Builder(this)
            .setTitle(m.typed.ifEmpty { m.kind.label })
            .setView(box)
            .setPositiveButton(L("Enregistrer", "Save")) { _, _ -> change { Carnet.get(this).setNote(m.time, field.text.toString()) } }
            .setNeutralButton(L("Supprimer", "Delete")) { _, _ -> change { Carnet.get(this).delete(m.time) } }
            .setNegativeButton(L("Annuler", "Cancel"), null)
            .show()
    }

    private fun change(f: () -> Unit) {
        Thread { f(); Carnet.save(this); runOnUiThread { refresh() } }.start()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(p: Int) = items[p]
        override fun getItemId(p: Int) = items[p].time
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val m = items[p]
            val v = convert ?: layoutInflater.inflate(R.layout.item_miss, parent, false)
            val ago = DateUtils.getRelativeTimeSpanString(m.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            v.findViewById<TextView>(R.id.top).text = "${m.kind.label} · $ago"
            v.findViewById<TextView>(R.id.word).text = buildString {
                append(m.typed)
                if (m.proposed.isNotEmpty()) append(" → ").append(m.proposed)
                if (m.final.isNotEmpty() && m.final != m.typed) append(" → ").append(m.final)
                if (m.kind == Miss.Kind.UNDONE) append(L("  (annulé)", "  (undone)"))
                if (m.note.isNotEmpty()) append(L("   (voulu : ", "   (meant: ")).append(m.note).append(')')
            }
            v.findViewById<TextView>(R.id.ctx).text = buildString {
                append("« ").append(m.before.ifEmpty { "" }).append(" … »")
                if (m.bar.isNotEmpty()) append(L(" · barre : ", " · bar: ")).append(m.bar.joinToString(" · "))
            }
            return v
        }
    }

    companion object {
        /** Partage le carnet en texte, vers l'app choisie (rien ne part sans ce choix). */
        fun export(ctx: Context) {
            Thread {
                val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
                val text = Carnet.get(ctx).export(version, System.currentTimeMillis())
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, L("Touche, carnet des ratés", "Touche, misses log"))
                    .putExtra(Intent.EXTRA_TEXT, text)
                val chooser = Intent.createChooser(send, L("Exporter le carnet", "Export the log")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                android.os.Handler(android.os.Looper.getMainLooper()).post { ctx.startActivity(chooser) }
            }.start()
        }
    }
}

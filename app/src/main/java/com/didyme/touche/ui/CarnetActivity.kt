package com.didyme.touche.ui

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
                help.text = "${all.size} raté${if (all.size > 1) "s" else ""} · toucher pour ajouter ce que vous vouliez écrire, ou supprimer."
                empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
                adapter.notifyDataSetChanged()
            }
        }.start()
    }

    private fun edit(m: Miss) {
        val field = EditText(this).apply {
            setText(m.note); hint = "Ce que je voulais écrire"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(field) }
        AlertDialog.Builder(this)
            .setTitle(m.typed.ifEmpty { m.kind.label })
            .setView(box)
            .setPositiveButton("Enregistrer") { _, _ -> change { Carnet.get(this).setNote(m.time, field.text.toString()) } }
            .setNeutralButton("Supprimer") { _, _ -> change { Carnet.get(this).delete(m.time) } }
            .setNegativeButton("Annuler", null)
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
                if (m.kind == Miss.Kind.UNDONE) append("  (annulé)")
                if (m.note.isNotEmpty()) append("   (voulu : ").append(m.note).append(')')
            }
            v.findViewById<TextView>(R.id.ctx).text = buildString {
                append("« ").append(m.before.ifEmpty { "" }).append(" … »")
                if (m.bar.isNotEmpty()) append(" · barre : ").append(m.bar.joinToString(" · "))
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
                    .putExtra(Intent.EXTRA_SUBJECT, "Touche, carnet des ratés")
                    .putExtra(Intent.EXTRA_TEXT, text)
                val chooser = Intent.createChooser(send, "Exporter le carnet").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                android.os.Handler(android.os.Looper.getMainLooper()).post { ctx.startActivity(chooser) }
            }.start()
        }
    }
}

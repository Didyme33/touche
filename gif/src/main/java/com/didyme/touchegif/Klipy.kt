package com.didyme.touchegif

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Collections

/**
 * Klipy, tel que Touche GIF l'utilise : la clé que vous collez, un filtre de contenu, et rien
 * d'autre. Jamais de `customer_id` (sans lui, Klipy n'envoie pas non plus de publicité) ; la
 * langue est « fr ». Les médias ne sont lus que depuis les adresses que Klipy vient de renvoyer,
 * et jamais gardés.
 */
class Klipy(context: Context) {
    private val prefs = context.getSharedPreferences("klipy", Context.MODE_PRIVATE)

    var key: String
        get() = prefs.getString("key", "")!!
        set(v) = prefs.edit().putString("key", v.trim()).apply()

    /** off, low, medium, high (vocabulaire de Klipy). */
    var filter: String
        get() = prefs.getString("filter", "medium")!!
        set(v) = prefs.edit().putString("filter", v).apply()

    // --- Compteur du jour (rien d'autre n'est retenu : ni recherches, ni GIF) ------------------

    val searchesToday get() = today("searches")
    val sentToday get() = today("sent")

    private fun today(name: String) = if (prefs.getString("day", "") == LocalDate.now().toString()) prefs.getInt(name, 0) else 0

    @Synchronized
    fun count(name: String) {
        val d = LocalDate.now().toString()
        val e = prefs.edit()
        if (prefs.getString("day", "") != d) e.putString("day", d).putInt("searches", 0).putInt("sent", 0)
        e.putInt(name, today(name) + 1).apply()
    }

    // --- Recherche ------------------------------------------------------------------------------

    class Item(
        val id: String, val title: String,
        /** Vignette animée (webp « sm »), et le GIF à envoyer (« md », sinon « sm »). */
        val thumb: String, val thumbW: Int, val thumbH: Int,
        val gif: String, val webp: String,
    )

    class Page(val items: List<Item>, val hasNext: Boolean)

    /** Une erreur que l'on sait expliquer. */
    class Failure(val code: String, message: String) : IOException(message)

    /** [query] vide : les tendances. */
    fun page(query: String, page: Int, perPage: Int = 24): Page {
        val k = key.ifEmpty { throw Failure("nokey", "Pas de clé Klipy") }
        val base = "$API/${enc(k)}/gifs/" + if (query.isBlank()) "trending" else "search"
        val params = buildList {
            if (query.isNotBlank()) add("q=" + enc(query.trim()))
            add("page=$page"); add("per_page=$perPage"); add("locale=fr"); add("content_filter=" + enc(filter))
        }
        val json = get("$base?" + params.joinToString("&"))
        if (query.isNotBlank() && page == 1) count("searches")
        val o = JSONObject(json)
        if (!o.optBoolean("result", true)) throw Failure("refused", o.optString("message", "Refusé par Klipy"))
        val data = o.optJSONObject("data") ?: throw Failure("format", "Réponse inattendue")
        val arr = data.optJSONArray("data") ?: throw Failure("format", "Réponse inattendue")
        val items = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val it = arr.getJSONObject(i)
            // Les publicités ne viennent qu'avec un customer_id, que l'on n'envoie jamais.
            if (it.optString("type") == "ad") continue
            val file = it.optJSONObject("file") ?: continue
            val sm = file.optJSONObject("sm")
            val md = file.optJSONObject("md")
            val thumb = sm?.optJSONObject("webp") ?: sm?.optJSONObject("gif") ?: continue
            val gif = md?.optJSONObject("gif") ?: sm?.optJSONObject("gif") ?: continue
            val webp = md?.optJSONObject("webp") ?: sm?.optJSONObject("webp")
            items += Item(
                it.optString("id"), it.optString("title"),
                thumb.getString("url"), thumb.optInt("width"), thumb.optInt("height"),
                gif.getString("url"), webp?.optString("url") ?: "",
            )
        }
        if (allowed.size > 3000) allowed.clear() // les pages anciennes ne s'affichent plus
        items.forEach { allowed += it.thumb; allowed += it.gif; if (it.webp.isNotEmpty()) allowed += it.webp }
        return Page(items, data.optBoolean("has_next", false))
    }

    /** Vérifie la clé : une tendance, un seul résultat. */
    fun check(): String? = try { page("", 1, 1); null } catch (e: Failure) { e.message } catch (e: Exception) { e.message ?: e.toString() }

    // --- Médias ---------------------------------------------------------------------------------

    /** Seules les adresses renvoyées par Klipy peuvent être lues (pas un relais vers n'importe où). */
    fun open(url: String): InputStream {
        if (url !in allowed || !url.startsWith("https://")) throw Failure("url", "Adresse inconnue")
        val c = connect(url)
        if (c.responseCode != 200) { c.disconnect(); throw Failure("http", "Média : HTTP ${c.responseCode}") }
        return c.inputStream
    }

    private fun get(url: String): String {
        val c = connect(url)
        try {
            val code = c.responseCode
            when {
                // Clé inconnue : Klipy répond 404 {"result":false,"errors":{"message":["The provided API key is invalid."]}}.
                code == 401 || code == 403 || (code == 404 && "API key" in (c.errorStream?.bufferedReader()?.use { it.readText() } ?: "")) ->
                    throw Failure("key", "Clé refusée par Klipy : vérifiez-la (copiée en entier ?)")
                code == 429 -> throw Failure("limit", "Limite atteinte : 100 recherches par heure en mode test")
                code != 200 -> throw Failure("http", "Klipy : HTTP $code")
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000; readTimeout = 15000
        setRequestProperty("Accept-Language", "fr")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val API = "https://api.klipy.com/api/v1"
        /** Partagé par toutes les instances du processus. */
        private val allowed: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

        fun log(msg: String) = Log.i("ToucheGIF", msg)
    }
}

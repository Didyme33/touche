package com.didyme.touchegif

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import java.util.concurrent.Executors

/**
 * Ce que le clavier demande à Touche GIF, réservé aux apps signées avec la même clé :
 *
 * - `call("state")` : y a-t-il une clé ;
 * - `call("page", requête, {page})` : une page de résultats (requête vide : tendances) ;
 * - `call("sent")` : un GIF a été envoyé (compteur du jour) ;
 * - `openFile(content://…/media?u=<adresse>)` : le média, lu à l'instant depuis Klipy et passé
 *   tel quel par un tuyau, sans copie.
 */
class KlipyProvider : ContentProvider() {
    private val klipy by lazy { Klipy(context!!) }
    private val io = Executors.newFixedThreadPool(4)

    override fun onCreate() = true

    private fun allowed() = context!!.checkCallingPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        // `call` n'est pas couvert par la permission du fournisseur : on vérifie à la main.
        if (!allowed()) throw SecurityException("Réservé au clavier Touche")
        val out = Bundle()
        when (method) {
            "state" -> out.putBoolean("key", klipy.key.isNotEmpty())
            "sent" -> klipy.count("sent")
            "page" -> try {
                val p = klipy.page(arg ?: "", extras?.getInt("page", 1) ?: 1)
                out.putStringArray("ids", p.items.map { it.id }.toTypedArray())
                out.putStringArray("titles", p.items.map { it.title }.toTypedArray())
                out.putStringArray("thumbs", p.items.map { it.thumb }.toTypedArray())
                out.putIntArray("thumbW", p.items.map { it.thumbW }.toIntArray())
                out.putIntArray("thumbH", p.items.map { it.thumbH }.toIntArray())
                out.putStringArray("gifs", p.items.map { it.gif }.toTypedArray())
                out.putStringArray("webps", p.items.map { it.webp }.toTypedArray())
                out.putBoolean("hasNext", p.hasNext)
            } catch (e: Klipy.Failure) {
                out.putString("error", e.code); out.putString("message", e.message)
            } catch (e: Exception) {
                out.putString("error", "network"); out.putString("message", "Klipy injoignable : ${e.message ?: e}")
            }
        }
        return out
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Lecture seule")
        val url = uri.getQueryParameter("u") ?: throw FileNotFoundException("adresse absente")
        val (read, write) = ParcelFileDescriptor.createReliablePipe()
        io.execute {
            try {
                klipy.open(url).use { input ->
                    ParcelFileDescriptor.AutoCloseOutputStream(write).use { input.copyTo(it, 1 shl 16) }
                }
            } catch (e: Exception) {
                runCatching { write.closeWithError(e.message ?: "erreur") }
            }
        }
        return read
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val PERMISSION = "com.didyme.touchegif.permission.KLIPY"
    }
}

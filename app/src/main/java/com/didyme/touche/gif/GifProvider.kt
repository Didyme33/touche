package com.didyme.touche.gif

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Donne à l'app qui reçoit un GIF (de Mes GIF, ou de Klipy le temps de l'envoi) ou un sticker (Signal, Molly…) le droit de lire ce seul fichier, le temps de
 * l'envoi (permission accordée par `commitContent`). Non exporté : personne d'autre n'y accède.
 */
class GifProvider : ContentProvider() {
    override fun onCreate() = true

    /** Le fichier et son type : l'original (« id.webp »), ou sa version GIF (« id.v.gif »). */
    private fun lookup(uri: Uri): Pair<File, String>? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        // Un sticker : « sticker/id.webp », sa version PNG « sticker/id.p.png » ou WhatsApp « sticker/id.w.webp ».
        if (uri.pathSegments.size == 2 && uri.pathSegments[0] == "sticker") {
            val st = Media.stickers(ctx)
            for (g in st.all()) {
                if (g.fileName == name) return st.file(g) to g.mime
                if (g.id + MyGifs.PNG_VERSION == name) return st.pngVersion(g).takeIf { it.exists() }?.let { it to "image/png" }
                if (g.id + MyGifs.WA_VERSION == name) return st.waVersion(g).takeIf { it.exists() }?.let { it to "image/webp" }
            }
            return null
        }
        // Un GIF de Klipy en cours d'envoi (effacé ensuite).
        if (name.startsWith("klipy-")) {
            val f = java.io.File(KlipyClient.dir(ctx), name).takeIf { it.exists() } ?: return null
            return f to if (name.endsWith(".gif")) "image/gif" else "image/webp"
        }
        val gifs = Media.gifs(ctx)
        for (g in gifs.all()) {
            if (g.fileName == name) return gifs.file(g) to g.mime
            if (g.id + MyGifs.GIF_VERSION == name) return gifs.gifVersion(g).takeIf { it.exists() }?.let { it to "image/gif" }
        }
        return null
    }

    private fun fileOf(uri: Uri): File = lookup(uri)?.first ?: throw FileNotFoundException(uri.lastPathSegment)

    override fun getType(uri: Uri): String? = lookup(uri)?.second

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Lecture seule")
        return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
        val f = fileOf(uri)
        return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf(f.name, f.length())) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

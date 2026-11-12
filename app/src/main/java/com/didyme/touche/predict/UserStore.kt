package com.didyme.touche.predict

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Les mots appris, chiffrés sur le téléphone (AES-GCM). La clé vit dans le Keystore Android :
 * elle ne quitte jamais la puce de sécurité et disparaît avec l'app.
 */
class UserStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "user-words.bin")

    fun load(into: UserWords) {
        if (!file.exists()) return
        try {
            val data = file.readBytes()
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV))
            into.load(String(c.doFinal(data, IV, data.size - IV), Charsets.UTF_8))
        } catch (e: Exception) {
            // Clé perdue (restauration, réinstallation) : on repart de zéro plutôt que de planter.
            file.delete()
        }
    }

    fun save(words: UserWords) {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val body = c.doFinal(words.serialize().toByteArray(Charsets.UTF_8))
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(c.iv + body)
        tmp.renameTo(file)
    }

    fun delete() { file.delete() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "touche-user-words"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}

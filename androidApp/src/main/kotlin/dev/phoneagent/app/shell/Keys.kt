package dev.phoneagent.app.shell

import android.annotation.SuppressLint
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys. They lie encrypted in private storage; the key that opens them stays inside the Android Keystore.
 * Slow calls: use them off the main thread, [has] excepted.
 */
@SuppressLint("ApplySharedPref") // Already off the main thread, and the caller wants to know that the key is on the disk.
class Keys(context: Context) : KeyBox {
    private val stored = context.getSharedPreferences("keys", Context.MODE_PRIVATE)

    override fun has(brainId: String): Boolean = stored.contains(brainId)

    override fun write(brainId: String, key: String?) {
        val text = key?.trim().orEmpty()
        if (text.isEmpty()) {
            stored.edit().remove(brainId).commit()
            return
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, secret() ?: create())
        cipher.updateAAD(brainId.toByteArray())
        val sealed = cipher.doFinal(text.toByteArray())
        stored.edit().putString(brainId, encode(cipher.iv) + ":" + encode(sealed)).commit()
    }

    /** Null when there is none, or when the phone can no longer open it. In that case it is forgotten, so that the app asks again. */
    override fun read(brainId: String): String? {
        val (iv, sealed) = stored.getString(brainId, null)?.split(":")?.map { Base64.decode(it, Base64.NO_WRAP) } ?: return null
        val secret = secret() ?: return forget(brainId)
        return try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv))
            cipher.updateAAD(brainId.toByteArray())
            String(cipher.doFinal(sealed))
        } catch (_: AEADBadTagException) {
            forget(brainId)
        } catch (_: KeyPermanentlyInvalidatedException) {
            forget(brainId)
        }
    }

    private fun forget(brainId: String): String? {
        stored.edit().remove(brainId).commit()
        return null
    }

    private fun secret(): SecretKey? = KeyStore.getInstance(STORE).apply { load(null) }.getKey(ALIAS, null) as SecretKey?

    private fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "brain-keys"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}

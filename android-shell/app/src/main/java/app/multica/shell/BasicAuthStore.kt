package app.multica.shell

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class BasicCredentials(val username: String, val password: String) {
    fun header(): String = "Basic " + Base64.encodeToString(
        "$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP
    )
}

internal class BasicAuthStore(context: Context) {
    private val prefs = context.getSharedPreferences("basic_auth", Context.MODE_PRIVATE)
    private val keyStore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun read(scope: String): BasicCredentials? = runCatching {
        val saved = prefs.getString(id(scope), null)?.split(':', limit = 2) ?: return null
        val key = keyStore.getKey(ALIAS, null) as? SecretKey ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, decode(saved[0])))
        cipher.updateAAD(scope.toByteArray())
        val values = JSONArray(cipher.doFinal(decode(saved[1])).toString(Charsets.UTF_8))
        BasicCredentials(values.getString(0), values.getString(1))
    }.getOrNull()

    fun save(scope: String, credentials: BasicCredentials): Boolean = runCatching {
        val key = keyStore.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(scope.toByteArray())
        val content = JSONArray().put(credentials.username).put(credentials.password).toString()
        prefs.edit().putString(id(scope), "${encode(cipher.iv)}:${encode(cipher.doFinal(content.toByteArray()))}").commit()
    }.getOrDefault(false)

    fun forget(scope: String) {
        prefs.edit().remove(id(scope)).apply()
    }

    fun clear(): Boolean {
        val removedKey = runCatching { keyStore.deleteEntry(ALIAS) }.isSuccess
        return prefs.edit().clear().commit() || removedKey
    }

    private fun id(scope: String) = encode(MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()))
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(value: String) = Base64.decode(value, Base64.NO_WRAP)

    private companion object {
        const val ALIAS = "multica.shell.basic_auth.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

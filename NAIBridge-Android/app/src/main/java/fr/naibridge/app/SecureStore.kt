package fr.naibridge.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secrets (Rule34 credentials, Ollama Web Search key) encrypted with an AES-GCM key
 * that never leaves the Android Keystore. Nothing is bundled in the APK.
 */
class SecureStore(context: Context) {
    private val prefs = context.getSharedPreferences("secure", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun put(name: String, value: String?) {
        if (value.isNullOrEmpty()) { prefs.edit().remove(name).apply(); return }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String {
        val stored = prefs.getString(name, null) ?: return ""
        return try {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    companion object {
        private const val ALIAS = "nai-bridge-secrets"
        const val RULE34_USER = "rule34_user_id"
        const val RULE34_KEY = "rule34_api_key"
        const val OLLAMA_WEB_KEY = "ollama_web_search_key"
    }
}

/** Non-secret preferences. */
class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var ollamaUrl: String
        get() = prefs.getString("ollama_url", "") ?: ""
        set(v) = prefs.edit().putString("ollama_url", v.trim().trimEnd('/')).apply()
    var selectedModel: String
        get() = prefs.getString("selected_model", "") ?: ""
        set(v) = prefs.edit().putString("selected_model", v).apply()
    var webSearch: Boolean
        get() = prefs.getBoolean("web_search", false)
        set(v) = prefs.edit().putBoolean("web_search", v).apply()
    var downloadId: Long
        get() = prefs.getLong("model_download_id", -1)
        set(v) = prefs.edit().putLong("model_download_id", v).apply()
    var downloadModel: String
        get() = prefs.getString("model_download_name", "") ?: ""
        set(v) = prefs.edit().putString("model_download_name", v).apply()
}

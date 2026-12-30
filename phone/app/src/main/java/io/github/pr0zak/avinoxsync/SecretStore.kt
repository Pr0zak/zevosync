package io.github.pr0zak.avinoxsync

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
 * Secrets (API keys, tokens) kept on this phone only, encrypted with an
 * AES-GCM key that never leaves the Android Keystore. They are not in the
 * ride database or any backup, and cannot be read on another device.
 */
class SecretStore(context: Context) {
    private val sp = context.getSharedPreferences("avinox_secrets", Context.MODE_PRIVATE)

    fun get(name: String): String? {
        OLD_NAMES[name]?.let { old ->
            if (!sp.contains(name) && sp.contains(old)) sp.edit().putString(name, sp.getString(old, null)).remove(old).commit()
        }
        val v = sp.getString(name, null) ?: return null
        return runCatching {
            val raw = Base64.decode(v, Base64.NO_WRAP)
            val c = Cipher.getInstance(TRANSFORM)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV))
            String(c.doFinal(raw, IV, raw.size - IV), Charsets.UTF_8)
        }.getOrNull() // a key from another install or device cannot be read
    }

    fun put(name: String, value: String?) {
        if (value.isNullOrEmpty()) { sp.edit().remove(name).commit(); return }
        val out = try {
            encrypt(value)
        } catch (e: java.security.GeneralSecurityException) {
            // The Keystore key was lost or invalidated (an OS reset): start a
            // new one. Secrets saved under the old key can no longer be read.
            synchronized(LOCK) { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
            encrypt(value)
        }
        sp.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).commit()
    }

    /** Removes the GitHub sign-in that versions before 0.24 kept for uploading the log. */
    fun dropGitHubSignIn() { if (sp.contains("github_token")) sp.edit().remove("github_token").apply() }

    private fun encrypt(value: String): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
    }

    private fun key(): SecretKey = synchronized(LOCK) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return@synchronized it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        gen.generateKey()
    }

    companion object {
        private val LOCK = Any()

        /**
         * Keys and tokens go into HTTP headers: only printable ASCII without
         * spaces is accepted (a pasted zero-width space or newline would make
         * the header call fail with the secret in its error message).
         */
        fun isHeaderSafe(v: String) = v.isNotEmpty() && v.all { it.code in 0x21..0x7E }

        private const val ALIAS = "avinox_secrets"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV = 12

        const val ANTHROPIC_KEY = "anthropic_api_key"
        const val HEALTH_TOKEN = "health_token"
        /** The webhook ID Home Assistant gave this phone; whoever has it can write to the bike's sensors. */
        const val HA_WEBHOOK = "home_assistant_webhook"
        const val MQTT_PASSWORD = "mqtt_password"
        /** Names before app 0.14, moved on first read. */
        private val OLD_NAMES = mapOf(HEALTH_TOKEN to "myvitals_token")
        const val DASHBOARD_PASSCODE = "dashboard_passcode"
    }
}

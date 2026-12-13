package com.iptvdoom.app.data.integrations

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

private val Context.secretsStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")

/** Nombres de las claves guardadas (una por dato sensible de cada servicio). */
object SecretKeys {
    const val RD_TOKEN = "rd_token"
    const val TORBOX_KEY = "torbox_key"
    const val TMDB_KEY = "tmdb_key"
    const val OMDB_KEY = "omdb_key"
    const val TRAKT_CLIENT_ID = "trakt_client_id"
    const val TRAKT_CLIENT_SECRET = "trakt_client_secret"
    const val TRAKT_ACCESS = "trakt_access"
    const val TRAKT_REFRESH = "trakt_refresh"
    const val TRAKT_EXPIRES = "trakt_expires"
    const val TRAKT_USER = "trakt_user"
}

/**
 * Almacén cifrado de claves de API y tokens. Cifra con AES-256-GCM usando
 * una clave del Android Keystore (nunca sale del hardware/TEE) y guarda el
 * resultado en DataStore. Si el Keystore se reinicia (p. ej. tras restaurar
 * un respaldo), los valores ilegibles se descartan y hay que volver a
 * introducirlos.
 */
@Singleton
class SecretStore @Inject constructor(@ApplicationContext private val context: Context) {

    private val alias = "iptvdoom_secrets_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
    }.getOrNull()

    suspend fun get(name: String): String? {
        val raw = context.secretsStore.data.first()[stringPreferencesKey(name)] ?: return null
        return decrypt(raw)?.takeIf { it.isNotBlank() }
    }

    suspend fun set(name: String, value: String?) {
        context.secretsStore.edit { p ->
            if (value.isNullOrBlank()) p.remove(stringPreferencesKey(name))
            else p[stringPreferencesKey(name)] = encrypt(value.trim())
        }
    }

    suspend fun remove(vararg names: String) {
        context.secretsStore.edit { p -> names.forEach { p.remove(stringPreferencesKey(it)) } }
    }

    /** Nombres de claves guardadas (sin descifrar), para refrescar la interfaz. */
    val storedNames: Flow<Set<String>> = context.secretsStore.data.map { p -> p.asMap().keys.map { it.name }.toSet() }
}

package com.iptvdoom.app.data.repository

import com.iptvdoom.app.data.settings.SettingsRepository
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PIN del control parental. Se guarda "sal:hash" (SHA-256), nunca el PIN
 * en claro. Además recuerda si ya se desbloqueó en esta sesión.
 */
@Singleton
class ParentalRepository @Inject constructor(
    private val settings: SettingsRepository,
) {
    private val _unlocked = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Cambia al desbloquear/bloquear: las listas se refrescan solas. */
    val unlocked: kotlinx.coroutines.flow.StateFlow<Boolean> = _unlocked
    var unlockedThisSession: Boolean
        get() = _unlocked.value
        private set(v) { _unlocked.value = v }

    suspend fun setPin(pin: String) {
        require(pin.length in 4..8 && pin.all { it.isDigit() }) { "El PIN debe tener de 4 a 8 dígitos." }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.toHex()
        settings.setPinHash("$salt:${hash(salt, pin)}")
        unlockedThisSession = false
    }

    suspend fun removePin() {
        settings.setPinHash(null)
        unlockedThisSession = false
    }

    suspend fun verify(pin: String): Boolean {
        val stored = settings.current().pinHash ?: return true
        val salt = stored.substringBefore(':')
        val ok = MessageDigest.isEqual(
            stored.substringAfter(':').toByteArray(), hash(salt, pin).toByteArray()
        )
        if (ok) unlockedThisSession = true
        return ok
    }

    fun lock() { unlockedThisSession = false }

    private fun hash(salt: String, pin: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt$pin".toByteArray()).toHex()

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}

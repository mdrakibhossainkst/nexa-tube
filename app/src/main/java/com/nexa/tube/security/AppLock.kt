package com.nexa.tube.security

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.nexa.tube.NexaApp
import com.nexa.tube.util.tr
import java.security.MessageDigest

object AppLock {
    /** Salted SHA-256 of a PIN (salt = random install id; PIN never stored in plain text). */
    fun hash(pin: String): String {
        val salt = NexaApp.settings.value.installId
        return MessageDigest.getInstance("SHA-256").digest("$salt:nexatube:$pin".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun check(pin: String, hash: String?): Boolean = hash != null && hash(pin) == hash

    fun biometricAvailable(a: FragmentActivity): Boolean =
        BiometricManager.from(a).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    fun promptBiometric(a: FragmentActivity, onOk: () -> Unit) {
        if (!biometricAvailable(a)) return
        val prompt = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onOk() }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(tr("NexaTube আনলক করুন", "Unlock NexaTube"))
            .setSubtitle(tr("আঙুলের ছাপ বা মুখ দিয়ে", "Use your fingerprint or face"))
            .setNegativeButtonText(tr("PIN দিন", "Use PIN"))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        runCatching { prompt.authenticate(info) }
    }
}

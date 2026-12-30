package com.prakhar.calmlauncher

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/** PIN storage for hidden apps: "salt:hash" (PBKDF2), never the PIN itself. Pure, unit-tested. */
object HiddenPin {
    fun valid(pin: String) = pin.length in 4..8 && pin.all { it in '0'..'9' }

    /** Lock after every 5th wrong PIN in a row, longer each time: 30 s, 1 min, 5 min, 15 min, then 1 h. */
    fun lockoutMs(fails: Int): Long {
        if (fails <= 0 || fails % 5 != 0) return 0L
        val steps = listOf(30_000L, 60_000L, 300_000L, 900_000L, 3_600_000L)
        return steps[(fails / 5 - 1).coerceAtMost(steps.size - 1)]
    }

    fun make(pin: String, salt: ByteArray = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }): String =
        hex(salt) + ":" + hex(hash(pin, salt))

    fun verify(stored: String?, pin: String): Boolean {
        val parts = stored?.split(":") ?: return false
        if (parts.size != 2) return false
        val salt = unhex(parts[0]) ?: return false
        return java.security.MessageDigest.isEqual(hex(hash(pin, salt)).toByteArray(), parts[1].toByteArray())
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 20000, 256)
        return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String): ByteArray? =
        if (s.length % 2 != 0) null else try { ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } } catch (e: Exception) { null }
}

/** How long the secret hold lasts before the hidden-apps PIN is asked: longer than a normal long-press. */
const val HOLD_MS = 1500L

/**
 * The hidden-apps lock: a secret PIN (asked after holding "New Folder" for [HOLD_MS], or from Settings).
 * Setting or changing the PIN needs the phone's own fingerprint / face / screen lock first.
 */
object HiddenLock {

    /** Ask for the PIN, then run [onOk]. With no PIN yet, offer to create one (after phone authentication). */
    fun unlock(a: Activity, prefs: Prefs, onOk: () -> Unit) {
        if (prefs.hiddenPin == null) {
            AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Set a PIN")
                .setMessage("Hidden apps open with a PIN only you know. Set one now?")
                .setPositiveButton("Set PIN") { _, _ -> changePin(a, prefs, onOk) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (lockedMessage(a, prefs)) return
        pinDialog(a, "Enter PIN", null) { pin ->
            if (lockedMessage(a, prefs)) return@pinDialog
            if (HiddenPin.verify(prefs.hiddenPin, pin)) { prefs.hiddenFails = 0; onOk() }
            else {
                val fails = prefs.hiddenFails + 1
                prefs.hiddenFails = fails
                val lock = HiddenPin.lockoutMs(fails)
                if (lock > 0) { prefs.lockHidden(lock, bootCount(a)); lockedMessage(a, prefs) }
                else toast(a, "Wrong PIN")
            }
        }
    }

    /** True (and says so) while PIN entry is locked after too many wrong tries. Kept in prefs, so a restart doesn't reset it. */
    private fun lockedMessage(a: Activity, prefs: Prefs): Boolean {
        val left = prefs.hiddenLockLeft(bootCount(a))
        if (left <= 0) return false
        val s = (left + 999) / 1000
        toast(a, "Too many attempts. Try again in " + if (s >= 60) "${(s + 59) / 60} min" else "$s s")
        return true
    }

    /** Phone authentication → new PIN → confirm → saved. */
    fun changePin(a: Activity, prefs: Prefs, then: (() -> Unit)? = null) {
        deviceAuth(a, if (prefs.hiddenPin == null) "Set hidden apps PIN" else "Change hidden apps PIN") {
            pinDialog(a, "New PIN", "4–8 digits") { first ->
                if (!HiddenPin.valid(first)) { toast(a, "Use 4–8 digits"); return@pinDialog }
                pinDialog(a, "Confirm PIN", null) { second ->
                    if (second != first) { toast(a, "PINs didn't match"); return@pinDialog }
                    prefs.hiddenPin = HiddenPin.make(first)
                    prefs.hiddenFails = 0; prefs.clearHiddenLock()
                    toast(a, "PIN saved")
                    then?.invoke()
                }
            }
        }
    }

    /** Fingerprint / face / screen lock — required. With no screen lock on the phone, refuse and offer to set one. */
    private fun deviceAuth(a: Activity, title: String, onOk: () -> Unit) {
        val km = a.getSystemService(android.app.KeyguardManager::class.java)
        if (km == null || !km.isDeviceSecure) {
            AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Screen lock needed")
                .setMessage("To protect hidden apps, set a fingerprint, face or screen lock on your phone first.")
                .setPositiveButton("Open settings") { _, _ ->
                    try { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } catch (e: Exception) {}
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        android.hardware.biometrics.BiometricPrompt.Builder(a)
            .setTitle(title)
            .setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
            .build()
            .authenticate(android.os.CancellationSignal(), a.mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                    if (!a.isFinishing && !a.isDestroyed) onOk() // the screen may have been rebuilt meanwhile
                }
            })
    }

    private fun pinDialog(a: Activity, title: String, hint: String?, onDone: (String) -> Unit) {
        if (a.isFinishing || a.isDestroyed) return
        var submitted = false // keyboards may send Enter twice (down + up); submit once
        val submit = { text: String -> if (!submitted) { submitted = true; onDone(text) } }
        val d = a.resources.displayMetrics.density
        val field = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
            gravity = Gravity.CENTER; textSize = 24f; letterSpacing = 0.4f
            this.hint = hint
        }
        val box = FrameLayout(a).apply {
            val p = (24 * d).toInt(); setPadding(p, (8 * d).toInt(), p, 0)
            addView(field)
        }
        val dialog = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setView(box)
            .setPositiveButton("OK") { _, _ -> submit(field.text.toString()) }
            .setNegativeButton("Cancel", null)
            .create()
        field.setOnEditorActionListener { _, _, _ -> dialog.dismiss(); submit(field.text.toString()); true }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    private fun toast(a: Activity, s: String) = Toast.makeText(a, s, Toast.LENGTH_SHORT).show()
}

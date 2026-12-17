package com.tracepad.ui.auth

// The form checks before anything is sent. The same rules and words as web/src/features/auth/validate.ts.

/** Same rule as the server and contract/openapi.yaml: something@something.something, no spaces. */
private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
private const val MIN_PASSWORD = 8

/** BCrypt reads only the first 72 bytes, so the server refuses more. */
private const val MAX_PASSWORD_BYTES = 72

fun emailError(email: String): String? {
    val value = email.trim()
    if (value.isEmpty()) return "Enter an email address."
    if (value.length > 254 || !EMAIL.matches(value)) return "Enter a valid email address."
    return null
}

fun newPasswordError(password: String): String? {
    if (password.length < MIN_PASSWORD) return "Password must be at least 8 characters."
    // Eight spaces pass the length check, and login refuses a blank password.
    if (password.isBlank()) return "Enter a password."
    if (password.encodeToByteArray().size > MAX_PASSWORD_BYTES) return "Password must be at most 72 bytes."
    return null
}

fun existingPasswordError(password: String): String? {
    if (password.isEmpty()) return "Enter your password."
    if (password.encodeToByteArray().size > MAX_PASSWORD_BYTES) return "Password must be at most 72 bytes."
    return null
}

/** "1 change hasn't synced" or "3 changes haven't synced", for the log-out warning. */
fun unsyncedMessage(count: Int): String = if (count == 1) "1 change hasn't synced" else "$count changes haven't synced"

const val NETWORK_FAILURE_TEXT = "Can't reach Tracepad right now. Try again later. Nothing is lost."
const val EXPIRED_NOTICE = "Please log in again. Your unsent changes are kept and will upload after you log in."
const val REGISTER_OFFLINE_TEXT = "Registering needs internet."

/** What the login form says about a refused login. */
fun loginErrorText(status: Int, message: String): String = when (status) {
    401 -> "Email or password is wrong."
    429 -> "Too many tries. Try again in a few minutes."
    else -> message
}

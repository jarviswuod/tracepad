package com.tracepad.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tracepad.data.remote.ApiError
import com.tracepad.data.remote.AuthRepository
import com.tracepad.data.remote.NetworkError
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

const val AUTH_EMAIL_TAG = "auth-email"
const val AUTH_PASSWORD_TAG = "auth-password"
const val AUTH_SUBMIT_TAG = "auth-submit"
const val AUTH_ERROR_TAG = "auth-error"
const val AUTH_NOTICE_TAG = "auth-notice"

/** What went wrong, and whether to offer "Log in?" next to it. */
private data class Failure(val text: String, val offerLogin: Boolean = false)

private data class FieldErrors(val email: String?, val password: String?)

/** Log in. After a refused refresh it says the unsent changes are kept. */
@Composable
fun LoginScreen(auth: AuthRepository, expired: Boolean, onDone: () -> Unit, onRegister: () -> Unit, onBack: () -> Unit) {
    AuthForm(
        title = "Log in",
        submitLabel = "Log in",
        check = { email, password -> FieldErrors(emailError(email), existingPasswordError(password)) },
        submit = { email, password -> auth.login(email, password) },
        describe = { Failure(loginErrorText(it.status, it.message.orEmpty())) },
        notice = if (expired) EXPIRED_NOTICE else null,
        disabledReason = null,
        footer = { TextButton(onClick = onRegister) { Text("New here? Create an account") } },
        onDone = onDone,
        onBack = onBack,
    )
}

/** Create an account. Guest notes on this device join it. Offline, the button waits for a connection. */
@Composable
fun RegisterScreen(auth: AuthRepository, online: Boolean, onDone: () -> Unit, onLogin: () -> Unit, onBack: () -> Unit) {
    AuthForm(
        title = "Create your account",
        submitLabel = "Create account",
        check = { email, password -> FieldErrors(emailError(email), newPasswordError(password)) },
        submit = { email, password -> auth.register(email, password) },
        describe = {
            if (it.code == "email_in_use") Failure("That email already has an account.", offerLogin = true)
            else Failure(it.message.orEmpty())
        },
        notice = null,
        disabledReason = if (online) null else REGISTER_OFFLINE_TEXT,
        footer = { TextButton(onClick = onLogin) { Text("Already have an account? Log in") } },
        onDone = onDone,
        onBack = onBack,
        onLogin = onLogin,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthForm(
    title: String,
    submitLabel: String,
    check: (String, String) -> FieldErrors,
    submit: suspend (String, String) -> Unit,
    describe: (ApiError) -> Failure,
    notice: String?,
    disabledReason: String?,
    footer: @Composable () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    onLogin: (() -> Unit)? = null,
) {
    var email by rememberSaveable { mutableStateOf("") }
    // The password is never saved with the screen's state.
    var password by remember { mutableStateOf("") }
    var errors by remember { mutableStateOf(FieldErrors(null, null)) }
    var failure by remember { mutableStateOf<Failure?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)

    fun send() {
        if (busy || disabledReason != null) return
        val found = check(email, password)
        errors = found
        failure = null
        if (found.email != null || found.password != null) return
        busy = true
        scope.launch {
            try {
                submit(email, password)
                onDone()
            } catch (error: CancellationException) {
                throw error
            } catch (_: NetworkError) {
                failure = Failure(NETWORK_FAILURE_TEXT)
            } catch (error: ApiError) {
                failure = describe(error)
            } catch (_: Exception) {
                failure = Failure("Something went wrong. Try again.")
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(TracepadIcons.Back, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            notice?.let {
                Text(it, modifier = Modifier.testTag(AUTH_NOTICE_TAG), style = MaterialTheme.typography.bodyMedium)
            }
            failure?.let { shown ->
                Text(
                    shown.text,
                    modifier = Modifier.testTag(AUTH_ERROR_TAG),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (shown.offerLogin && onLogin != null) TextButton(onClick = onLogin) { Text("Log in?") }
            }
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier.fillMaxWidth().testTag(AUTH_EMAIL_TAG),
                label = { Text("Email") },
                singleLine = true,
                isError = errors.email != null,
                supportingText = errors.email?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth().testTag(AUTH_PASSWORD_TAG),
                label = { Text("Password") },
                singleLine = true,
                isError = errors.password != null,
                supportingText = errors.password?.let { { Text(it) } },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            )
            Button(
                onClick = ::send,
                enabled = !busy && disabledReason == null,
                modifier = Modifier.fillMaxWidth().testTag(AUTH_SUBMIT_TAG),
            ) { Text(submitLabel) }
            disabledReason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            footer()
        }
    }
}

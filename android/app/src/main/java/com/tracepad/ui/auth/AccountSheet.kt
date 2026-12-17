package com.tracepad.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tracepad.data.remote.AuthStatus
import com.tracepad.sync.SyncStatus
import com.tracepad.sync.syncLabel
import com.tracepad.ui.TracepadIcons
import kotlinx.coroutines.launch

const val ACCOUNT_BUTTON_TAG = "account-button"
const val ACCOUNT_SHEET_TAG = "account-sheet"
const val SYNC_STATUS_TAG = "sync-status"
const val LOGOUT_WARNING_TAG = "logout-warning"

/** The sync icon: a small cloud. Waiting and unreachable also say so in words. Hidden for a guest. */
@Composable
fun SyncStatusIcon(status: SyncStatus, modifier: Modifier = Modifier) {
    val icon = when (status) {
        SyncStatus.Synced -> TracepadIcons.CloudSynced
        SyncStatus.Syncing -> TracepadIcons.CloudSyncing
        SyncStatus.Offline -> TracepadIcons.CloudOffline
        is SyncStatus.Waiting -> TracepadIcons.CloudWaiting
        SyncStatus.Unreachable -> TracepadIcons.CloudUnreachable
    }
    val label = syncLabel(status)
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.testTag(SYNC_STATUS_TAG), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp), tint = tint)
        if (status is SyncStatus.Waiting || status == SyncStatus.Unreachable) {
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

/** The account button at the end of the Notes search bar. */
@Composable
fun AccountButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(ACCOUNT_BUTTON_TAG)) {
        Icon(TracepadIcons.Account, contentDescription = "Account", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The account sheet. A guest can log in or register. Signed in, it shows the email, the sync status and Log out.
 * After a refused login it asks the user to log in again. Log out with unsent changes warns first, offering
 * to sync first or to log out anyway, which loses them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(
    status: AuthStatus,
    email: String?,
    sync: SyncStatus,
    countUnsynced: suspend () -> Int,
    onLogin: () -> Unit,
    onRegister: () -> Unit,
    onSyncNow: () -> Unit,
    onLogout: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var unsynced by remember { mutableStateOf<Int?>(null) }
    fun close(then: () -> Unit) {
        scope.launch { sheet.hide() }.invokeOnCompletion {
            onDismiss()
            then()
        }
    }
    fun askToLogOut() {
        // Unsent changes are lost on log out, so say so first. This also holds while offline.
        scope.launch {
            val pending = countUnsynced()
            if (pending > 0) unsynced = pending else close(onLogout)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(ACCOUNT_SHEET_TAG),
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        dragHandle = { BottomSheetDefaults.DragHandle() },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (status) {
                AuthStatus.GUEST -> {
                    Text("Not signed in", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Your notes are saved on this phone. Sign in to sync them with your other devices.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = { close(onLogin) }, modifier = Modifier.fillMaxWidth()) { Text("Log in") }
                    OutlinedButton(onClick = { close(onRegister) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Create account")
                    }
                }
                AuthStatus.SIGNED_IN -> {
                    Text(email ?: "Signed in", style = MaterialTheme.typography.titleMedium)
                    SyncStatusIcon(sync)
                    OutlinedButton(onClick = ::askToLogOut, modifier = Modifier.fillMaxWidth()) { Text("Log out") }
                }
                AuthStatus.EXPIRED -> {
                    email?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                    Text(EXPIRED_NOTICE, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { close(onLogin) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Please log in again")
                    }
                    OutlinedButton(onClick = ::askToLogOut, modifier = Modifier.fillMaxWidth()) { Text("Log out") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    unsynced?.let { count ->
        AlertDialog(
            modifier = Modifier.testTag(LOGOUT_WARNING_TAG),
            onDismissRequest = { unsynced = null },
            title = { Text(unsyncedMessage(count)) },
            text = { Text("Logging out now removes them from this device for good.") },
            confirmButton = {
                TextButton(onClick = {
                    unsynced = null
                    close(onLogout)
                }) { Text("Log out anyway") }
            },
            dismissButton = {
                TextButton(onClick = {
                    unsynced = null
                    onSyncNow()
                }) { Text("Sync first") }
            },
        )
    }
}

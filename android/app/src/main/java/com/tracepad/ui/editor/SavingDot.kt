package com.tracepad.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.tracepad.ui.TracepadTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

const val SAVING_DOT_TAG = "saving-dot"

/** Filled while keystrokes are unsaved. A hollow ring once the draft is saved but not synced. Nothing after that. */
@Composable
fun SavingDot(state: SavingDotState, modifier: Modifier = Modifier) {
    val grey = TracepadTheme.extra.savingDot
    val (label, look) = when (state) {
        SavingDotState.SAVED -> return
        SavingDotState.UNSAVED -> "Unsaved" to Modifier.background(grey, CircleShape)
        SavingDotState.PENDING -> "Not synced yet" to Modifier.border(2.dp, grey, CircleShape)
    }
    Box(
        modifier = modifier
            .testTag(SAVING_DOT_TAG)
            .semantics { contentDescription = label }
            .size(10.dp)
            .then(look),
    )
}

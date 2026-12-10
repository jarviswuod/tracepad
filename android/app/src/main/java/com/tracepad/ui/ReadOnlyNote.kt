package com.tracepad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.domain.displayedBody

const val READ_ONLY_NOTE_TAG = "read-only-note"

/** A version's title and words, shown as text with no field to type in. Used for old versions and the trash. */
@Composable
fun ReadOnlyNote(version: NoteVersionEntity, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .testTag(READ_ONLY_NOTE_TAG)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        version.title?.let {
            Text(it, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
        }
        displayedBody(version.kind, version.body, version.checklistItems)?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

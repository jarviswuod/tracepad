package com.tracepad.ui.board

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tracepad.ui.TracepadIcons

const val CREATE_MENU_SCRIM_TAG = "create-menu-scrim"
const val CREATE_MENU_LIST_TAG = "create-menu-list"
const val CREATE_MENU_TEXT_TAG = "create-menu-text"

/** The create button's 56dp plus its 16dp gap, so the snackbar can sit above it. */
val CREATE_BUTTON_CLEARANCE = 72.dp

/**
 * Keep's create button at the bottom right. Tapping it opens a small menu: "List" on top, "Text" nearest
 * the button, which turns into an X. Tapping outside, the X, or Back closes it with no note made.
 * Fills its parent so a tap anywhere outside the menu can close it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CreateMenu(onCreate: (checklist: Boolean) -> Unit, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = expanded) { expanded = false }
    val pick = { checklist: Boolean ->
        expanded = false
        onCreate(checklist)
    }
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize()) {
        if (expanded) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(CREATE_MENU_SCRIM_TAG)
                    .pointerInput(Unit) { detectTapGestures { expanded = false } },
            )
        }
        // The menu's own padding puts the button 16dp from the end and bottom edges.
        FloatingActionButtonMenu(
            expanded = expanded,
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding(),
            horizontalAlignment = Alignment.End,
            button = {
                ToggleFloatingActionButton(
                    checked = expanded,
                    onCheckedChange = { expanded = it },
                    modifier = Modifier.semantics {
                        contentDescription = if (expanded) "Close menu" else "Create note"
                    },
                    containerColor = { colors.primaryContainer },
                ) {
                    Icon(
                        imageVector = if (checkedProgress > 0.5f) TracepadIcons.Close else TracepadIcons.Add,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            },
        ) {
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
            ) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CreateMenuItem("List", TracepadIcons.CheckBox, CREATE_MENU_LIST_TAG) { pick(true) }
                    CreateMenuItem("Text", TracepadIcons.TextNote, CREATE_MENU_TEXT_TAG) { pick(false) }
                }
            }
        }
    }
}

/** A 56dp pill in primaryContainer: a 24dp icon, then the word. */
@Composable
private fun CreateMenuItem(label: String, icon: ImageVector, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.height(56.dp).testTag(tag),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

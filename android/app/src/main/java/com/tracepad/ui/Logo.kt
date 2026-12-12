package com.tracepad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tracepad.R

/**
 * The Tracepad mark from icon.svg, navy tile included. Its colors are fixed. Decorative: it has no name.
 * In dark, a thin cream edge follows the tile (corner 14 of 64) so it doesn't melt into the page.
 */
@Composable
fun LogoMark(size: Dp, modifier: Modifier = Modifier) {
    val edge = TracepadTheme.extra.markBorder
    Image(
        painterResource(R.drawable.ic_logo_mark),
        contentDescription = null,
        modifier = modifier
            .size(size)
            .let { if (edge != null) it.border(1.dp, edge, RoundedCornerShape(size * (14f / 64f))) else it },
    )
}

/** The "Tracepad" letters, 180 by 36, tinted with the text color. Decorative: it has no name. */
@Composable
fun LogoWordmark(height: Dp, modifier: Modifier = Modifier) {
    Image(
        painterResource(R.drawable.ic_logo_wordmark),
        contentDescription = null,
        modifier = modifier.height(height).width(height * 5),
        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
    )
}

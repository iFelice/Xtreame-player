package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import it.felixvision.tv.R
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.ui.components.FocusMarqueeText
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.delay

internal const val ARCHIVE_GRID_COLUMNS = 5
internal const val ARCHIVE_GRID_TAG = "archive_grid"
internal const val ARCHIVE_GRID_BUTTON_TAG = "archive_view_grid"
internal const val ARCHIVE_LIST_BUTTON_TAG = "archive_view_list"

/** La tinta indica la vista attiva; il bordo indica il focus del telecomando. */
@Composable
internal fun ArchiveViewButtons(
    grid: Boolean,
    scale: UiScale,
    activeFocus: FocusRequester,
    onSelect: (Boolean) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
        for (isGrid in listOf(true, false)) {
            val active = grid == isGrid
            val background = if (active) FvpColors.Green.copy(alpha = 0.23f) else FvpColors.GlassSurface
            Card(
                onClick = { onSelect(isGrid) },
                modifier = Modifier
                    .size(scale.dp(40f))
                    .then(if (active) Modifier.focusRequester(activeFocus) else Modifier)
                    .semantics { selected = active }
                    .testTag(if (isGrid) ARCHIVE_GRID_BUTTON_TAG else ARCHIVE_LIST_BUTTON_TAG),
                shape = CardDefaults.shape(shape = RoundedCornerShape(scale.dp(9f))),
                colors = CardDefaults.colors(
                    containerColor = background,
                    focusedContainerColor = background,
                    pressedContainerColor = FvpColors.SurfaceElevated,
                ),
                border = CardDefaults.border(
                    focusedBorder = Border(BorderStroke(scale.dp(2f), FvpColors.GreenFocus)),
                ),
            ) {
                Image(
                    painter = painterResource(if (isGrid) R.drawable.ic_archive_grid else R.drawable.ic_archive_list),
                    contentDescription = if (isGrid) "Vista a icone" else "Vista a lista",
                    colorFilter = ColorFilter.tint(if (active) FvpColors.GreenFocus else FvpColors.TextPrimary),
                    modifier = Modifier.fillMaxSize().padding(scale.dp(9f)),
                )
            }
        }
    }
}

/** La precomposizione delle righe fuori schermo non deve avviare GET sul NAS. */
@Composable
internal fun ArchiveGridItem(
    entry: ArchiveEntry,
    focused: Boolean,
    scale: UiScale,
    gridState: LazyGridState,
    loadingEnabled: Boolean,
    loadThumbnail: suspend (ArchiveEntry) -> Bitmap?,
) {
    var preview by remember(entry) { mutableStateOf<Bitmap?>(null) }
    if (!entry.isFolder && loadingEnabled && preview == null) {
        val visible by remember(entry, gridState) {
            derivedStateOf { gridState.layoutInfo.visibleItemsInfo.any { it.key == entry.url } }
        }
        LaunchedEffect(entry, visible) {
            if (!visible) return@LaunchedEffect
            // Evita il lavoro per le celle che attraversano rapidamente la vista.
            delay(120L)
            preview = loadThumbnail(entry)
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(ArchiveTypeIcon.colorFor(entry.kind).copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center,
        ) {
            val bitmap = preview
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = ArchiveListing.kindLabel(entry.kind),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (entry.kind == ArchiveKind.VIDEO) {
                    Image(
                        painter = painterResource(R.drawable.ic_archive_play),
                        contentDescription = null,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(scale.dp(6f))
                            .size(scale.dp(23f))
                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                            .padding(scale.dp(3f)),
                    )
                }
            } else {
                val icon = when (entry.kind) {
                    ArchiveKind.FOLDER -> R.drawable.ic_archive_folder
                    ArchiveKind.VIDEO -> R.drawable.ic_archive_play
                    ArchiveKind.PHOTO -> R.drawable.ic_archive_photo
                }
                Image(
                    painter = painterResource(icon),
                    contentDescription = ArchiveListing.kindLabel(entry.kind),
                    colorFilter = ColorFilter.tint(ArchiveTypeIcon.colorFor(entry.kind)),
                    modifier = Modifier.size(scale.dp(38f)),
                )
            }
        }
        FocusMarqueeText(
            text = entry.name,
            focused = focused,
            fontSize = scale.sp(14f),
            fontWeight = FontWeight.Medium,
            color = if (focused) FvpColors.GreenFocus else FvpColors.TextPrimary,
            modifier = Modifier.padding(horizontal = scale.dp(8f), vertical = scale.dp(6f)),
        )
    }
}

package it.felixvision.tv.ui.archive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import it.felixvision.tv.R
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.fvpGlassPanel
import it.felixvision.tv.ui.theme.FvpColors

internal const val ARCHIVE_BANNERS_MILLIS = 3_000L
internal const val ARCHIVE_VIDEO_TITLE_TAG = "archive_video_title"
internal const val ARCHIVE_LEGEND_TAG = "archive_transform_legend"

/** La posizione è presente solo per le foto. Il nome non si ripete nella barra. */
@Composable
internal fun ArchiveFileTitle(
    name: String,
    scale: UiScale,
    modifier: Modifier = Modifier,
    position: String? = null,
) {
    Column(
        modifier = modifier
            .padding(scale.dp(24f))
            .fvpGlassPanel(scale, 10f)
            .padding(horizontal = scale.dp(14f), vertical = scale.dp(8f)),
        verticalArrangement = Arrangement.spacedBy(scale.dp(2f)),
    ) {
        Text(
            text = name,
            color = FvpColors.TextPrimary,
            fontSize = scale.sp(16f),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = scale.dp(560f))
                .testTag(if (position == null) ARCHIVE_VIDEO_TITLE_TAG else ARCHIVE_VIEWER_NAME_TAG),
        )
        if (position != null) {
            Text(
                text = position,
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(13f),
                modifier = Modifier.testTag(ARCHIVE_VIEWER_POSITION_TAG),
            )
        }
    }
}

/** Un'unica legenda, non focalizzabile: i quattro tasti fisici del telecomando. */
@Composable
internal fun ArchiveTransformLegend(scale: UiScale) {
    Row(
        modifier = Modifier.testTag(ARCHIVE_LEGEND_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(scale.dp(10f)),
    ) {
        ColorKey(FvpColors.Error, "Rosso: aumenta zoom", scale) { ZoomSymbol("Z+", scale) }
        ColorKey(FvpColors.GreenFocus, "Verde: riduci zoom", scale) { ZoomSymbol("Z−", scale) }
        ColorKey(Color(0xFFFFD60A), "Giallo: ruota in senso antiorario", scale) {
            RotationSymbol(clockwise = false, scale = scale)
        }
        ColorKey(Color(0xFF409CFF), "Blu: ruota in senso orario", scale) {
            RotationSymbol(clockwise = true, scale = scale)
        }
    }
}

@Composable
private fun ColorKey(color: Color, description: String, scale: UiScale, symbol: @Composable () -> Unit) {
    Row(
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(scale.dp(4f)),
    ) {
        Canvas(Modifier.size(scale.dp(7f))) { drawCircle(color) }
        symbol()
    }
}

@Composable
private fun ZoomSymbol(label: String, scale: UiScale) {
    Text(
        text = label,
        fontSize = scale.sp(14f),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        color = FvpColors.TextPrimary,
    )
}

@Composable
private fun RotationSymbol(clockwise: Boolean, scale: UiScale) {
    Image(
        painter = painterResource(R.drawable.ic_archive_rotate),
        contentDescription = null,
        modifier = Modifier.size(scale.dp(19f)).scale(scaleX = if (clockwise) 1f else -1f, scaleY = 1f),
    )
}

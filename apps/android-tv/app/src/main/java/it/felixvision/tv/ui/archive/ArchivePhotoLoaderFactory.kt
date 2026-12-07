package it.felixvision.tv.ui.archive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import it.felixvision.tv.data.archive.DavReader

/**
 * Caricatore delle foto per il visualizzatore, con la dimensione dello schermo
 * letta una volta: la decodifica ridimensionata lavora su **quella** misura e
 * non su un valore fisso.
 *
 * Il caricatore è ricordato per [dav] (uno per sessione di visualizzazione) e
 * viene liberato alla chiusura dal visualizzatore stesso.
 */
@Composable
fun rememberArchivePhotoLoader(dav: DavReader): ArchivePhotoLoader {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val widthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val heightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }
    return remember(dav, widthPx, heightPx) {
        ArchivePhotoLoader(
            dav = dav,
            targetWidthPx = widthPx,
            targetHeightPx = heightPx,
        )
    }
}

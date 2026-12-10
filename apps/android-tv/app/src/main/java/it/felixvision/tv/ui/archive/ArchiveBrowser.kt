package it.felixvision.tv.ui.archive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.Archives
import it.felixvision.tv.data.archive.DavReader
import it.felixvision.tv.data.archive.DavResult
import it.felixvision.tv.ui.components.EmptyState
import it.felixvision.tv.ui.components.ErrorState
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.LoadingState
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsRowSpacing
import kotlinx.coroutines.launch

/** Tag di test dell'elenco dell'archivio. */
const val ARCHIVE_BROWSER_TAG = "archive_section"
const val ARCHIVE_BREADCRUMB_TAG = "archive_breadcrumb"
const val ARCHIVE_COUNT_TAG = "archive_count"
const val ARCHIVE_LIST_TAG = "archive_list"
const val ARCHIVE_SWITCH_BUTTON_TAG = "archive_switch_source"
const val ARCHIVE_SWITCH_DIALOG_TAG = "archive_switch_dialog"
const val ARCHIVE_CANCEL_TAG = "archive_switch_cancel"

/** Tag della riga di [entry]: `archive_row_<nome>`. */
fun archiveRowTag(name: String): String = "archive_row_$name"

/** Tag del pulsante di un archivio nella finestra di scelta. */
fun archiveChoiceTag(id: String): String = "archive_choice_$id"

/** Testo dell'elenco vuoto e etichetta del cambio archivio. */
const val ARCHIVE_EMPTY_MESSAGE = "Nessun video o foto in questa cartella"
const val ARCHIVE_SWITCH_LABEL = "Cambia archivio"
const val ARCHIVE_SWITCH_TITLE = "Scegli archivio"
const val ARCHIVE_CANCEL_LABEL = "Annulla"
const val ARCHIVE_OPENING_MESSAGE = "Apertura della cartella…"

/**
 * Elenco e navigazione dell'**Archivio** WebDAV (sola lettura).
 *
 * - si apre sulla **radice** dell'archivio;
 * - cartelle prima, poi i file, in ordine alfabetico naturale e senza
 *   distinzione di maiuscole; documenti e altri tipi non compaiono;
 * - OK su una cartella la apre, **Indietro** risale di un livello e dalla radice
 *   esce ([onExit]: il focus torna alla voce del menu);
 * - OK su un video chiama [onPlayVideo], su una foto apre il visualizzatore
 *   ([ArchivePhotoViewer]); alla chiusura il focus torna sulla foto vista;
 * - breadcrumb e numero di elementi sempre in alto; con più archivi abilitati
 *   il pulsante "Cambia archivio" apre la scelta, con uno solo non c'è.
 *
 * La lista è una `LazyColumn` con chiavi stabili e altezze minime: nessuna
 * misura intrinseca, quindi una cartella con migliaia di voci resta
 * scorrevole. La rete gira su [DavReader] (fuori dal thread principale).
 */
@Composable
fun ArchiveBrowser(
    archive: Archive,
    credentials: it.felixvision.tv.data.archive.ArchiveCredentials,
    archives: List<Archive>,
    dav: DavReader,
    slideshowSeconds: Int,
    scale: UiScale,
    modifier: Modifier = Modifier,
    initialFolder: String? = null,
    onExit: () -> Unit = {},
    onPlayVideo: (folderUrl: String, videos: List<ArchiveEntry>, index: Int) -> Unit = { _, _, _ -> },
    onSwitchArchive: (Archive) -> Unit = {},
    onSlideshowSecondsChange: (Int) -> Unit = {},
) {
    var path by remember(archive.id) {
        mutableStateOf(ArchivePath.root(initialFolder?.takeIf { it.isNotBlank() } ?: archive.url))
    }
    var entries by remember(archive.id) { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    var viewerPhotos by remember { mutableStateOf<List<ArchiveEntry>?>(null) }
    var viewerStart by remember { mutableStateOf(0) }
    var focusTarget by remember { mutableStateOf<String?>(null) }
    var switchDialogOpen by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val rowFocusRequesters = remember(archive.id) { mutableMapOf<String, FocusRequester>() }
    // Focus della sezione stessa: serve quando nessuna riga può prenderlo.
    val rootFocus = remember { FocusRequester() }

    fun requestRowFocus(target: String?) {
        focusTarget = target
        scope.launch {
            val entry = target?.let { url -> entries.firstOrNull { it.url == url } }
                ?: entries.firstOrNull()
            if (entry != null) {
                listState.scrollToItem(entries.indexOf(entry))
                repeat(3) {
                    withFrameNanos { }
                    val requester = rowFocusRequesters[entry.url] ?: return@repeat
                    val focused = runCatching { requester.requestFocus() }.getOrDefault(false)
                    if (focused) return@launch
                }
            }
            withFrameNanos { }
            runCatching { rootFocus.requestFocus() }
        }
    }

    // Lettura della cartella corrente. Un errore non mostra mai né indirizzo né
    // credenziali: il messaggio arriva da ArchiveError.
    LaunchedEffect(archive.id, path.currentUrl, reloadTick) {
        loading = true
        error = null
        when (val result = dav.list(path.currentUrl, credentials)) {
            is DavResult.Success -> {
                entries = result.entries
                loading = false
            }
            is DavResult.Failure -> {
                entries = emptyList()
                loading = false
                error = result.message
            }
        }
    }

    // Focus d'ingresso e ritorno dopo Indietro: sulla prima riga dell'elenco.
    LaunchedEffect(entries, loading, error) {
        if (!loading && error == null) requestRowFocus(focusTarget)
    }

    // Nessuna riga a schermo (attesa, errore, cartella vuota): il focus resta
    // sulla sezione, così Indietro continua a funzionare.
    LaunchedEffect(loading, error, entries.isEmpty()) {
        if (loading || error != null || entries.isEmpty()) {
            withFrameNanos { }
            runCatching { rootFocus.requestFocus() }
        }
    }

    fun openFolder(entry: ArchiveEntry) {
        focusTarget = null
        path = path.open(entry.url)
    }

    fun openPhoto(entry: ArchiveEntry) {
        val photos = ArchiveListing.photos(entries)
        viewerStart = photos.indexOfFirst { it.url == entry.url }.coerceAtLeast(0)
        viewerPhotos = photos
    }

    fun openVideo(entry: ArchiveEntry) {
        val videos = ArchiveListing.videos(entries)
        val start = videos.indexOfFirst { it.url == entry.url }.coerceAtLeast(0)
        onPlayVideo(path.currentUrl, videos, start)
    }

    /** Indietro: chiude il visualizzatore o la scelta, risale, infine esce. */
    fun handleBack() {
        when {
            viewerPhotos != null -> viewerPhotos = null
            switchDialogOpen -> switchDialogOpen = false
            !path.atRoot -> {
                path = path.up()
                focusTarget = null
            }
            else -> onExit()
        }
    }

    BackHandler(enabled = viewerPhotos == null) { handleBack() }

    Box(
        modifier = modifier
            .fillMaxSize()
            // La sezione stessa è focalizzabile: così il tasto Indietro arriva
            // al gestore qui sotto anche mentre l'elenco sta caricando o ha
            // dato un errore (quando nessuna riga può avere il focus).
            .focusRequester(rootFocus)
            .focusable()
            .testTag(ARCHIVE_BROWSER_TAG)
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Back) return@onPreviewKeyEvent false
                // La pressione si consuma e l'azione avviene al rilascio, come
                // nelle altre schermate. Con il visualizzatore aperto il tasto
                // resta suo.
                if (viewerPhotos != null) return@onPreviewKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> true
                    KeyEventType.KeyUp -> {
                        handleBack()
                        true
                    }
                    else -> false
                }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = scale.dp(24f), vertical = scale.dp(10f)),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(scale.dp(2f)),
                ) {
                    Text(
                        text = path.breadcrumb(Archives.displayName(archive)),
                        color = FvpColors.TextPrimary,
                        fontSize = MaterialTheme.typography.titleMedium.fontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag(ARCHIVE_BREADCRUMB_TAG),
                    )
                    Text(
                        text = ArchivePath.countLabel(entries.size),
                        color = FvpColors.TextSecondary,
                        fontSize = scale.sp(13f),
                        modifier = Modifier.testTag(ARCHIVE_COUNT_TAG),
                    )
                }
                // Con un solo archivio abilitato il pulsante non c'è proprio.
                if (archives.size > 1) {
                    FvpSecondaryButton(
                        text = ARCHIVE_SWITCH_LABEL,
                        onClick = { switchDialogOpen = true },
                        scale = scale,
                        modifier = Modifier.testTag(ARCHIVE_SWITCH_BUTTON_TAG),
                    )
                }
            }

            when {
                loading && entries.isEmpty() -> LoadingState(
                    message = ARCHIVE_OPENING_MESSAGE,
                    scale = scale,
                    modifier = Modifier.fillMaxSize(),
                )
                error != null -> ErrorState(
                    message = error.orEmpty(),
                    scale = scale,
                    onRetry = { reloadTick += 1 },
                    modifier = Modifier.fillMaxSize(),
                )
                entries.isEmpty() -> EmptyState(
                    title = ARCHIVE_EMPTY_MESSAGE,
                    description = "Torna indietro per aprire un'altra cartella.",
                    scale = scale,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = scale.dp(24f))
                        .testTag(ARCHIVE_LIST_TAG),
                    verticalArrangement = Arrangement.spacedBy(scale.dp(4f)),
                ) {
                    itemsIndexed(
                        items = entries,
                        key = { _, entry -> entry.url },
                    ) { _, entry ->
                        // FocusRequester solo dentro remember: la riga lo tiene
                        // per tutta la vita della voce, anche quando l'elenco
                        // scorre e il composable viene ricomposto.
                        val requester = remember(entry.url) {
                            rowFocusRequesters.getOrPut(entry.url) { FocusRequester() }
                        }
                        ArchiveRow(
                            entry = entry,
                            scale = scale,
                            modifier = Modifier.focusRequester(requester),
                            onClick = {
                                when (entry.kind) {
                                    ArchiveKind.FOLDER -> openFolder(entry)
                                    ArchiveKind.VIDEO -> openVideo(entry)
                                    ArchiveKind.PHOTO -> openPhoto(entry)
                                }
                            },
                        )
                    }
                }
            }
        }

        viewerPhotos?.let { photos ->
            ArchivePhotoViewer(
                photos = photos,
                startIndex = viewerStart,
                credentials = credentials,
                loader = rememberArchivePhotoLoader(dav),
                slideshowSeconds = slideshowSeconds,
                scale = scale,
                onSlideshowSecondsChange = onSlideshowSecondsChange,
                onBack = { viewerPhotos = null },
                onFocusReturn = { viewed ->
                    // Il focus torna sulla foto appena vista, anche se l'elenco
                    // deve prima riposizionarsi sulla riga corretta.
                    requestRowFocus(viewed.url)
                },
            )
        }

        if (switchDialogOpen) {
            ArchiveSwitchDialog(
                archives = archives,
                scale = scale,
                onSelect = { chosen ->
                    switchDialogOpen = false
                    if (chosen.id != archive.id) onSwitchArchive(chosen)
                },
                onDismiss = { switchDialogOpen = false },
            )
        }
    }
}

/**
 * Icona del tipo (cartella, video, foto) e nome: nessuna miniatura in questa
 * versione.
 *
 * È una [Card] di tv-material con **tutti i colori** previsti dai default (a
 * riposo, con il focus, premuta, disattivata) e la **stessa forma** per
 * contenitore e bordi: il segno del focus è il bordo verde da 2 dp. L'altezza è
 * un minimo, mai una misura intrinseca.
 */
@Composable
internal fun ArchiveRow(
    entry: ArchiveEntry,
    scale: UiScale,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember(entry.url) { mutableStateOf(false) }
    val shape = remember(scale) { RoundedCornerShape(scale.dp(8f)) }
    val iconColor = ArchiveTypeIcon.colorFor(entry.kind)
    val textColor = if (focused) FvpColors.GreenFocus else FvpColors.TextPrimary

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { state -> focused = state.isFocused }
            .testTag(archiveRowTag(entry.name)),
        scale = CardDefaults.scale(focusedScale = 1.02f),
        shape = CardDefaults.shape(shape = shape),
        colors = CardDefaults.colors(
            containerColor = FvpColors.GlassSurface,
            focusedContainerColor = FvpColors.GlassSurface,
            pressedContainerColor = FvpColors.SurfaceElevated,
        ),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(scale.dp(2f), FvpColors.GreenFocus)),
            pressedBorder = Border(BorderStroke(scale.dp(2f), FvpColors.GreenFocus)),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = scale.dp(ARCHIVE_ROW_HEIGHT_BASE))
                .padding(horizontal = scale.dp(12f), vertical = scale.dp(6f)),
            horizontalArrangement = Arrangement.spacedBy(scale.dp(10f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(scale.dp(ARCHIVE_ICON_BASE))
                    .clip(shape)
                    .background(iconColor.copy(alpha = 0.18f))
                    .border(scale.dp(1f), iconColor, shape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ArchiveTypeIcon.glyph(entry.kind),
                    color = iconColor,
                    fontSize = scale.sp(11f),
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                text = entry.name,
                color = textColor,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                fontWeight = if (entry.isFolder) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = ArchiveListing.kindLabel(entry.kind),
                color = FvpColors.TextSecondary,
                fontSize = scale.sp(12f),
                maxLines = 1,
            )
        }
    }
}

/** Altezza minima di una riga, in unità di progetto. */
private const val ARCHIVE_ROW_HEIGHT_BASE = 44f

/** Lato del riquadro dell'icona di tipo. */
private const val ARCHIVE_ICON_BASE = 26f

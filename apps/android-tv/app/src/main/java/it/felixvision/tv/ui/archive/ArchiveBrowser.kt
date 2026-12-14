package it.felixvision.tv.ui.archive

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import it.felixvision.tv.ui.components.LocalCatalogShortcutExcluded
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.window.DialogProperties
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
import it.felixvision.tv.ui.components.QuickLockDialog
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsRowSpacing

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
 * Un'unica griglia lazy a una o cinque colonne. Le due viste condividono
 * ordine, chiavi e ritorno del focus. Solo la vista a icone carica miniature.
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
    initialGridView: Boolean = false,
    onGridViewChange: (Boolean) -> Unit = {},
    loadThumbnail: suspend (ArchiveEntry) -> Bitmap? = { null },
    playerIsOpen: Boolean = false,
    refocusTick: Int = 0,
    returnedVideo: ArchiveEntry? = null,
) {
    var path by remember(archive.id) {
        mutableStateOf(ArchivePath.root(initialFolder?.takeIf { it.isNotBlank() } ?: archive.url))
    }
    var entries by remember(archive.id) { mutableStateOf<List<ArchiveEntry>>(emptyList()) }
    var loading by remember(archive.id) { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableStateOf(0) }
    var viewerPhotos by remember { mutableStateOf<List<ArchiveEntry>?>(null) }
    var viewerStart by remember { mutableStateOf(0) }
    var grid by remember { mutableStateOf(initialGridView) }
    val columns = if (grid) ARCHIVE_GRID_COLUMNS else 1
    val gridState = rememberLazyGridState()
    var focusTarget by remember(archive.id) { mutableStateOf<String?>(null) }
    var handledReturn by remember(archive.id) { mutableIntStateOf(refocusTick) }
    var focusTick by remember { mutableIntStateOf(0) }
    var switchDialogOpen by remember { mutableStateOf(false) }
    val browsing = viewerPhotos == null && !playerIsOpen && !switchDialogOpen
    val rowFocusRequesters = remember(archive.id) { mutableMapOf<String, FocusRequester>() }
    val rootFocus = remember { FocusRequester() }
    val viewFocus = remember { FocusRequester() }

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

    // L'URL identifica la voce anche nelle cartelle miste. Una nuova richiesta
    // annulla quella precedente: durante un cambio di vista non si deve finire
    // su una cella non più montata o ripetere un vecchio ritorno dal video.
    LaunchedEffect(archive.id, entries, loading, error, grid, browsing, focusTick, refocusTick) {
        if (!browsing) return@LaunchedEffect
        if (loading || error != null || entries.isEmpty()) {
            withFrameNanos { }
            rootFocus.requestFocus()
            return@LaunchedEffect
        }
        if (handledReturn != refocusTick) {
            handledReturn = refocusTick
            returnedVideo?.let { focusTarget = it.url }
        }
        val index = entries.indexOfFirst { it.url == focusTarget }.coerceAtLeast(0)
        val entry = entries[index]
        withFrameNanos { }
        val layout = gridState.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.key == entry.url }
        if (visible == null || visible.offset.y < 0 ||
            visible.offset.y + visible.size.height > layout.viewportEndOffset
        ) {
            gridState.scrollToItem(index)
        }
        repeat(5) {
            withFrameNanos { }
            val requester = rowFocusRequesters[entry.url] ?: return@repeat
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
        rootFocus.requestFocus()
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
                focusTarget = path.currentUrl
                path = path.up()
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
                    .padding(horizontal = scale.dp(24f), vertical = scale.dp(10f))
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                            entries.isNotEmpty() && !loading
                        ) {
                            focusTick++
                            true
                        } else false
                    },
                horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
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
                ArchiveViewButtons(grid, scale, viewFocus) { useGrid ->
                    if (grid != useGrid) {
                        grid = useGrid
                        onGridViewChange(useGrid)
                    } else {
                        focusTick++
                    }
                }
            }

            when {
                loading -> LoadingState(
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
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(if (grid) ARCHIVE_GRID_TAG else ARCHIVE_LIST_TAG),
                    contentPadding = PaddingValues(horizontal = scale.dp(24f), vertical = scale.dp(6f)),
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
                    verticalArrangement = Arrangement.spacedBy(scale.dp(if (grid) 12f else 4f)),
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.url }) { index, entry ->
                        val requester = remember(entry.url) { FocusRequester() }
                        // Non conservare un FocusRequester per ogni file del NAS.
                        DisposableEffect(rowFocusRequesters, entry.url) {
                            rowFocusRequesters[entry.url] = requester
                            onDispose { rowFocusRequesters.remove(entry.url) }
                        }
                        ArchiveEntryCard(
                            entry = entry,
                            scale = scale,
                            grid = grid,
                            modifier = Modifier
                                .focusRequester(requester)
                                .onFocusChanged { if (it.isFocused) focusTarget = entry.url }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    // Anche in fondo alla cartella Destra dal margine
                                    // porta alla scelta della vista; Giù riporta al file.
                                    val rightEdge = (index + 1) % columns == 0 || index == entries.lastIndex
                                    if ((event.key == Key.DirectionUp && index < columns) ||
                                        (event.key == Key.DirectionRight && rightEdge)
                                    ) {
                                        viewFocus.requestFocus()
                                        true
                                    } else false
                                },
                            onClick = {
                                focusTarget = entry.url
                                when (entry.kind) {
                                    ArchiveKind.FOLDER -> openFolder(entry)
                                    ArchiveKind.VIDEO -> openVideo(entry)
                                    ArchiveKind.PHOTO -> openPhoto(entry)
                                }
                            },
                            thumbnail = { focused ->
                                ArchiveGridItem(entry, focused, scale, gridState, browsing, loadThumbnail)
                            },
                        )
                    }
                }
            }
        }

        viewerPhotos?.let { photos ->
            // Come per il player, la finestra copre anche il menu laterale.
            // Il visualizzatore gestisce Indietro e restituisce l'ultima foto vista.
            CompositionLocalProvider(LocalCatalogShortcutExcluded provides true) {
            QuickLockDialog(
                onDismissRequest = { viewerPhotos = null },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                    dismissOnClickOutside = false,
                ),
            ) {
                ArchivePhotoViewer(
                    photos = photos,
                    startIndex = viewerStart,
                    credentials = credentials,
                    loader = rememberArchivePhotoLoader(dav),
                    slideshowSeconds = slideshowSeconds,
                    scale = scale,
                    onSlideshowSecondsChange = onSlideshowSecondsChange,
                    onBack = { viewerPhotos = null },
                    onFocusReturn = { viewed -> focusTarget = viewed.url },
                )
            }
            }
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
 * Stessa card con il bordo verde nella lista e nella griglia di anteprime.
 *
 * È una [Card] di tv-material con **tutti i colori** previsti dai default (a
 * riposo, con il focus, premuta, disattivata) e la **stessa forma** per
 * contenitore e bordi: il segno del focus è il bordo verde da 2 dp. L'altezza è
 * un minimo, mai una misura intrinseca.
 */
@Composable
private fun ArchiveEntryCard(
    entry: ArchiveEntry,
    scale: UiScale,
    grid: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    thumbnail: @Composable (focused: Boolean) -> Unit,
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
        if (grid) {
            thumbnail(focused)
            return@Card
        }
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

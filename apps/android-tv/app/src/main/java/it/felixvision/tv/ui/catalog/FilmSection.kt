package it.felixvision.tv.ui.catalog

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.DenseListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.Text
import it.felixvision.tv.data.catalog.Category
import it.felixvision.tv.data.catalog.VodInfoResponse
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.m3u.M3uDateIndexSet
import it.felixvision.tv.data.m3u.sortedM3uFilms
import it.felixvision.tv.data.progress.ProgressKeys
import it.felixvision.tv.data.progress.WatchProgress
import it.felixvision.tv.data.sources.SourceIds
import it.felixvision.tv.ui.components.CatalogPosterImage
import it.felixvision.tv.ui.components.CollapsingCategoryColumn
import it.felixvision.tv.ui.components.EmptyState
import it.felixvision.tv.ui.components.FocusMarqueeText
import it.felixvision.tv.ui.components.PositionIndicator
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.WatchProgressLine
import it.felixvision.tv.ui.components.WatchSeenBadge
import it.felixvision.tv.ui.components.focusSafePadding
import it.felixvision.tv.ui.components.fvpLongPress
import it.felixvision.tv.ui.components.rememberGridDetailFocusRestore
import it.felixvision.tv.ui.components.gridPosition
import it.felixvision.tv.ui.detail.FilmDetailOverlay
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.positionText
import it.felixvision.tv.ui.theme.rowText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Tentativi (un fotogramma ciascuno) per dare il focus alla prima copertina
 * della categoria confermata con OK: la griglia deve prima ricomporsi con la
 * nuova lista. Circa 10 fotogrammi, ~170 ms a 60 Hz.
 */
private const val FIRST_ITEM_FOCUS_ATTEMPTS = 10

@Composable
fun FilmSection(
    categories: List<Category>,
    streams: List<VodStream>,
    scale: UiScale,
    onSelectFilm: (VodStream) -> Unit = {},
    onLongPressFilm: (VodStream) -> Unit = {},
    onPlayFilm: (VodStream) -> Unit = {},
    favorites: List<FavoriteItem> = emptyList(),
    catalogViewModel: CatalogViewModel? = null,
    contentFocusRequester: FocusRequester = remember { FocusRequester() },
    progress: Map<String, WatchProgress> = emptyMap(),
    onToggleWatched: (VodStream, Boolean, Long) -> Unit = { _, _, _ -> },
    refocusTick: Int = 0,
    modifier: Modifier = Modifier,
    recentStreams: List<VodStream> = emptyList(),
    /**
     * Novità delle liste M3U, già senza i contenuti protetti e ordinate per
     * primo inserimento: sono il contenuto della categoria NOVITÀ quando la
     * sorgente mostrata è "Liste M3U". Vuote per Xtream, che usa [recentStreams].
     */
    m3uNovelties: List<VodStream> = emptyList(),
    /**
     * Date delle liste M3U: ordinano le categorie M3U (pubblicazione →
     * inserimento dichiarato → primo avvistamento dopo la baseline). Vuote per
     * le voci senza storico, che restano nell'ordine del file.
     */
    m3uDates: M3uDateIndexSet = M3uDateIndexSet.EMPTY,
    /** Stato della griglia: i test lo passano dall'esterno per pilotare lo scorrimento. */
    gridState: LazyGridState = rememberLazyGridState(),
    /**
     * Archivio dell'ordinamento scelto per categoria (`fvp_sort` in
     * applicazione). `null` fuori dall'applicazione: vale l'ordine predefinito.
     */
    sortStorage: CategorySortStorage? = null,
    /**
     * Sorgenti con film da scegliere: "Xtream" e/o "Liste M3U". Il pulsante
     * compare solo quando sono più di una; con una sola si entra direttamente.
     */
    filmSourceOptions: List<FilmSourceOption> = emptyList(),
    /** Chiave della sorgente mostrata adesso ([SectionSourceKeys]). */
    selectedFilmSource: String? = null,
    /** Chiamata con la chiave della sorgente da mostrare. */
    onSelectFilmSource: (String) -> Unit = {},
) {
    val displayCategories = remember(categories) { withNovitaCategory(categories) }
    var debouncedCategoryId by remember { mutableStateOf(NOVITA_CATEGORY_ID) }
    var focusedCategoryId by remember { mutableStateOf(NOVITA_CATEGORY_ID) }
    var detailFilm by remember { mutableStateOf<VodStream?>(null) }
    var detailInfo by remember { mutableStateOf<VodInfoResponse?>(null) }
    var detailIsLoading by remember { mutableStateOf(false) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableStateOf(0) }
    var categoryExpanded by remember { mutableStateOf(true) }
    // Film della lista M3U con il menù dei comandi aperto (pressione lunga).
    // Una voce per volta: la finestra si chiude prima di aprirne un'altra.
    var cardMenuFilm by remember { mutableStateOf<VodStream?>(null) }

    LaunchedEffect(focusedCategoryId) {
        delay(300L)
        debouncedCategoryId = focusedCategoryId
    }

    LaunchedEffect(detailFilm?.streamId, retryKey) {
        val film = detailFilm
        if (film == null) {
            detailInfo = null
            detailError = null
            detailIsLoading = false
            return@LaunchedEffect
        }
        // Nessun ViewModel (anteprime, test): la scheda resta senza metadati e
        // senza errori. Le voci delle liste M3U non passano più da qui: il loro
        // OK avvia direttamente la riproduzione.
        if (catalogViewModel == null) {
            detailInfo = null
            detailIsLoading = false
            detailError = null
            return@LaunchedEffect
        }
        detailIsLoading = true
        detailError = null
        detailInfo = null
        try {
            val info = catalogViewModel.loadVodInfo(film.streamId)
            if (info == null) {
                detailError = "Informazioni non disponibili"
            } else {
                detailInfo = info
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            detailError = "Informazioni non disponibili"
        } finally {
            detailIsLoading = false
        }
    }

    val categoryListState = rememberLazyListState()
    // Il cambio categoria deve ripartire dalla cima: l'ultimo valore applicato
    // alla griglia serve a distinguerlo dalla prima composizione.
    var lastGridCategoryId by remember { mutableStateOf(debouncedCategoryId) }
    val categoryFocusRequesters = remember(displayCategories) {
        displayCategories.associate { it.categoryId to FocusRequester() }
    }
    val gridFirstFocus = remember { FocusRequester() }

    val columns = 5

    // Ordinamento scelto per questa categoria, letto dalle preferenze: con una
    // categoria diversa si rilegge la sua scelta, così ogni categoria ha la sua.
    // `sortVersion` cambia a ogni scelta dell'utente: è la chiave che fa
    // rileggere l'ordinamento salvato senza ripartire da zero a ogni fotogramma.
    var sortVersion by remember { mutableStateOf(0) }
    // Due ordinamenti diversi convivono: le categorie Xtream usano CatalogSort
    // (aggiunti, A-Z, anno), quelle delle liste M3U solo date o ordine del file.
    // La scelta di una categoria M3U non tocca quella di Xtream: chiavi separate.
    // La NOVITÀ delle liste non ha un identificativo `m3u_…`: è la categoria
    // locale, quindi la sorgente scelta dice da dove arrivano le sue voci.
    val m3uCategory = SourceIds.isScoped(debouncedCategoryId) ||
        (selectedFilmSource == SectionSourceKeys.M3U_LISTS &&
            debouncedCategoryId == NOVITA_CATEGORY_ID)
    val categorySort = remember(sortStorage, debouncedCategoryId, sortVersion) {
        readCategorySort(debouncedCategoryId, CategorySortStore.SECTION_VOD, sortStorage)
    }
    val categoryOrder = remember(sortStorage, debouncedCategoryId, sortVersion) {
        readM3uOrder(debouncedCategoryId, CategorySortStore.SECTION_VOD, sortStorage)
    }
    var lastGridSort by remember { mutableStateOf(categorySort) }
    var lastGridOrder by remember { mutableStateOf(categoryOrder) }
    // Contenuto della categoria NOVITÀ: per Xtream i recenti dell'account, per
    // le liste le voci comparse dopo la baseline (ordine già pronto).
    val novitaStreams = if (selectedFilmSource == SectionSourceKeys.M3U_LISTS) {
        m3uNovelties
    } else {
        recentStreams
    }
    val filtered = remember(
        streams,
        recentStreams,
        m3uNovelties,
        novitaStreams,
        m3uDates,
        debouncedCategoryId,
        categorySort,
        categoryOrder,
    ) {
        if (m3uCategory && debouncedCategoryId == NOVITA_CATEGORY_ID) {
            // NOVITÀ delle liste: l'ordine è il primo inserimento/avvistamento
            // già applicato a monte. Le date di pubblicazione non c'entrano e
            // quindi la categoria non si riordina.
            filmsForCategory(debouncedCategoryId, streams, novitaStreams)
        } else if (m3uCategory) {
            sortedM3uFilms(
                films = filmsForCategory(debouncedCategoryId, streams, novitaStreams),
                order = categoryOrder,
                dates = m3uDates,
                compareTitles = CatalogTitles::compare,
            )
        } else {
            sortedFilmsCategory(debouncedCategoryId, streams, novitaStreams, categorySort)
        }
    }
    // Il pulsante di ordinamento non c'è in NOVITÀ: quella categoria resta
    // nell'ordine dei contenuti recenti (Xtream) o delle novità delle liste.
    val showSortButton = debouncedCategoryId != NOVITA_CATEGORY_ID
    val sortButtonLabel = if (m3uCategory) categoryOrder.buttonLabel() else categorySort.buttonLabel()
    val sortButtonFocus = remember { FocusRequester() }

    // Riga "Cambia Sorgente": compare solo con due sorgenti con film e apre la
    // finestra di scelta. Il focus sulla riga non tocca la categoria mostrata:
    // la griglia resta dov'è finché non si sceglie.
    val showSourceEntry = filmSourceOptions.size > 1
    val sourceLabelText = if (showSourceEntry) {
        filmSourceOptions.firstOrNull { it.key == selectedFilmSource }?.label
    } else {
        null
    }
    val sourceEntryFocus = remember { FocusRequester() }
    var sourceDialogOpen by remember { mutableStateOf(false) }
    var sourceDialogWasOpen by remember { mutableStateOf(false) }

    // Alla chiusura della finestra il focus torna sulla riga "Cambia Sorgente".
    LaunchedEffect(sourceDialogOpen, showSourceEntry) {
        if (sourceDialogOpen) {
            sourceDialogWasOpen = true
        } else if (sourceDialogWasOpen) {
            sourceDialogWasOpen = false
            if (showSourceEntry) runCatching { sourceEntryFocus.requestFocus() }
        }
    }

    // La categoria mostrata deve esistere nel catalogo della sorgente scelta:
    // cambiando sorgente (o quando il catalogo arriva dopo) si riparte dalla
    // prima categoria disponibile, con la griglia dall'inizio.
    val categoryIds = remember(displayCategories) { displayCategories.map { it.categoryId } }
    LaunchedEffect(categoryIds) {
        if (debouncedCategoryId in categoryIds) return@LaunchedEffect
        val target = if (novitaStreams.isEmpty()) {
            categoryIds.firstOrNull { it != NOVITA_CATEGORY_ID } ?: NOVITA_CATEGORY_ID
        } else {
            NOVITA_CATEGORY_ID
        }
        debouncedCategoryId = target
        focusedCategoryId = target
        gridState.scrollToItem(0)
    }
    // Se la griglia è vuota, il telecomando deve poter entrare nelle categorie
    // e scegliere un'altra voce, invece di cercare una card che non esiste.
    val columnFocusRequesters = remember(categoryFocusRequesters, filtered.isEmpty(), focusedCategoryId, contentFocusRequester) {
        if (filtered.isEmpty()) categoryFocusRequesters + (focusedCategoryId to contentFocusRequester)
        else categoryFocusRequesters
    }
    LaunchedEffect(filtered.isEmpty()) {
        if (filtered.isEmpty()) categoryExpanded = true
    }
    // Le voci compattate non sono focusable: prima riapri la colonna, poi
    // richiedi il focus alla voce attiva dopo la sua ricomposizione.
    var pendingCategoryFocus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingCategoryFocus, displayCategories, columnFocusRequesters) {
        val categoryId = pendingCategoryFocus ?: return@LaunchedEffect
        val index = displayCategories.indexOfFirst { it.categoryId == categoryId }
        if (index >= 0) {
            categoryListState.scrollToItem(index)
            withFrameNanos { }
            columnFocusRequesters[categoryId]?.requestFocus()
        }
        pendingCategoryFocus = null
    }
    val itemFocusRequesters = remember(filtered) {
        filtered.associate { it.streamId to FocusRequester() }
    }
    // Indice dell'elemento con il focus, per il contatore "N / Totale".
    var focusedItemIndex by remember(filtered) { mutableStateOf<Int?>(null) }
    // Cambio categoria o cambio ordinamento: la lista riparte dalla cima, non
    // dall'altezza in cui era rimasta la precedente. Alla prima composizione
    // non si tocca nulla e la posizione della categoria (scheda chiusa o
    // ritorno dal player) resta.
    LaunchedEffect(debouncedCategoryId, categorySort, categoryOrder) {
        if (debouncedCategoryId == lastGridCategoryId &&
            categorySort == lastGridSort &&
            categoryOrder == lastGridOrder
        ) {
            return@LaunchedEffect
        }
        lastGridCategoryId = debouncedCategoryId
        lastGridSort = categorySort
        lastGridOrder = categoryOrder
        focusedItemIndex = null
        // Con la categoria vuota la griglia non è composta (al suo posto c'è il
        // messaggio): non c'è niente da riportare in cima.
        if (filtered.isEmpty()) return@LaunchedEffect
        gridState.scrollToItem(0)
    }

    // Prima copertina da focalizzare dopo OK su una categoria o Freccia giù dal
    // pulsante di ordinamento.
    var pendingFirstItemFocus by remember { mutableStateOf<String?>(null) }
    // OK sul pulsante di ordinamento: passa all'ordine successivo e lo salva per
    // questa categoria. Il focus resta sul pulsante (non viene spostato) e la
    // lista torna in cima, così il nuovo ordine si vede dal primo elemento.
    // Per le categorie delle liste M3U il ciclo è a due valori: date ↔ file.
    val changeSort: () -> Unit = {
        if (m3uCategory) {
            writeM3uOrder(debouncedCategoryId, CategorySortStore.SECTION_VOD, categoryOrder.next(), sortStorage)
        } else {
            writeCategorySort(debouncedCategoryId, CategorySortStore.SECTION_VOD, categorySort.next(), sortStorage)
        }
        sortVersion++
    }
    // Freccia giù dal pulsante: il focus torna alla prima copertina, che
    // esiste solo con la lista non vuota (il pulsante c'è solo in quel caso).
    val sortButtonDown: () -> Boolean = {
        if (filtered.isEmpty()) false else {
            pendingFirstItemFocus = debouncedCategoryId
            true
        }
    }
    val restoreHelper = rememberGridDetailFocusRestore(
        gridState = gridState,
        focusRequesters = { itemFocusRequesters },
        fallback = contentFocusRequester
    )

    // OK su una voce della colonna: la categoria diventa subito quella scelta
    // (senza i 300 ms di debounce), la griglia riparte dalla cima e il focus va
    // sulla prima copertina. Con la categoria vuota non c'è nessuna copertina da
    // focalizzare: il focus resta sulla voce e la colonna resta aperta.
    val confirmCategory: (String) -> Unit = { categoryId ->
        focusedCategoryId = categoryId
        debouncedCategoryId = categoryId
        pendingFirstItemFocus = categoryId
    }
    // La griglia si ricompone con la nuova categoria: la copertina da
    // focalizzare si cerca a ogni fotogramma, perché il primo giro può cadere
    // prima che la nuova lista sia composta. Categoria vuota: niente da
    // focalizzare, la richiesta si consuma e il focus resta sulla voce della
    // colonna.
    val latestFilteredFilms by rememberUpdatedState(filtered)
    val latestCategoryId by rememberUpdatedState(debouncedCategoryId)
    val latestItemFocusRequesters by rememberUpdatedState(itemFocusRequesters)
    LaunchedEffect(pendingFirstItemFocus, streams, recentStreams, m3uNovelties, novitaStreams, itemFocusRequesters) {
        val categoryId = pendingFirstItemFocus ?: return@LaunchedEffect
        val first = if (categoryId == NOVITA_CATEGORY_ID &&
            selectedFilmSource == SectionSourceKeys.M3U_LISTS
        ) {
            filmsForCategory(categoryId, streams, novitaStreams).firstOrNull()
        } else if (SourceIds.isScoped(categoryId)) {
            sortedM3uFilms(
                films = filmsForCategory(categoryId, streams, novitaStreams),
                order = readM3uOrder(categoryId, CategorySortStore.SECTION_VOD, sortStorage),
                dates = m3uDates,
                compareTitles = CatalogTitles::compare,
            ).firstOrNull()
        } else {
            val sort = readCategorySort(categoryId, CategorySortStore.SECTION_VOD, sortStorage)
            sortedFilmsCategory(categoryId, streams, novitaStreams, sort).firstOrNull()
        }
        if (first == null) {
            pendingFirstItemFocus = null
            return@LaunchedEffect
        }
        var scrolled = false
        repeat(FIRST_ITEM_FOCUS_ATTEMPTS) { attempt ->
            withFrameNanos { }
            if (pendingFirstItemFocus == null) return@LaunchedEffect
            if (latestCategoryId != categoryId ||
                latestFilteredFilms.none { it.streamId == first.streamId }
            ) {
                return@repeat
            }
            if (!scrolled) {
                gridState.scrollToItem(0)
                scrolled = true
            }
            // Come per il ritorno dal player: si chiede il focus al film con il
            // suo requester o, se è la prima card e non ne ha uno, a quello del
            // contenuto, che la card porta comunque.
            val target = latestItemFocusRequesters[first.streamId] ?: contentFocusRequester
            if (target.requestFocus()) {
                pendingFirstItemFocus = null
                return@LaunchedEffect
            }
            if (attempt == FIRST_ITEM_FOCUS_ATTEMPTS - 1) pendingFirstItemFocus = null
        }
    }

    // Il margine sicuro del focus sta nel contentPadding della griglia: la Row
    // resta senza padding per non sommare due volte la stessa quantità.
    // L'indicatore di posizione (contatore e barra) sta sopra, sul bordo destro.
    Box(modifier = modifier.fillMaxSize()) {
    Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(scale.dp(12f))) {
        CollapsingCategoryColumn(
            categories = displayCategories,
            debouncedCategoryId = debouncedCategoryId,
            scale = scale,
            expanded = categoryExpanded,
            onExpandedChange = { categoryExpanded = it },
            focusedCategoryId = focusedCategoryId,
            onFocusedCategoryId = { focusedCategoryId = it },
            listState = categoryListState,
            focusRequesters = columnFocusRequesters,
            testTagPrefix = "film",
            onCategoryConfirmed = confirmCategory,
            header = if (showSourceEntry) {
                { expanded ->
                    FilmSourceEntryRow(
                        expanded = expanded,
                        scale = scale,
                        focusRequester = sourceEntryFocus,
                        onClick = { sourceDialogOpen = true },
                        onFocused = { categoryExpanded = true },
                    )
                }
            } else {
                null
            },
        )

        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
            if (filtered.isEmpty()) {
                EmptyState(title = "Nessun film", description = "Seleziona una categoria per vedere i film.", scale = scale, modifier = Modifier.fillMaxSize())
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(columns),
                    verticalArrangement = Arrangement.spacedBy(scale.dp(12f)),
                    horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)),
                    // Ingrandimento e cornice del focus restano dentro la
                    // griglia; sopra, con il pulsante di ordinamento, c'è la
                    // riga riservata al pulsante e al contatore.
                    contentPadding = PaddingValues(
                        start = scale.focusSafePadding,
                        end = scale.focusSafePadding,
                        top = if ((showSortButton || sourceLabelText != null) && filtered.isNotEmpty()) {
                            scale.focusSafePadding + scale.sortRowHeight
                        } else {
                            scale.focusSafePadding
                        },
                        bottom = scale.focusSafePadding,
                    ),
                    modifier = Modifier.fillMaxSize().testTag("film_grid_5"),
                ) {
                    itemsIndexed(filtered, key = { _, f -> f.streamId }) { index, film ->
                        val isLeftEdge = index % columns == 0
                        val isFav = favorites.any { it.id == "vod_${film.streamId}" }
                        val filmProgress = progress[ProgressKeys.movie(film.streamId)]
                        val itemFr = remember(film.streamId, itemFocusRequesters) { itemFocusRequesters[film.streamId] ?: FocusRequester() }
                        var focused by remember(film.streamId) { mutableStateOf(false) }
                        Card(
                            onClick = {
                                if (SourceIds.isScoped(film.streamId)) {
                                    // Liste M3U: OK avvia subito la riproduzione,
                                    // senza scheda di dettaglio (le voci non hanno
                                    // trama, anno né cast da mostrare).
                                    onPlayFilm(film)
                                } else {
                                    restoreHelper.onOpen(film.streamId, index)
                                    detailFilm = film
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("film_${film.streamId}")
                                .focusRequester(itemFr)
                                .then(if (index == 0) Modifier.focusRequester(gridFirstFocus).focusRequester(contentFocusRequester) else Modifier)
                                .onFocusChanged { focusState ->
                                    focused = focusState.isFocused
                                    if (focusState.isFocused) {
                                        categoryExpanded = false
                                        focusedItemIndex = index
                                    }
                                }
                                .onPreviewKeyEvent { event ->
                                    // Solo alla **pressione**: il rilascio dello
                                    // stesso tasto arriva alla card su cui il
                                    // focus è appena arrivato, e da lì (bordo
                                    // sinistro) sposterebbe il focus sulla
                                    // colonna con un tocco solo: dalla seconda
                                    // colonna si saltava direttamente alle
                                    // categorie, senza fermarsi sulla prima.
                                    if (
                                        event.type == KeyEventType.KeyDown &&
                                        event.key == Key.DirectionLeft &&
                                        isLeftEdge
                                    ) {
                                        categoryExpanded = true
                                        pendingCategoryFocus = debouncedCategoryId
                                        true
                                    } else if (
                                        event.type == KeyEventType.KeyDown &&
                                        event.key == Key.DirectionUp &&
                                        index < columns &&
                                        showSortButton &&
                                        filtered.isNotEmpty()
                                    ) {
                                        // Dalla prima riga la Freccia su porta al
                                        // pulsante di ordinamento, sopra la griglia.
                                        // Se il pulsante non è ancora composto si
                                        // lascia fare alla ricerca del focus.
                                        runCatching { sortButtonFocus.requestFocus() }.isSuccess
                                    } else false
                                }
                                .fvpLongPress {
                                    if (SourceIds.isScoped(film.streamId)) {
                                        // Liste M3U: OK avvia subito il video e
                                        // la scheda di dettaglio non si apre,
                                        // quindi i suoi due comandi vivono nel
                                        // menù della pressione lunga.
                                        restoreHelper.onOpen(film.streamId, index)
                                        cardMenuFilm = film
                                    } else {
                                        onLongPressFilm(film)
                                    }
                                },
                            scale = CardDefaults.scale(focusedScale = 1.04f),
                            border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, FvpColors.GreenFocus))),
                            colors = CardDefaults.colors(containerColor = FvpColors.Surface),
                            shape = CardDefaults.shape(shape = RoundedCornerShape(scale.dp(10f))),
                        ) {
                            Column(modifier = Modifier.padding(scale.dp(4f))) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(scale.dp(10f))).background(FvpColors.SurfaceElevated)
                                ) {
                                    CatalogPosterImage(imageUrl = film.streamIcon, title = film.name, scale = scale, modifier = Modifier.fillMaxSize())
                                    WatchProgressLine(
                                        progress = filmProgress,
                                        scale = scale,
                                        modifier = Modifier.align(Alignment.BottomCenter),
                                    )
                                    if (filmProgress?.isWatched == true) {
                                        WatchSeenBadge(
                                            scale = scale,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(scale.dp(6f))
                                                .testTag("film_${film.streamId}_seen"),
                                        )
                                    }
                                    if (isFav) {
                                        Box(
                                            modifier = Modifier.align(Alignment.TopEnd).padding(scale.dp(6f)).size(scale.dp(22f)).clip(CircleShape).background(Color(0xCC1C1C1E)).testTag("film_${film.streamId}_fav_star"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(text = "★", color = Color(0xFFFBBF24), fontSize = scale.sp(12f))
                                        }
                                    }
                                }
                                FocusMarqueeText(
                                    text = film.name,
                                    focused = focused,
                                    modifier = Modifier.padding(top = scale.dp(6f)),
                                )
                                film.year?.let { Text(text = it, color = FvpColors.TextSecondary) }
                            }
                        }
                    }
                }
            }
        }
    }

        // Contatore "N / Totale", pulsante di ordinamento della categoria
        // (sulla stessa riga, a sinistra) e barra di scorrimento della griglia.
        PositionIndicator(
            position = gridPosition(
                gridState = gridState,
                focusedIndex = focusedItemIndex,
                totalItems = filtered.size,
            ),
            scale = scale,
            topRowEnd = if ((showSortButton || sourceLabelText != null) && filtered.isNotEmpty()) {
                {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(scale.dp(10f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Testo non focusabile: dice in quale sorgente sei senza
                        // entrare nel percorso del telecomando.
                        sourceLabelText?.let { label ->
                            Text(
                                text = "Sorgente · $label",
                                color = FvpColors.TextSecondary,
                                fontSize = scale.positionText,
                                modifier = Modifier.testTag(FILM_SOURCE_LABEL_TAG),
                            )
                        }
                        if (showSortButton) {
                            CatalogSortButton(
                                sort = categorySort,
                                scale = scale,
                                label = sortButtonLabel,
                                onClick = changeSort,
                                modifier = Modifier
                                    .testTag(FILM_SORT_BUTTON_TAG)
                                    .focusRequester(sortButtonFocus)
                                    .onPreviewKeyEvent { event ->
                                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown) {
                                            sortButtonDown()
                                        } else {
                                            false
                                        }
                                    },
                            )
                        }
                    }
                }
            } else null,
        )
    }

    if (sourceDialogOpen && showSourceEntry) {
        FilmSourceDialog(
            options = filmSourceOptions,
            selectedKey = selectedFilmSource,
            scale = scale,
            onSelect = { key ->
                sourceDialogOpen = false
                onSelectFilmSource(key)
            },
            onDismiss = { sourceDialogOpen = false },
        )
    }

    detailFilm?.let { film ->
        val isFav = favorites.any { it.id == "vod_${film.streamId}" }
        FilmDetailOverlay(
            film = film,
            info = detailInfo,
            isLoading = detailIsLoading,
            error = detailError,
            scale = scale,
            isFavorite = isFav,
            contentFocusRequester = contentFocusRequester,
            onDismiss = {
                detailFilm = null
                restoreHelper.onClose()
            },
            onPlay = { onPlayFilm(film) },
            onToggleFavorite = { onLongPressFilm(film) },
            onRetry = { retryKey++ },
            isWatched = progress[ProgressKeys.movie(film.streamId)]?.isWatched == true,
            onToggleWatched = { durationMillis ->
                onToggleWatched(
                    film,
                    progress[ProgressKeys.movie(film.streamId)]?.isWatched != true,
                    durationMillis,
                )
            },
            refocusTick = refocusTick,
        )
    }

    cardMenuFilm?.let { film ->
        val watched = progress[ProgressKeys.movie(film.streamId)]?.isWatched == true
        FilmCardMenuDialog(
            title = film.name,
            isFavorite = favorites.any { it.id == "vod_${film.streamId}" },
            isWatched = watched,
            scale = scale,
            onToggleFavorite = {
                cardMenuFilm = null
                onLongPressFilm(film)
                restoreHelper.onClose()
            },
            onToggleWatched = {
                cardMenuFilm = null
                // Durata ignota per le voci delle liste: basta il contrassegno.
                onToggleWatched(film, !watched, 0L)
                restoreHelper.onClose()
            },
            onDismiss = {
                cardMenuFilm = null
                restoreHelper.onClose()
            },
        )
    }
}

/**
 * Riga "Cambia Sorgente" in testa alla colonna delle categorie.
 *
 * Non è una categoria: non cambia quella mostrata, non entra nell'ordinamento
 * salvato e non compare nei contenuti protetti. Ha un fondo diverso dalle
 * categorie per non sembrare una categoria con contenuti; quando la colonna è
 * compatta mostra solo il simbolo.
 */
@Composable
private fun FilmSourceEntryRow(
    expanded: Boolean,
    scale: UiScale,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onFocused: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    DenseListItem(
        selected = false,
        onClick = onClick,
        headlineContent = {
            if (expanded) {
                FocusMarqueeText(
                    text = FilmSourceDialogTexts.ENTRY,
                    focused = focused,
                    fontSize = scale.rowText,
                    color = FvpColors.TextPrimary,
                )
            } else {
                Text(
                    text = FilmSourceDialogTexts.ENTRY_COMPACT,
                    color = FvpColors.TextPrimary,
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag(FILM_SOURCE_ENTRY_TAG)
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            },
        colors = ListItemDefaults.colors(
            containerColor = FvpColors.SurfaceElevated,
            contentColor = FvpColors.TextPrimary,
            focusedContainerColor = FvpColors.SurfaceElevated,
            focusedContentColor = FvpColors.TextPrimary,
            focusedSelectedContainerColor = FvpColors.SurfaceElevated,
            focusedSelectedContentColor = FvpColors.TextPrimary,
        ),
        // Stessa cornice di focus delle categorie: senza, il focus non si vede.
        border = ListItemDefaults.border(
            focusedBorder = Border(BorderStroke(scale.dp(2f), FvpColors.GreenFocus)),
        ),
        shape = ListItemDefaults.shape(shape = RoundedCornerShape(scale.dp(8f))),
        scale = ListItemDefaults.scale(focusedScale = 1.04f),
    )
}

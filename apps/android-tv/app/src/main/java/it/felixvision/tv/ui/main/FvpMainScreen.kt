package it.felixvision.tv.ui.main

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.rememberUpdatedState
import it.felixvision.tv.data.protection.ProtectedFilter
import it.felixvision.tv.ui.components.CatalogShortcut
import it.felixvision.tv.ui.components.LocalCatalogShortcut
import it.felixvision.tv.ui.settings.CatalogRefreshDialogContent
import it.felixvision.tv.ui.components.LocalQuickLock
import it.felixvision.tv.ui.components.LocalLockBadge
import it.felixvision.tv.ui.components.QuickLockHost
import it.felixvision.tv.ui.components.QuickLock
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import it.felixvision.tv.AppContainer
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveSlideshow
import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.catalog.Episode
import it.felixvision.tv.data.catalog.LiveStream
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.channels.MyChannel
import it.felixvision.tv.data.channels.MyChannelBulk
import it.felixvision.tv.data.channels.MyChannelBulkResult
import it.felixvision.tv.data.channels.MyChannelPlayback
import it.felixvision.tv.data.channels.MyChannelSelection
import it.felixvision.tv.data.channels.MyChannels
import it.felixvision.tv.data.channels.myChannelPickerGroups
import it.felixvision.tv.data.channels.myChannelRemovalGroups
import it.felixvision.tv.data.channels.toMyChannel
import it.felixvision.tv.data.continuewatching.ContinueEntry
import it.felixvision.tv.data.continuewatching.PlayableContinueEntries
import it.felixvision.tv.data.favorites.FavoriteItem
import it.felixvision.tv.data.log.IssueLog
import it.felixvision.tv.data.playback.ChannelListOrigin
import it.felixvision.tv.data.playback.ChannelNumberInput
import it.felixvision.tv.data.playback.SeriesPlayback
import it.felixvision.tv.data.playback.buildEpisodeQueue
import it.felixvision.tv.data.playback.indexOfEpisode
import it.felixvision.tv.data.progress.ProgressKeys
import it.felixvision.tv.data.progress.WatchProgress
import it.felixvision.tv.data.sources.Source
import it.felixvision.tv.data.sources.SourceType
import it.felixvision.tv.data.update.UpdateCheckState
import it.felixvision.tv.ui.access.AccessViewModel
import it.felixvision.tv.ui.archive.ArchiveBrowser
import it.felixvision.tv.ui.archive.ArchiveThumbnailLoader
import it.felixvision.tv.ui.catalog.CatalogViewModel
import it.felixvision.tv.ui.catalog.CategorySortStore
import it.felixvision.tv.ui.catalog.FavoritesSection
import it.felixvision.tv.ui.catalog.FilmSection
import it.felixvision.tv.ui.catalog.SectionSourceKeys
import it.felixvision.tv.ui.catalog.filmSourceOptionsFor
import it.felixvision.tv.ui.catalog.resolveFilmSource
import it.felixvision.tv.ui.catalog.LiveSection
import it.felixvision.tv.ui.catalog.MyChannelBulkConfirmDialog
import it.felixvision.tv.ui.catalog.MyChannelDialog
import it.felixvision.tv.ui.catalog.MyChannelPickerPage
import it.felixvision.tv.ui.catalog.MyChannelsTabMenuDialog
import it.felixvision.tv.ui.catalog.myChannelFocusTargetAfterRemoval
import it.felixvision.tv.ui.catalog.myChannelFocusTargetAtOriginalPosition
import it.felixvision.tv.ui.catalog.NovitaSection
import it.felixvision.tv.ui.catalog.SearchSection
import it.felixvision.tv.ui.catalog.SerieSection
import it.felixvision.tv.ui.catalog.deriveSeasons
import it.felixvision.tv.ui.detail.LocalContinueEntries
import it.felixvision.tv.ui.components.AppBackground
import it.felixvision.tv.ui.components.BrandBackdrop
import it.felixvision.tv.ui.components.EmptyState
import it.felixvision.tv.ui.components.ErrorState
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.LoadingState
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.navigation.DrawerFocusHandle
import it.felixvision.tv.ui.navigation.DrawerSection
import it.felixvision.tv.ui.navigation.FvpNavigationDrawer
import it.felixvision.tv.ui.player.PlaybackSource
import it.felixvision.tv.ui.player.PlayerScreen
import it.felixvision.tv.ui.player.PlayerSession
import it.felixvision.tv.ui.settings.SettingsScreen
import it.felixvision.tv.ui.settings.SettingsViewModel
import it.felixvision.tv.ui.theme.FvpColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import it.felixvision.tv.ui.components.fvpGlassPanel

/**
 * Vero quando gli stati **globali** dell'area contenuti (nessuna sorgente
 * attiva, primo caricamento del catalogo, errore, contenuti protetti non ancora
 * letti) possono prendere il posto della scheda scelta.
 *
 * Impostazioni e Guida TV non lo sono mai: sono le due schermate da cui si
 * rimette a posto qualcosa e devono restare raggiungibili anche a catalogo
 * assente. Senza questa regola, con tutte le sorgenti spente il messaggio
 * "attiva una sorgente in Impostazioni" copriva anche le Impostazioni stesse, e
 * non c'era più modo di riaccendere niente.
 */
internal fun tabAcceptsGlobalContentState(tab: DrawerSection): Boolean =
    tab != DrawerSection.Impostazioni && tab != DrawerSection.GuidaTv && tab != DrawerSection.Archivio

/**
 * Costruisce la chiave di un ViewModel legata alla sessione di accesso in
 * [FvpMainScreen]. Anche con gli stessi [server] e [username], un nuovo
 * [sessionId] genera una chiave diversa: dopo l'uscita dall'account e un nuovo
 * accesso lo store dell'Activity crea una nuova istanza e le istanze della
 * sessione precedente non vengono più restituite.
 */
fun sessionViewModelKey(
    prefix: String,
    sessionId: Long,
    server: String,
    username: String,
): String = "${prefix}_${sessionId}_$server|$username"

fun settingsSessionKey(
    sessionId: Long,
    server: String,
    username: String,
): String = sessionViewModelKey(
    prefix = "settings",
    sessionId = sessionId,
    server = server,
    username = username,
)

fun catalogSessionKey(
    sessionId: Long,
    server: String,
    username: String,
): String = sessionViewModelKey(
    prefix = "catalog",
    sessionId = sessionId,
    server = server,
    username = username,
)

/** Durata degli avvisi della VPN nel riquadro in basso. */
private const val VPN_MESSAGE_MILLIS = 4_000L

/** Avviso all'apertura quando il Log ha messaggi da verificare. */
const val LOG_WARNING_MESSAGE = "Ci sono messaggi di errore da verificare"

/** Durata dell'avviso del Log: dieci secondi, oppure OK per chiuderlo prima. */
private const val LOG_WARNING_MILLIS = 10_000L

/** Aggiunta o rimozione multipla da "I miei canali": stessa pagina, due esiti. */
enum class MyChannelPickerMode { Add, Remove }

@Composable
fun FvpMainScreen(
    container: AppContainer,
    server: String,
    username: String,
    password: String,
    serverCode: String? = null,
    accountStatus: String,
    expiresAtEpochSeconds: Long?,
    maxConnections: Int?,
    activeConnections: Int?,
    allowedOutputFormats: List<String> = emptyList(),
    serverTimezone: String? = null,
    scale: UiScale,
    accessViewModel: AccessViewModel,
    onSignOut: () -> Unit,
    sessionId: Long = 0L,
    /**
     * Ordinamento scelto per ogni categoria di Film e Serie. In applicazione
     * arriva da [AppContainer]; le anteprime senza `Context` possono ometterlo.
     */
    categorySortStore: CategorySortStore? = null,
) {
    var currentServer by remember(sessionId) { mutableStateOf(server) }
    var currentUsername by remember(sessionId) { mutableStateOf(username) }
    var currentPassword by remember(sessionId) { mutableStateOf(password) }
    var selectedTab by remember(sessionId) { mutableStateOf(DrawerSection.Novita) }
    // One-shot return route, scoped to the current account and cleared by menu navigation.
    var liveCategoryEntry by remember(sessionId, currentServer, currentUsername) { mutableStateOf<FavoriteItem?>(null) }
    var restoreCategoryFavoriteId by remember(sessionId, currentServer, currentUsername) { mutableStateOf<String?>(null) }
    var showExitConfirm by remember(sessionId) { mutableStateOf(false) }
    var showShortcutCatalogDialog by remember(sessionId) { mutableStateOf(false) }
    var guidePreviewPlaying by remember(sessionId) { mutableStateOf(false) }
    var playerSession by remember(sessionId, currentServer, currentUsername) { mutableStateOf<PlayerSession?>(null) }
    var playerReturnTick by remember(sessionId) { mutableIntStateOf(0) }
    var returnArchiveVideo by remember(sessionId) { mutableStateOf<ArchiveEntry?>(null) }
    var returnLiveChannelId by remember(sessionId) { mutableStateOf<String?>(null) }
    var guideReturnChannelId by remember(sessionId) { mutableStateOf<String?>(null) }
    var guideReturnTick by remember(sessionId) { mutableIntStateOf(0) }
    var returnEpisodeId by remember(sessionId) { mutableStateOf<String?>(null) }
    var favoritesTick by remember(sessionId) { mutableStateOf(0L) }
    // Canale della finestra "Aggiungi a I miei canali" / menu di modifica.
    var myChannelEdit by remember(sessionId, currentServer, currentUsername) { mutableStateOf<MyChannel?>(null) }
    var myChannelEditFromMyChannels by remember(sessionId, currentServer, currentUsername) { mutableStateOf(false) }
    var myChannelFocusId by remember(sessionId, currentServer, currentUsername) { mutableStateOf<String?>(null) }
    var myChannelFocusTick by remember(sessionId) { mutableIntStateOf(0) }
    // Pagina di scelta multipla dei canali: aggiunta o rimozione in un colpo
    // solo, sia dalla scheda "I miei canali" sia dal menu di un canale.
    var myChannelPicker by remember(sessionId, currentServer, currentUsername) {
        mutableStateOf<MyChannelPickerMode?>(null)
    }
    // Selezione della pagina: lista di id, così le spunte si aggiornano da sole.
    var myChannelPickerSelection by remember(sessionId) { mutableStateOf<List<String>>(emptyList()) }
    // Conferma unica per tutta la selezione, come nella rimozione dei protetti.
    var myChannelPickerConfirm by remember(sessionId) { mutableStateOf(false) }
    // Menu della scheda "I miei canali" (pressione lunga sulla scheda).
    var myChannelsTabMenu by remember(sessionId) { mutableStateOf(false) }
    var favoritesMessage by remember(sessionId) { mutableStateOf<String?>(null) }
    // Avvisi della VPN (connessione caduta, configurazione salvata…): 4 s nel
    // riquadro in basso dei preferiti. Il contatore riavvia il tempo anche se
    // arriva due volte lo stesso testo.
    var vpnMessage by remember { mutableStateOf<String?>(null) }
    var vpnMessageSerial by remember { mutableIntStateOf(0) }
    // Avviso del Log: una volta sola per sessione, all'apertura dell'app, nello
    // stesso spazio dei messaggi brevi (in basso al centro). OK lo chiude senza
    // consumare il tasto.
    var logWarning by remember(sessionId) { mutableStateOf<String?>(null) }
    var logWarningShown by remember(sessionId) { mutableStateOf(false) }
    var continueLoadingKey by remember(sessionId) { mutableStateOf<String?>(null) }
    var continueErrorMessage by remember(sessionId) { mutableStateOf<String?>(null) }
    // Il testo cercato resta quando si torna nella sezione durante la sessione.
    val searchQueryState = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val contentFocusRequester = remember { FocusRequester() }
    val drawerFocusHandle = remember { DrawerFocusHandle() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    // Sorgenti dell'elenco (S1 Xtream, S2 Lista M3U): servono al prefisso delle
    // categorie, all'etichetta delle voci e alla coda di riproduzione M3U.
    val sourcesRevision by container.sourceRepository.revision.collectAsState()
    val catalogSources by produceState(
        initialValue = emptyList<Source>(),
        sourcesRevision,
        sessionId,
    ) {
        value = runCatching { container.sourceRepository.sources() }.getOrDefault(emptyList())
    }

    // Archivi WebDAV abilitati: la voce "Archivio" del menu esiste solo se ce
    // n'è almeno uno. Elenco e archivio in uso si rileggono a ogni modifica.
    val archiveRevision by container.archiveRepository.revision.collectAsState()
    val archiveSources by produceState(
        initialValue = emptyList<Archive>(),
        archiveRevision,
        sessionId,
    ) {
        value = runCatching { container.archiveRepository.enabledArchives() }.getOrDefault(emptyList())
    }
    val currentArchive by produceState<Archive?>(
        initialValue = null,
        archiveSources,
        archiveRevision,
    ) {
        value = runCatching { container.archiveRepository.current() }.getOrNull()
    }
    // Archivio scelto con "Cambia archivio": vale finché si resta nella sezione.
    var chosenArchiveId by remember(sessionId) { mutableStateOf<String?>(null) }
    val archiveSection = remember(archiveSources, currentArchive, chosenArchiveId) {
        archiveSources.firstOrNull { it.id == chosenArchiveId } ?: currentArchive
    }
    var archiveSlideshowSeconds by remember { mutableIntStateOf(ArchiveSlideshow.DEFAULT_SECONDS) }
    LaunchedEffect(archiveRevision) {
        archiveSlideshowSeconds = container.archiveRepository.slideshowSeconds()
    }
    val drawerSections = remember(archiveSources) {
        visibleDrawerSections(archiveAvailable = archiveSources.isNotEmpty())
    }
    // La voce sparisce quando l'ultimo archivio viene spento o rimosso: se era
    // aperta, si torna a Novità invece di restare su una sezione vuota.
    LaunchedEffect(drawerSections) {
        if (selectedTab !in drawerSections) selectedTab = DrawerSection.Novita
    }

    val catalogViewModel: CatalogViewModel = viewModel(
        factory = viewModelFactory {
            initializer { CatalogViewModel(container, currentServer, currentUsername, currentPassword) }
        },
        key = catalogSessionKey(sessionId, currentServer, currentUsername),
    )
    // Un interruttore "Mostra", l'ordine delle liste o un elenco diverso non
    // ricreano più il catalogo (prima la `key` cambiava e con lei sparivano il
    // catalogo a schermo e la pagina delle Impostazioni): si rileggono le
    // sorgenti e il catalogo si ricompone in memoria, restando a schermo.
    LaunchedEffect(catalogViewModel) {
        container.sourceRepository.revision.drop(1).collect {
            catalogViewModel.reloadSources()
        }
    }
    val catalogState by catalogViewModel.ui.collectAsState()

    val settingsViewModel: SettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    container = container,
                    server = currentServer,
                    username = currentUsername,
                    password = currentPassword,
                    expiresAtEpochSeconds = expiresAtEpochSeconds,
                    status = accountStatus,
                    maxConnections = maxConnections,
                    activeConnections = activeConnections,
                    onCredentialsReplaced = { newServer, newUser, newPass ->
                        currentServer = newServer
                        currentUsername = newUser
                        currentPassword = newPass
                    },
                    onSignOut = onSignOut,
                )
            }
        },
        key = settingsSessionKey(sessionId, currentServer, currentUsername),
    )

    // Favorites for all sections
    val allFavorites by produceState<List<FavoriteItem>>(initialValue = emptyList(), favoritesTick, currentServer, currentUsername) {
        value = container.favoritesStore.getFavorites(currentServer, currentUsername)
    }

    // "I miei canali": lista personale numerata, ricaricata a ogni scrittura.
    val myChannelsRevision by container.myChannelsStore.revision.collectAsState()
    val myChannels by produceState<List<MyChannel>>(
        initialValue = emptyList(),
        myChannelsRevision,
        currentServer,
        currentUsername,
    ) {
        value = container.myChannelsStore.getChannels(currentServer, currentUsername)
    }

    // Standby (ACTION_SCREEN_OFF) e passaggio in secondo piano (ON_STOP)
    // ribloccano la sessione: nessun contenuto protetto resta visibile.
    DisposableEffect(context, container) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    container.protectedSession.lock()
                    // La visita alla pagina di gestione finisce con lo standby:
                    // al ritorno serve di nuovo il PIN.
                    container.protectedPageAccess.revoke()
                }
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        onDispose {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, container) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                container.protectedSession.lock()
                // Stesso punto del riblocco: anche l'autorizzazione alla pagina
                // "Contenuti protetti" si perde, senza toccare il PIN.
                container.protectedPageAccess.revoke()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Alla prima apertura dell'account i vecchi preferiti "live" si tolgono
    // dall'archivio preferiti: non vengono migrati in "I miei canali".
    LaunchedEffect(sessionId, currentServer, currentUsername) {
        container.myChannelsStore.migrateLegacyLiveFavorites(
            server = currentServer,
            username = currentUsername,
            favoritesStore = container.favoritesStore,
        )
        favoritesTick += 1
    }

    // Avanzamento di film ed episodi: si ricarica a ogni salvataggio del player.
    val progressRevision by container.progressStore.revision.collectAsState()
    val watchProgress by produceState<Map<String, WatchProgress>>(
        initialValue = emptyMap(),
        progressRevision,
        currentServer,
        currentUsername,
    ) {
        value = container.progressStore.getAll(currentServer, currentUsername)
    }

    // "Continua a guardare": si ricarica a ogni scrittura dell'archivio.
    val continueRevision by container.continueWatchingStore.revision.collectAsState()
    val continueEntries by produceState<List<ContinueEntry>>(
        initialValue = emptyList(),
        continueRevision,
        currentServer,
        currentUsername,
    ) {
        value = container.continueWatchingStore.getAll(currentServer, currentUsername)
    }

    // Contenuti protetti: la sessione dice se mostrarli (in memoria, spenta a
    // ogni avvio), l'archivio dice cosa è nascosto per server+utente.
    // `null` = archivio dell'account corrente non ancora letto: finché la
    // sessione è bloccata non si mostra nulla (né altro account né dati vecchi).
    val unlocked by container.protectedSession.unlocked.collectAsState()
    var lockTick by remember(sessionId) { mutableIntStateOf(0) }
    var showLock by remember(sessionId) { mutableStateOf(false) }
    LaunchedEffect(lockTick) {
        if (lockTick > 0) {
            showLock = true
            delay(1_000)
            showLock = false
        }
    }
    val protectedData by rememberProtectedData(
        store = container.protectedContentStore,
        server = currentServer,
        username = currentUsername,
    )

    // Tutte le liste visibili della schermata: con la sessione bloccata (o con
    // qualcosa di nascosto) categorie e contenuti protetti spariscono ovunque,
    // zapping e tasti numerici del player compresi.
    val visible = remember(
        catalogState.catalog,
        catalogState.recentFilms,
        catalogState.recentSeries,
        allFavorites,
        continueEntries,
        myChannels,
        protectedData,
        unlocked,
    ) {
        visibleContent(
            catalog = catalogState.catalog,
            recentFilms = catalogState.recentFilms,
            recentSeries = catalogState.recentSeries,
            favorites = allFavorites,
            continueEntries = continueEntries,
            myChannels = myChannels,
            data = protectedData,
            unlocked = unlocked,
            m3uNovelties = catalogState.m3uNovelties,
        )
    }
    val visibleCatalog = visible.catalog

    // Sorgente della sezione Film: "Xtream" o "Liste M3U". La scelta vale finché
    // l'app resta aperta (tornando in Film si ritrova la sorgente in uso), ma
    // non va su disco: alla riapertura dell'app si riparte da Xtream, la prima
    // disponibile. Con una sola sorgente il comando non c'è.
    var filmSourceKey by remember { mutableStateOf<String?>(null) }
    val filmSourceOptions = remember(catalogState.xtreamCatalog, catalogState.m3uCatalog) {
        filmSourceOptionsFor(
            hasXtreamFilms = catalogState.xtreamCatalog?.vodStreams?.isNotEmpty() == true,
            hasM3uFilms = catalogState.m3uCatalog?.vodStreams?.isNotEmpty() == true,
        )
    }
    val filmSource = resolveFilmSource(filmSourceOptions, filmSourceKey)
    val visibleFilmCatalog = remember(
        catalogState.xtreamCatalog,
        catalogState.m3uCatalog,
        filmSource?.key,
        protectedData,
        unlocked,
    ) {
        protectedFilmCatalog(
            catalog = when (filmSource?.key) {
                SectionSourceKeys.M3U_LISTS -> catalogState.m3uCatalog
                SectionSourceKeys.XTREAM -> catalogState.xtreamCatalog
                else -> null
            },
            data = protectedData,
            unlocked = unlocked,
        )
    }
    val visibleRecentFilms = visible.recentFilms
    val visibleRecentSeries = visible.recentSeries
    val visibleFavorites = visible.favorites
    // "Continua a guardare" mostra solo ciò che il catalogo mostra: le voci di
    // una lista spenta o sparita dall'indice non compaiono (la card sarebbe una
    // porta chiusa). I dati restano archiviati: se la lista torna, tornano.
    val enabledSourceIds = remember(catalogSources, sourcesRevision) {
        val listsVisible = container.sourceRepository.listsVisible()
        catalogSources
            .filter { source -> source.enabled && (source.type != SourceType.M3U || listsVisible) }
            .mapTo(HashSet()) { source -> source.id }
    }
    val visibleContinueEntries = remember(visible.continueEntries, enabledSourceIds) {
        PlayableContinueEntries.playable(visible.continueEntries, enabledSourceIds)
    }
    val visibleMyChannels = visible.myChannels
    val visibleMyChannelIds = remember(visibleMyChannels) { visibleMyChannels.map { it.streamId }.toSet() }

    // Riblocco dalla pagina delle Impostazioni con un player aperto: il player
    // si chiude subito (stessa uscita dell'OK/Indietro, con ripristino del
    // focus nella sezione) e le liste tornano filtrate.
    var restrictedPlayerId by remember(sessionId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(unlocked) {
        if (unlocked) restrictedPlayerId = null
        if (!unlocked && playerSession != null && playerSession?.id != restrictedPlayerId) {
            playerSession = null
            playerReturnTick += 1
        }
    }

    // Aggiornamenti dell'app: stato condiviso con le Impostazioni (una sola
    // fonte, nessuna richiesta duplicata) e controllo all'apertura della
    // schermata principale, poi ogni 12 ore finché l'app resta aperta.
    val updateCheckState by container.updateChecker.state.collectAsState()
    LaunchedEffect(container, sessionId) {
        container.updateChecker.startPeriodicChecks()
    }

    LaunchedEffect(Unit) {
        delay(200)
        contentFocusRequester.requestFocus()
    }

    LaunchedEffect(favoritesMessage) {
        if (favoritesMessage != null) {
            delay(2000)
            favoritesMessage = null
        }
    }

    LaunchedEffect(container) {
        container.vpnController.messages.collect { message ->
            vpnMessage = message
            vpnMessageSerial++
        }
    }

    LaunchedEffect(vpnMessageSerial) {
        if (vpnMessage != null) {
            delay(VPN_MESSAGE_MILLIS)
            vpnMessage = null
        }
    }

    // Log dei problemi permanenti: se ha messaggi, all'apertura compare l'avviso.
    val issueLogEntries by container.issueLogStore.entries.collectAsState()
    val logMessageCount = remember(issueLogEntries) { IssueLog.visible(issueLogEntries).size }
    LaunchedEffect(logMessageCount) {
        if (!logWarningShown && logMessageCount > 0) {
            logWarningShown = true
            logWarning = LOG_WARNING_MESSAGE
        }
    }

    LaunchedEffect(logWarning) {
        if (logWarning != null) {
            delay(LOG_WARNING_MILLIS)
            logWarning = null
        }
    }

    BackHandler(enabled = true) {
        if (showExitConfirm) {
            showExitConfirm = false
            // return focus to Novità drawer
            scope.launch {
                drawerState.setValue(DrawerValue.Open)
                drawerFocusHandle.requestFocus()
            }
            return@BackHandler
        }
        if (drawerState.currentValue == DrawerValue.Open) {
            if (selectedTab != DrawerSection.Novita) {
                liveCategoryEntry = null
                restoreCategoryFavoriteId = null
                selectedTab = DrawerSection.Novita
                // Drawer will auto-focus Novità via LaunchedEffect; ensure request
                scope.launch {
                    // small delay to allow LaunchedEffect to set handle
                    delay(50)
                    drawerFocusHandle.requestFocus()
                }
            } else {
                showExitConfirm = true
            }
            return@BackHandler
        }
        if (selectedTab == DrawerSection.Live && liveCategoryEntry != null) {
            restoreCategoryFavoriteId = liveCategoryEntry?.id
            liveCategoryEntry = null
            selectedTab = DrawerSection.Preferiti
            return@BackHandler
        }
        // In content -> focus menu
        scope.launch {
            drawerState.setValue(DrawerValue.Open)
        }
    }

    /**
     * Sessione del player per un video dell'archivio: la coda è la **cartella**
     * aperta (Successivo/Precedente) e l'archivio viaggia nella sessione, così
     * la sorgente dati manda l'autenticazione al solo host dell'archivio.
     */
    fun playArchiveVideo(archive: Archive, folderUrl: String, videos: List<ArchiveEntry>, index: Int) {
        returnArchiveVideo = null
        container.applicationScope.launch { container.archiveRepository.rememberUsed(archive.id) }
        playerSession = PlayerSession(
            id = System.nanoTime(),
            server = currentServer,
            username = currentUsername,
            password = currentPassword,
            allowedOutputFormats = allowedOutputFormats,
            liveFormat = container.playerPreferences.liveStreamFormat,
            serverTimezone = serverTimezone,
            source = PlaybackSource.Archive(
                archiveId = archive.id,
                archiveName = it.felixvision.tv.data.archive.Archives.displayName(archive),
                folderUrl = folderUrl,
                videos = videos,
                startIndex = index,
            ),
            archive = archive,
        )
    }

    fun newPlayerSession(
        source: PlaybackSource,
        autoResume: Boolean = false,
    ) = PlayerSession(
        id = System.nanoTime(),
        server = currentServer,
        username = currentUsername,
        password = currentPassword,
        allowedOutputFormats = allowedOutputFormats,
        // Formato Live scelto in Impostazioni → Player, letto a ogni sessione:
        // un cambio di impostazione vale dal canale aperto dopo.
        liveFormat = container.playerPreferences.liveStreamFormat,
        serverTimezone = serverTimezone,
        source = source,
        autoResume = autoResume,
    )

    fun playLive(channel: LiveStream) {
        val catalog = visibleCatalog
        val allStreams = catalog?.liveStreams.orEmpty()
        val categories = catalog?.liveCategories.orEmpty()
        // Zapping nella categoria di partenza; il player riceve anche tutti i
        // canali Live del catalogo per il cambio canale digitando il numero.
        val target = ChannelNumberInput.resolveZappingTarget(
            channel = channel,
            allStreams = allStreams,
            categories = categories,
        )
        playerSession = newPlayerSession(
            PlaybackSource.Live(
                channels = target.channels,
                startIndex = target.startIndex,
                categoryId = target.categoryId,
                categoryName = target.categoryName,
                allChannels = allStreams.ifEmpty { target.channels },
                categories = categories,
            )
        )
    }

    /** Avvia il fullscreen con Su/Giù limitati alla categoria attiva della Guida. */
    fun playLiveFromGuide(
        channel: LiveStream,
        category: GuideCategory,
        categoryStreams: List<LiveStream>,
    ) {
        val catalog = visibleCatalog ?: return
        val visibleStreams = catalog.liveStreams
        val visibleStreamIds = visibleStreams.mapTo(HashSet()) { it.streamId }
        val channels = categoryStreams.filter { it.streamId in visibleStreamIds }
        val startIndex = channels.indexOfFirst { it.streamId == channel.streamId }
        if (startIndex < 0) return
        playerSession = newPlayerSession(
            PlaybackSource.Live(
                channels = channels,
                startIndex = startIndex,
                categoryId = category.id.takeUnless { it == GUIDE_UNCATEGORIZED_CATEGORY_ID },
                categoryName = category.name,
                allChannels = visibleStreams,
                categories = catalog?.liveCategories.orEmpty(),
                returnToGuide = true,
            ),
        )
    }

    /**
     * OK su un canale di "I miei canali": player con zapping Su/Giù nell'ordine
     * della lista (circolare) e numerazione personale dei tasti numerici.
     */
    fun playMyChannel(channel: MyChannel) {
        val catalog = visibleCatalog
        val ordered = MyChannelPlayback.streams(visibleMyChannels, catalog?.liveStreams.orEmpty())
            .ifEmpty { listOf(LiveStream(streamId = channel.streamId, name = channel.name, streamIcon = channel.logo)) }
        val index = ordered.indexOfFirst { it.streamId == channel.streamId }.coerceAtLeast(0)
        playerSession = newPlayerSession(
            PlaybackSource.Live(
                channels = ordered,
                startIndex = index,
                categoryId = null,
                categoryName = "I miei canali",
                allChannels = ordered,
                categories = emptyList(),
                numbering = ChannelListOrigin.MY_CHANNELS.numbering,
            )
        )
    }

    /** Pressione lunga su un canale: aggiunta o menu di modifica. */
    fun openMyChannelDialog(stream: LiveStream) {
        myChannelEditFromMyChannels = false
        myChannelEdit = MyChannel(
            streamId = stream.streamId,
            name = stream.name,
            logo = stream.streamIcon,
        )
    }

    fun closeMyChannelDialog(channel: MyChannel?, focusTarget: MyChannel? = channel) {
        myChannelEdit = null
        myChannelEditFromMyChannels = false
        if (focusTarget != null) {
            myChannelFocusId = focusTarget.streamId
            myChannelFocusTick += 1
        }
    }

    fun confirmMyChannelPosition(channel: MyChannel, position: Int) {
        val restoreOriginalSlot = myChannelEditFromMyChannels
        scope.launch {
            val current = container.myChannelsStore.getChannels(currentServer, currentUsername)
            val wasInMyChannels = MyChannels.contains(current, channel.streamId)
            val updated = if (wasInMyChannels) {
                container.myChannelsStore.moveTo(currentServer, currentUsername, channel.streamId, position)
            } else {
                container.myChannelsStore.insertAt(currentServer, currentUsername, channel, position)
            }
            val focusTarget = if (restoreOriginalSlot && wasInMyChannels) {
                myChannelFocusTargetAtOriginalPosition(current, updated, channel.streamId)
            } else {
                null
            }
            closeMyChannelDialog(channel, focusTarget ?: channel)
        }
    }

    /**
     * Spostamento di una posizione dal menu: il menu resta aperto e mostra il
     * numero aggiornato; alla chiusura il focus torna sul canale modificato.
     */
    fun moveMyChannel(channel: MyChannel, up: Boolean) {
        scope.launch {
            if (up) {
                container.myChannelsStore.moveUp(currentServer, currentUsername, channel.streamId)
            } else {
                container.myChannelsStore.moveDown(currentServer, currentUsername, channel.streamId)
            }
        }
    }

    fun removeMyChannel(channel: MyChannel) {
        // Dopo la rimozione il focus va alla riga che prende il posto rimosso;
        // se era l'ultima, al canale precedente. Se la lista resta vuota il
        // ripristino usa l'id rimosso e la sezione porta il focus sulla scheda.
        val focusTarget = myChannelFocusTargetAfterRemoval(visibleMyChannels, channel.streamId)
        scope.launch {
            container.myChannelsStore.remove(currentServer, currentUsername, channel.streamId)
            closeMyChannelDialog(focusTarget ?: channel)
        }
    }

    /** Apre la pagina di scelta multipla, con la selezione azzerata. */
    fun openMyChannelPicker(mode: MyChannelPickerMode) {
        myChannelsTabMenu = false
        myChannelPickerSelection = emptyList()
        myChannelPicker = mode
    }

    fun closeMyChannelPicker() {
        myChannelPicker = null
        myChannelPickerConfirm = false
        myChannelPickerSelection = emptyList()
    }

    /**
     * Scrive la selezione: aggiunta in fondo nell'ordine di scelta (i canali già
     * presenti restano dove sono e non si duplicano) oppure rimozione. Una sola
     * scrittura sull'archivio, come la rimozione multipla dei Contenuti
     * protetti; il focus torna alla scheda "I miei canali".
     */
    fun confirmMyChannelPicker() {
        val mode = myChannelPicker ?: return
        val selectedIds = myChannelPickerSelection.toList()
        myChannelPickerConfirm = false
        if (selectedIds.isEmpty()) {
            closeMyChannelPicker()
            return
        }
        val catalogNow = visibleCatalog
        val catalogStreams = catalogNow?.liveStreams.orEmpty()
        scope.launch {
            val current = container.myChannelsStore.getChannels(currentServer, currentUsername)
            val updated: MyChannelBulkResult = when (mode) {
                MyChannelPickerMode.Add -> {
                    val byId = catalogStreams.associateBy { it.streamId }
                    val toAdd = selectedIds.mapNotNull { byId[it]?.toMyChannel() }
                    MyChannelBulk.addAll(current, toAdd)
                }
                MyChannelPickerMode.Remove ->
                    MyChannelBulk.removeAll(current, selectedIds)
            }
            if (updated.channels != current) {
                container.myChannelsStore.setChannels(currentServer, currentUsername, updated.channels)
            }
            val message = when {
                mode == MyChannelPickerMode.Add && updated.added.isNotEmpty() ->
                    if (updated.added.size == 1) "1 canale aggiunto" else "${updated.added.size} canali aggiunti"
                mode == MyChannelPickerMode.Remove && updated.removed.isNotEmpty() ->
                    if (updated.removed.size == 1) "1 canale rimosso" else "${updated.removed.size} canali rimossi"
                else -> null
            }
            closeMyChannelPicker()
            if (message != null) favoritesMessage = message
        }
    }

    fun playMovie(film: VodStream, autoResume: Boolean = false) {
        // Da Preferiti/Novità/Continua a guardare la card può non avere
        // l'estensione del contenitore: se il catalogo è disponibile si usa la
        // voce completa.
        val resolved = visibleCatalog
            ?.vodStreams
            ?.firstOrNull { it.streamId == film.streamId }
            ?: film
        // Voce della Lista M3U: indirizzo diretto e coda della categoria
        // nell'ordine del file (Successivo/Precedente e passaggio automatico).
        val m3uSource = container.m3uSourceService.sourceOf(resolved.streamId, catalogSources)
        val directTargets = m3uSource
            ?.let { container.m3uSourceService.directTargetsFor(it) }
            .orEmpty()
        val directUrls = directTargets.mapValues { (_, target) -> target.url }
        val directHeaders = directTargets
            .filterValues { target -> target.headers.isNotEmpty() }
            .mapValues { (_, target) -> target.headers }
        val queue = m3uSource
            ?.let { source -> resolved.categoryId?.let { container.m3uSourceService.queueFor(source, it) } }
            .orEmpty().let { items ->
                if (unlocked) items else protectedData?.let { ProtectedFilter.filterVodStreams(items, it) }.orEmpty()
            }
        val queueIndex = queue.indexOfFirst { it.streamId == resolved.streamId }
        playerSession = newPlayerSession(
            PlaybackSource.Movie(
                stream = resolved,
                categoryId = resolved.categoryId,
                title = resolved.name.ifBlank { film.name },
                directUrl = directUrls[resolved.streamId],
                directHeaders = directHeaders[resolved.streamId].orEmpty(),
                queue = queue,
                startIndex = if (queueIndex >= 0) queueIndex else 0,
                directUrls = directUrls,
                directHeadersById = directHeaders,
            ),
            autoResume = autoResume,
        )
    }

    fun playEpisode(playback: SeriesPlayback) {
        playerSession = newPlayerSession(PlaybackSource.Series(playback))
    }

    fun showContinueError(message: String) {
        continueErrorMessage = message
        scope.launch {
            delay(5000)
            if (continueErrorMessage == message) continueErrorMessage = null
        }
    }

    /**
     * Le serie hanno bisogno della coda episodi della scheda: le informazioni
     * si caricano al momento, con indicatore di caricamento e messaggio
     * d'errore senza URL.
     */
    fun openContinueSeries(entry: ContinueEntry) {
        val seriesId = entry.seriesId ?: return
        val startedAtLock = lockTick
        continueLoadingKey = entry.key
        continueErrorMessage = null
        scope.launch {
            val info = try {
                catalogViewModel.loadSeriesInfo(seriesId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (startedAtLock != lockTick) return@launch
            continueLoadingKey = null
            if (info == null) {
                showContinueError("Informazioni della serie non disponibili. Riprova.")
                return@launch
            }
            val seasonOrder = deriveSeasons(info.seasons, info.episodes).map { it.seasonNumber }
            val queue = buildEpisodeQueue(seasonOrder, info.episodes)
            if (queue.isEmpty()) {
                showContinueError("Nessun episodio disponibile per questa serie.")
                return@launch
            }
            val savedIndex = indexOfEpisode(queue, entry.episodeId.orEmpty())
            playerSession = newPlayerSession(
                PlaybackSource.Series(
                    SeriesPlayback(
                        seriesId = seriesId,
                        title = entry.title,
                        categoryId = entry.categoryId,
                        queue = queue,
                        startIndex = if (savedIndex >= 0) savedIndex else 0,
                        cover = entry.poster,
                    ),
                ),
                autoResume = true,
            )
        }
    }

    /**
     * "Continua a guardare": OK avvia subito il player dal punto salvato, senza
     * la finestra "Riprendi".
     */
    fun openContinueEntry(entry: ContinueEntry) {
        if (entry.isMovie) {
            val streamId = entry.streamId ?: return
            val fromCatalog = visibleCatalog?.vodStreams?.firstOrNull { it.streamId == streamId }
            val film = fromCatalog ?: VodStream(
                streamId = streamId,
                name = entry.title,
                streamIcon = entry.poster,
                categoryId = entry.categoryId,
                containerExtension = entry.containerExtension,
            )
            playMovie(
                film = film.copy(
                    name = film.name.ifBlank { entry.title },
                    streamIcon = film.streamIcon ?: entry.poster,
                    containerExtension = film.containerExtension ?: entry.containerExtension,
                ),
                autoResume = true,
            )
            return
        }
        openContinueSeries(entry)
    }

    /** Pressione lunga nella riga: la voce sparisce finché non viene ripresa. */
    fun hideContinueEntry(entry: ContinueEntry) {
        scope.launch {
            container.continueWatchingStore.hide(currentServer, currentUsername, entry.key)
            favoritesMessage = "Rimosso da Continua a guardare"
        }
    }

    /** "Segna come (non) visto" dai cataloghi: l'archivio aggiorna subito le icone. */
    fun setMovieWatched(film: VodStream, watched: Boolean, durationMillis: Long) {
        scope.launch {
            val key = ProgressKeys.movie(film.streamId)
            if (watched) {
                container.progressStore.markWatched(currentServer, currentUsername, key, durationMillis)
                // "Segna come visto" toglie la voce film da Continua a guardare;
                // "Segna come non visto" non la ricrea.
                container.continueWatchingStore.remove(
                    currentServer,
                    currentUsername,
                    ContinueEntry.movieKey(film.streamId),
                )
            } else {
                container.progressStore.remove(currentServer, currentUsername, key)
            }
        }
    }

    fun setEpisodeWatched(episode: Episode, watched: Boolean, durationMillis: Long) {
        scope.launch {
            val key = ProgressKeys.episode(episode.id)
            if (watched) {
                container.progressStore.markWatched(currentServer, currentUsername, key, durationMillis)
            } else {
                container.progressStore.remove(currentServer, currentUsername, key)
            }
        }
    }

    fun toggleFavorite(item: FavoriteItem) {
        scope.launch {
            val added = container.favoritesStore.toggleFavorite(currentServer, currentUsername, item)
            favoritesTick += 1
            favoritesMessage = if (added) "Aggiunto ai preferiti" else "Rimosso dai preferiti"
        }
    }

    val performLock by rememberUpdatedState<(QuickLock) -> Unit> { shortcut ->
        container.protectedSession.lock()
        container.protectedPageAccess.revoke()
        val active = playerSession
        if (active != null) {
            if (shortcut.restrictPlayer?.invoke(protectedData, catalogState.catalog) == true) {
                restrictedPlayerId = active.id
            } else {
                playerSession = null
                playerReturnTick++
            }
        }
        // Chiudere anche i pannelli aperti su dati non ancora filtrati.
        showExitConfirm = false
        settingsViewModel.onExitCancel()
        myChannelEdit = null
        myChannelsTabMenu = false
        myChannelPicker = null
        myChannelPickerSelection = emptyList()
        myChannelPickerConfirm = false
        liveCategoryEntry = null
        restoreCategoryFavoriteId = null
        continueLoadingKey = null
        lockTick++
    }
    val shortcut = remember(sessionId, currentServer, currentUsername) {
        QuickLock(
            enabled = { container.protectedSession.unlocked.value || container.protectedPageAccess.isAuthorized },
            perform = { performLock(it) },
        )
    }

    val refreshEnabled by rememberUpdatedState(playerSession == null && !(selectedTab == DrawerSection.GuidaTv && guidePreviewPlaying) && !showShortcutCatalogDialog)
    val refreshAction by rememberUpdatedState<() -> Unit> {
        showShortcutCatalogDialog = true
        if (!catalogState.isRefreshing && !catalogState.isLoading) catalogViewModel.refreshManual()
    }
    val catalogShortcut = remember(sessionId) {
        CatalogShortcut(enabled = { refreshEnabled }, run = { refreshAction() })
    }

    // La scheda serie legge da qui la stagione dell'episodio da continuare.
    CompositionLocalProvider(
        LocalContinueEntries provides visibleContinueEntries,
        LocalQuickLock provides shortcut,
        LocalCatalogShortcut provides catalogShortcut,
        LocalLockBadge provides showLock,
    ) {
    QuickLockHost(lockTick, playerSession != null, scale) {
    FvpNavigationDrawer(
        selected = selectedTab,
        sections = drawerSections,
        onSelect = {
            liveCategoryEntry = null
            restoreCategoryFavoriteId = null
            selectedTab = it
        },
        scale = scale,
        drawerState = drawerState,
        contentFocusRequester = contentFocusRequester,
        drawerFocusHandle = drawerFocusHandle,
        // Pallino arancio su Impostazioni finché l'app non risulta aggiornata;
        // un errore di controllo non mostra nulla nel menu.
        updateAvailable = updateCheckState is UpdateCheckState.Available,
    ) {
        // Sfondo unico dell'area a destra del menu (colonna categorie e contenuti
        // compresi): base #1C1C1E e due aloni verdi molto tenui.
        AppBackground(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(scale.dp(8f))
                    .onPreviewKeyEvent { event ->
                        // OK chiude l'avviso del Log ma non consuma il tasto: la
                        // pressione arriva comunque all'elemento focalizzato,
                        // che fa quello che avrebbe fatto.
                        if (logWarning == null) return@onPreviewKeyEvent false
                        if (
                            event.type == KeyEventType.KeyDown &&
                            (event.key == Key.DirectionCenter || event.key == Key.Enter)
                        ) {
                            logWarning = null
                        }
                        false
                    },
            ) {
                when {
                    // Archivio WebDAV: si compone prima dei rami globali, così
                    // non dipende dal catalogo Xtream (che può non esserci).
                    selectedTab == DrawerSection.Archivio && archiveSection != null -> {
                        val active = archiveSection
                        val thumbnails = remember(active) { ArchiveThumbnailLoader(container.webDavClient, active) }
                        ArchiveBrowser(
                            archive = active,
                            credentials = active.credentials,
                            archives = archiveSources,
                            dav = container.davReader,
                            slideshowSeconds = archiveSlideshowSeconds,
                            initialGridView = remember { container.archiveRepository.gridView },
                            onGridViewChange = { container.archiveRepository.gridView = it },
                            loadThumbnail = thumbnails::load,
                            playerIsOpen = playerSession != null,
                            refocusTick = playerReturnTick,
                            returnedVideo = returnArchiveVideo,
                            scale = scale,
                            modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                            onExit = {
                                // Dalla radice si esce: resta la sezione, il
                                // focus torna alla voce del menu con Indietro.
                                scope.launch {
                                    drawerState.setValue(DrawerValue.Open)
                                    drawerFocusHandle.requestFocus()
                                }
                            },
                            onPlayVideo = { folderUrl, videos, index ->
                                playArchiveVideo(active, folderUrl, videos, index)
                            },
                            onSwitchArchive = { chosen -> chosenArchiveId = chosen.id },
                            onSlideshowSecondsChange = { seconds ->
                                archiveSlideshowSeconds = seconds
                                scope.launch { container.archiveRepository.setSlideshowSeconds(seconds) }
                            },
                        )
                    }
                    // La Guida riceve esclusivamente il catalogo già filtrato
                    // dai contenuti protetti: mai le liste grezze del provider.
                    selectedTab == DrawerSection.GuidaTv -> GuideTvSection(
                        contentFocusRequester = contentFocusRequester,
                        modifier = Modifier.fillMaxSize(),
                        categories = visibleCatalog?.liveCategories.orEmpty(),
                        streams = visibleCatalog?.liveStreams.orEmpty(),
                        guideDataSource = container.guideEpgRepository,
                        server = currentServer,
                        username = currentUsername,
                        password = currentPassword,
                        allowedOutputFormats = allowedOutputFormats,
                        liveFormat = container.playerPreferences.liveStreamFormat,
                        videoFormatStore = container.channelVideoFormatStore,
                        // Volume unico: la Guida TV legge e scrive lo stesso
                        // livello del player grande.
                        volumeStore = container.volumeStore,
                        scale = scale,
                        clock = container.clock,
                        focusChannelId = guideReturnChannelId,
                        focusChannelTick = guideReturnTick,
                        onChannelFocusRestored = { guideReturnChannelId = null },
                        onPreviewPlayingChange = { guidePreviewPlaying = it },
                        onPlayFullscreen = { channel, category, categoryStreams ->
                            playLiveFromGuide(channel, category, categoryStreams)
                        },
                    )
                    // Le Impostazioni non dipendono dal catalogo: restano sempre
                    // raggiungibili, anche mentre il catalogo si carica e anche
                    // senza sorgenti attive (è il posto dove si riaccendono).
                    // Vanno prima dei rami "globali": nessuno di loro deve
                    // sostituire questa schermata.
                    selectedTab == DrawerSection.Impostazioni -> SettingsScreen(
                        viewModel = settingsViewModel,
                        scale = scale,
                        modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                        contentFocusRequester = contentFocusRequester,
                        catalogSections = catalogState.refreshSections,
                        catalogRefreshing = catalogState.isRefreshing,
                        catalogLastUpdateMillis = catalogState.lastUpdateMillis,
                        onRefreshCatalog = { catalogViewModel.refreshManual() },
                        // Catalogo per la pagina "Contenuti protetti":
                        // categorie e contenuti da nascondere.
                        catalog = catalogState.catalog,
                    )
                    // L'attesa del primo catalogo è a schermo intero: il BrandBackdrop
                    // è composto in fondo a questa schermata, sopra il menu laterale.
                    // Nessuna sorgente attiva: si dice dove riaccenderla e si offre
                    // la scorciatoia per tornarci senza passare dal menu.
                    !catalogState.hasAnySource -> EmptyState(
                        title = "Nessuna sorgente attiva",
                        description = "Attiva una sorgente in Impostazioni → Account per vedere i contenuti.",
                        scale = scale,
                        modifier = Modifier.align(Alignment.Center),
                        actionLabel = "Apri Impostazioni",
                        onAction = { selectedTab = DrawerSection.Impostazioni },
                    )
                    catalogState.isLoading && catalogState.catalog == null -> Unit
                    catalogState.errorMessage != null && catalogState.catalog == null -> {
                        ErrorState(message = catalogState.errorMessage!!, scale = scale, onRetry = { catalogViewModel.retry() }, modifier = Modifier.align(Alignment.Center))
                    }
                    else -> {
                        // Catalogo visibile: tutto ciò che non è protetto.
                        val catalog: Catalog? = visibleCatalog
                        if (visible.pending) {
                            // Sessione bloccata e contenuti protetti dell'account
                            // corrente non ancora letti: nessuna sezione e nessun
                            // "Catalogo vuoto", lo stesso vuoto dell'attesa del
                            // primo catalogo. Il menu laterale resta.
                        } else if (catalog != null) {
                            when (selectedTab) {
                                DrawerSection.Novita -> NovitaSection(
                                    recentFilms = visibleRecentFilms,
                                    recentSeries = visibleRecentSeries,
                                    m3uNoveltyFilms = m3uHomeNovelties(visible.m3uNovelties),
                                    m3uSourceLabels = catalogState.m3uSourceLabels,
                                    scale = scale,
                                    onLongPressFilm = { vod ->
                                        val fav = FavoriteItem(id = "vod_${vod.streamId}", type = "vod", title = vod.name, poster = vod.streamIcon, categoryId = vod.categoryId)
                                        toggleFavorite(fav)
                                    },
                                    onLongPressSeries = { serie ->
                                        val fav = FavoriteItem(id = "series_${serie.seriesId}", type = "series", title = serie.name, poster = serie.cover, categoryId = serie.categoryId)
                                        toggleFavorite(fav)
                                    },
                                    onPlayFilm = { film -> playMovie(film) },
                                    onPlayEpisode = { _, playback -> playEpisode(playback) },
                                    onSetEpisodeWatched = { episode, watched, duration ->
                                        setEpisodeWatched(episode, watched, duration)
                                    },
                                    onToggleWatched = { film, watched, duration ->
                                        setMovieWatched(film, watched, duration)
                                    },
                                    favorites = visibleFavorites,
                                    catalogViewModel = catalogViewModel,
                                    contentFocusRequester = contentFocusRequester,
                                    progress = watchProgress,
                                    continueEntries = visibleContinueEntries,
                                    continueLoadingKey = continueLoadingKey,
                                    continueErrorMessage = continueErrorMessage,
                                    onPlayContinueEntry = { entry -> openContinueEntry(entry) },
                                    onRemoveContinueEntry = { entry -> hideContinueEntry(entry) },
                                    onToggleContinueFavorite = { favorite -> toggleFavorite(favorite) },
                                    playerIsOpen = playerSession != null,
                                    refocusTick = playerReturnTick,
                                    focusEpisodeId = returnEpisodeId,
                                    modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                                )
                                DrawerSection.GuidaTv -> Unit
                                // L'Archivio non dipende dal catalogo, quindi
                                // non arriva mai in questo ramo.
                                DrawerSection.Archivio -> Unit
                                DrawerSection.Live -> LiveSection(
                                    initialCategoryId = liveCategoryEntry?.categoryId,
                                    onLongPressCategory = { category ->
                                        toggleFavorite(FavoriteItem.liveCategory(category.categoryId, category.categoryName ?: "Senza nome"))
                                    },
                                    categories = catalog.liveCategories,
                                    streams = catalog.liveStreams,
                                    scale = scale,
                                    onSelectChannel = { stream -> playLive(stream) },
                                    onLongPressChannel = { stream -> openMyChannelDialog(stream) },
                                    favorites = visibleFavorites,
                                    myChannelIds = visibleMyChannelIds,
                                    epgClient = container.channelScheduleLoader,
                                    epgServer = currentServer,
                                    epgUsername = currentUsername,
                                    epgPassword = currentPassword,
                                    clock = container.clock,
                                    contentFocusRequester = contentFocusRequester,
                                    focusChannelId = returnLiveChannelId,
                                    focusChannelTick = playerReturnTick,
                                    onChannelFocusRestored = { returnLiveChannelId = null },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                DrawerSection.Film -> FilmSection(
                                    categories = visibleFilmCatalog?.vodCategories.orEmpty(),
                                    streams = visibleFilmCatalog?.vodStreams.orEmpty(),
                                    // Le due Novità restano separate: con le liste
                                    // scelte la categoria NOVITÀ mostra le voci
                                    // comparse dopo la baseline, non i recenti Xtream.
                                    recentStreams = if (filmSource?.key == SectionSourceKeys.M3U_LISTS) {
                                        emptyList()
                                    } else {
                                        visibleRecentFilms
                                    },
                                    // In Film il tetto è più alto che in Home:
                                    // filtro dei protetti, poi taglio.
                                    m3uNovelties = if (filmSource?.key == SectionSourceKeys.M3U_LISTS) {
                                        m3uFilmNovelties(visible.m3uNovelties)
                                    } else {
                                        emptyList()
                                    },
                                    m3uDates = catalogState.m3uDates,
                                    scale = scale,
                                    onLongPressFilm = { vod ->
                                        val fav = FavoriteItem(id = "vod_${vod.streamId}", type = "vod", title = vod.name, poster = vod.streamIcon, categoryId = vod.categoryId)
                                        toggleFavorite(fav)
                                    },
                                    onPlayFilm = { film -> playMovie(film) },
                                    favorites = visibleFavorites,
                                    catalogViewModel = catalogViewModel,
                                    progress = watchProgress,
                                    onToggleWatched = { film, watched, duration ->
                                        setMovieWatched(film, watched, duration)
                                    },
                                    refocusTick = playerReturnTick,
                                    contentFocusRequester = contentFocusRequester,
                                    sortStorage = categorySortStore,
                                    filmSourceOptions = filmSourceOptions,
                                    selectedFilmSource = filmSource?.key,
                                    onSelectFilmSource = { key -> filmSourceKey = key },
                                    modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                                )
                                DrawerSection.Serie -> SerieSection(
                                    categories = catalog.seriesCategories,
                                    series = catalog.series,
                                    recentSeries = visibleRecentSeries,
                                    scale = scale,
                                    onLongPressSerie = { serie ->
                                        val fav = FavoriteItem(id = "series_${serie.seriesId}", type = "series", title = serie.name, poster = serie.cover, categoryId = serie.categoryId)
                                        toggleFavorite(fav)
                                    },
                                    onPlayEpisode = { _, playback -> playEpisode(playback) },
                                    onSetEpisodeWatched = { episode, watched, duration ->
                                        setEpisodeWatched(episode, watched, duration)
                                    },
                                    favorites = visibleFavorites,
                                    catalogViewModel = catalogViewModel,
                                    contentFocusRequester = contentFocusRequester,
                                    progress = watchProgress,
                                    refocusTick = playerReturnTick,
                                    focusEpisodeId = returnEpisodeId,
                                    sortStorage = categorySortStore,
                                    modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                                )
                                DrawerSection.Preferiti -> {
                                    FavoritesSection(
                                        favorites = visibleFavorites,
                                        liveCategories = catalog.liveCategories,
                                        liveStreams = catalog.liveStreams,
                                        restoreCategoryFavoriteId = restoreCategoryFavoriteId,
                                        onCategoryFocusRestored = { restoreCategoryFavoriteId = null },
                                        scale = scale,
                                        onSelectFavorite = { favorite ->
                                            if (favorite.type == FavoriteItem.LIVE_CATEGORY) {
                                                if (catalog.liveCategories.any { it.categoryId == favorite.categoryId }) {
                                                    liveCategoryEntry = favorite
                                                    restoreCategoryFavoriteId = null
                                                    selectedTab = DrawerSection.Live
                                                }
                                            }
                                        },
                                        onToggleFavorite = { toggleFavorite(it) },
                                        onPlayLive = { stream -> playLive(stream) },
                                        onPlayVod = { film -> playMovie(film) },
                                        onPlayEpisode = { _, playback -> playEpisode(playback) },
                                        onSetEpisodeWatched = { episode, watched, duration ->
                                            setEpisodeWatched(episode, watched, duration)
                                        },
                                        onToggleWatched = { film, watched, duration ->
                                            setMovieWatched(film, watched, duration)
                                        },
                                        progress = watchProgress,
                                        refocusTick = playerReturnTick,
                                        focusEpisodeId = returnEpisodeId,
                                        catalogViewModel = catalogViewModel,
                                        contentFocusRequester = contentFocusRequester,
                                        myChannels = visibleMyChannels,
                                        epgClient = container.channelScheduleLoader,
                                        epgServer = currentServer,
                                        epgUsername = currentUsername,
                                        epgPassword = currentPassword,
                                        clock = container.clock,
                                        onPlayMyChannel = { channel -> playMyChannel(channel) },
                                        onLongPressMyChannel = { channel ->
                                            myChannelEditFromMyChannels = true
                                            myChannelEdit = channel
                                        },
                                        onLongPressMyChannelsTab = { myChannelsTabMenu = true },
                                        focusMyChannelId = myChannelFocusId,
                                        focusMyChannelTick = myChannelFocusTick,
                                        onMyChannelFocusRestored = { myChannelFocusId = null },
                                        modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                                    )
                                }
                                DrawerSection.Cerca -> SearchSection(
                                    queryState = searchQueryState,
                                    catalog = catalog,
                                    scale = scale,
                                    favorites = visibleFavorites,
                                    progress = watchProgress,
                                    catalogViewModel = catalogViewModel,
                                    onPlayLive = { stream -> playLive(stream) },
                                    onPlayFilm = { film -> playMovie(film) },
                                    onPlayEpisode = { _, playback -> playEpisode(playback) },
                                    onToggleFavorite = { favorite -> toggleFavorite(favorite) },
                                    onLongPressLive = { stream -> openMyChannelDialog(stream) },
                                    myChannelIds = visibleMyChannelIds,
                                    onSetEpisodeWatched = { episode, watched, duration ->
                                        setEpisodeWatched(episode, watched, duration)
                                    },
                                    onToggleWatched = { film, watched, duration ->
                                        setMovieWatched(film, watched, duration)
                                    },
                                    refocusTick = playerReturnTick,
                                    contentFocusRequester = contentFocusRequester,
                                    modifier = Modifier.fillMaxSize().focusRequester(contentFocusRequester),
                                )
                                // Le Impostazioni sono gestite sopra, prima dei
                                // rami globali: qui non si compongono mai.
                                DrawerSection.Impostazioni -> Unit
                            }
                        } else {
                            EmptyState(title = "Catalogo vuoto", description = "Il server non ha restituito contenuti. Premi Riprova.", scale = scale)
                        }
                    }
                }

                (logWarning ?: favoritesMessage ?: vpnMessage)?.let { msg ->
                    // Messaggio breve in basso, a vetro medio come i riquadri.
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = scale.dp(24f))
                            .fvpGlassPanel(scale, 8f)
                            .padding(horizontal = scale.dp(16f), vertical = scale.dp(8f)),
                    ) {
                        Text(text = msg, color = FvpColors.TextPrimary)
                    }
                }

                if (showExitConfirm) {
                    val annullaFocus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { annullaFocus.requestFocus() }
                    QuickLockDialog(
                        onDismissRequest = {
                            showExitConfirm = false
                            scope.launch {
                                drawerState.setValue(DrawerValue.Open)
                                drawerFocusHandle.requestFocus()
                            }
                        },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(FvpColors.Background.copy(alpha = 0.8f))
                                .padding(scale.dp(32f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .background(FvpColors.Surface, shape = RoundedCornerShape(scale.dp(12f)))
                                    .padding(scale.dp(20f))
                                    .testTag("exit_dialog"),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(text = "Vuoi uscire da FelixVP?", color = FvpColors.TextPrimary, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(12f)), modifier = Modifier.padding(top = scale.dp(16f))) {
                                    FvpSecondaryButton(
                                        text = "Annulla",
                                        onClick = {
                                            showExitConfirm = false
                                            scope.launch {
                                                drawerState.setValue(DrawerValue.Open)
                                                drawerFocusHandle.requestFocus()
                                            }
                                        },
                                        scale = scale,
                                        modifier = Modifier.focusRequester(annullaFocus).testTag("exit_annulla")
                                    )
                                    FvpPrimaryButton(
                                        text = "Esci",
                                        onClick = {
                                            showExitConfirm = false
                                            (context as? Activity)?.finish()
                                        },
                                        scale = scale,
                                        modifier = Modifier.testTag("exit_esci")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    playerSession?.let { session ->
        PlayerScreen(
            container = container,
            session = session,
            scale = scale,
            onExit = { info ->
                playerSession = null
                playerReturnTick += 1
                when (playerReturnTarget(session.source)) {
                    PlayerReturnTarget.GUIDE -> {
                        guideReturnChannelId = info.lastLiveChannelId
                        guideReturnTick += 1
                        selectedTab = DrawerSection.GuidaTv
                    }
                    PlayerReturnTarget.LIVE -> {
                        returnLiveChannelId = info.lastLiveChannelId
                        liveCategoryEntry = null
                        restoreCategoryFavoriteId = null
                        selectedTab = DrawerSection.Live
                    }
                    PlayerReturnTarget.MY_CHANNELS -> {
                        info.lastLiveChannelId?.let {
                            myChannelFocusId = it
                            myChannelFocusTick += 1
                        }
                    }
                    PlayerReturnTarget.ARCHIVE -> returnArchiveVideo = info.lastArchiveVideo
                    PlayerReturnTarget.NONE -> returnEpisodeId = info.lastEpisodeId
                }
            },
        )
    }

    // Pressione lunga su un canale (Live, Cerca, player): aggiunta se il canale
    // non è in "I miei canali", menu di modifica se è già presente.
    myChannelEdit?.let { channel ->
        MyChannelDialog(
            channel = channel,
            channels = visibleMyChannels,
            scale = scale,
            onInsertAt = { position -> confirmMyChannelPosition(channel, position) },
            onMoveUp = { moveMyChannel(channel, up = true) },
            onMoveDown = { moveMyChannel(channel, up = false) },
            onRemove = { removeMyChannel(channel) },
            onAddChannels = {
                closeMyChannelDialog(null)
                openMyChannelPicker(MyChannelPickerMode.Add)
            },
            onRemoveChannels = {
                closeMyChannelDialog(null)
                openMyChannelPicker(MyChannelPickerMode.Remove)
            },
            // Indietro chiude e riporta il focus sul canale modificato.
            onDismiss = { closeMyChannelDialog(channel) },
        )
    }

    // Pressione lunga sulla scheda "I miei canali": due voci, e con la lista
    // vuota solo l'aggiunta (non c'è niente da togliere).
    if (myChannelsTabMenu) {
        MyChannelsTabMenuDialog(
            scale = scale,
            canRemove = visibleMyChannels.isNotEmpty(),
            onAddChannels = { openMyChannelPicker(MyChannelPickerMode.Add) },
            onRemoveChannels = { openMyChannelPicker(MyChannelPickerMode.Remove) },
            onDismiss = { myChannelsTabMenu = false },
        )
    }

    // Pagina di scelta multipla dentro una finestra a schermo intero: come le
    // altre finestre dell'app, così alla chiusura il focus torna da solo sulla
    // scheda "I miei canali" e Indietro non ha casi particolari.
    myChannelPicker?.let { mode ->
        val adding = mode == MyChannelPickerMode.Add
        val catalogNow = visibleCatalog
        // Raggruppamento memorizzato: senza, l'elenco sarebbe un oggetto nuovo a
        // ogni ricomposizione e il focus tornerebbe sulla prima categoria.
        val groups = remember(adding, catalogNow, visibleMyChannels) {
            if (adding) {
                // In aggiunta i canali già presenti restano visibili in fondo
                // alla categoria, in grigio con il simbolo della TV: non si
                // possono scegliere (il numero sul tasto conta solo quelli che
                // entrano davvero), ma si vede subito cosa è già dentro.
                myChannelPickerGroups(
                    categories = catalogNow?.liveCategories.orEmpty(),
                    streams = catalogNow?.liveStreams.orEmpty(),
                    mine = visibleMyChannelIds,
                )
            } else {
                myChannelRemovalGroups(
                    channels = visibleMyChannels,
                    categories = catalogNow?.liveCategories.orEmpty(),
                    streams = catalogNow?.liveStreams.orEmpty(),
                )
            }
        }
        val allIds = groups.flatMap { it.streamIds }
        QuickLockDialog(
            onDismissRequest = { closeMyChannelPicker() },
            // La pagina ha due livelli: Indietro deve prima uscire dalla
            // categoria, e il gesto lo gestisce la pagina. Con il valore
            // predefinito la finestra chiuderebbe tutto al primo Indietro.
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = false,
            ),
        ) {
            BackHandler { closeMyChannelPicker() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(FvpColors.Background)
                    .padding(scale.dp(32f))
                    .testTag("my_channel_picker_screen"),
            ) {
                MyChannelPickerPage(
                    adding = adding,
                    groups = groups,
                    checkedIds = myChannelPickerSelection,
                    scale = scale,
                    onToggleStream = { streamId ->
                        myChannelPickerSelection =
                            MyChannelSelection.toggle(myChannelPickerSelection, streamId)
                    },
                    onToggleGroup = { group ->
                        myChannelPickerSelection =
                            MyChannelSelection.toggleAll(myChannelPickerSelection, group.streamIds)
                    },
                    onToggleAll = {
                        myChannelPickerSelection =
                            MyChannelSelection.toggleEvery(myChannelPickerSelection, allIds)
                    },
                    onConfirm = { myChannelPickerConfirm = true },
                    onBack = { closeMyChannelPicker() },
                )
            }
        }
    }

    // Conferma della selezione: una sola finestra, sopra la pagina di scelta.
    if (myChannelPickerConfirm && myChannelPickerSelection.isNotEmpty()) {
        MyChannelBulkConfirmDialog(
            count = myChannelPickerSelection.size,
            adding = myChannelPicker == MyChannelPickerMode.Add,
            scale = scale,
            onYes = { confirmMyChannelPicker() },
            onNo = { myChannelPickerConfirm = false },
        )
    }

    // Primo caricamento del catalogo: attesa a schermo intero con lo stesso
    // sfondo dell'avvio, sopra il menu laterale. Mai sopra le Impostazioni e la
    // Guida TV: lì si può lavorare anche mentre il catalogo arriva.
    if (tabAcceptsGlobalContentState(selectedTab) && catalogState.isLoading && catalogState.catalog == null) {
        BrandBackdrop(scale = scale) {
            LoadingState(message = "Caricamento catalogo in corso…", scale = scale)
        }
    }
    }
    if (showShortcutCatalogDialog) {
        QuickLockDialog(
            onDismissRequest = { showShortcutCatalogDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            BackHandler { showShortcutCatalogDialog = false }
            CatalogRefreshDialogContent(
                catalogSections = catalogState.refreshSections,
                catalogRefreshing = catalogState.isRefreshing || catalogState.isLoading,
                scale = scale,
                onDismiss = { showShortcutCatalogDialog = false },
            )
        }
    }

}

package it.felixvision.tv.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.felixvision.tv.AppContainer
import it.felixvision.tv.BuildConfig
import it.felixvision.tv.core.AppLog
import it.felixvision.tv.data.backup.BackupRelayApi
import it.felixvision.tv.data.backup.BackupRepository
import it.felixvision.tv.data.pairing.ApiResult
import it.felixvision.tv.data.pairing.PairingCoordinator
import it.felixvision.tv.data.pairing.PairingPanelState
import it.felixvision.tv.data.pairing.PairingStep
import it.felixvision.tv.data.pairing.RemoteCredentials
import it.felixvision.tv.data.playback.LiveStreamFormat
import it.felixvision.tv.data.protection.ProtectedContentStore
import it.felixvision.tv.data.protection.ProtectedPageAccess
import it.felixvision.tv.data.protection.ProtectedSession
import it.felixvision.tv.data.log.IssueEntry
import it.felixvision.tv.data.log.IssueLog
import it.felixvision.tv.data.sources.M3uErrorRow
import it.felixvision.tv.data.sources.RemovalAction
import it.felixvision.tv.data.sources.RemovalReverification
import it.felixvision.tv.data.sources.Source
import it.felixvision.tv.data.sources.Sources
import it.felixvision.tv.data.sources.SourceType
import it.felixvision.tv.data.store.CredentialStore
import it.felixvision.tv.core.Clock
import it.felixvision.tv.data.store.StoredCredentials
import it.felixvision.tv.data.store.serverLabel
import it.felixvision.tv.data.update.ApkDownloadResult
import it.felixvision.tv.data.update.DOWNLOAD_ERROR_MESSAGE
import it.felixvision.tv.data.update.DOWNLOAD_SIZE_MISMATCH_MESSAGE
import it.felixvision.tv.data.update.INSTALL_CANCELLED_MESSAGE
import it.felixvision.tv.data.images.CacheCleanup
import it.felixvision.tv.data.update.InstallEvent
import it.felixvision.tv.data.update.ReleaseInfo
import it.felixvision.tv.data.update.UNKNOWN_SOURCES_INSTRUCTIONS
import it.felixvision.tv.data.update.UpdateCheckState
import it.felixvision.tv.data.update.UpdateChecker
import it.felixvision.tv.data.update.UpdateClient
import it.felixvision.tv.data.update.UpdateInstaller
import it.felixvision.tv.data.update.apkFileForVersion
import it.felixvision.tv.data.m3u.M3uNoveltyAction
import it.felixvision.tv.data.m3u.M3uNoveltyNotice
import it.felixvision.tv.data.xtream.LoginResult
import it.felixvision.tv.data.xtream.ServerAddress
import it.felixvision.tv.data.xtream.ServerInput
import it.felixvision.tv.player.PlayerPreferences
import it.felixvision.tv.ui.access.statusLabel
import it.felixvision.tv.vpn.VpnController
import it.felixvision.tv.vpn.VpnRelayApi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Stato del controllo e dell'installazione degli aggiornamenti dall'app. */
sealed interface AppUpdateStatus {
    data object Checking : AppUpdateStatus

    data object UpToDate : AppUpdateStatus

    data object CheckFailed : AppUpdateStatus

    data class Available(
        val release: ReleaseInfo,
        val noticeMessage: String? = null,
        val errorMessage: String? = null,
    ) : AppUpdateStatus

    data class Downloading(
        val release: ReleaseInfo,
        val progressPercent: Int,
    ) : AppUpdateStatus

    data class Installing(
        val release: ReleaseInfo,
    ) : AppUpdateStatus
}

/** Riga del riquadro "Contenuti protetti" delle Impostazioni: stato del PIN. */
data class ProtectedSummary(val hasPin: Boolean = false)

/** Testo del riquadro "Contenuti protetti" in Impostazioni. */
fun protectedSettingsLine(summary: ProtectedSummary): String =
    if (summary.hasPin) "PIN impostato" else "PIN non impostato"

/**
 * La spiegazione di una conferma rifiutata **con il suo motivo**.
 *
 * Testo e motivo viaggiano insieme in un valore solo: prima erano due parametri
 * paralleli e il cablaggio ne perdeva uno (il testo arrivava alla pagina, il
 * motivo no: "Riprova" non compariva più). Con un tipo unico non si può mostrare
 * il testo senza avere il motivo che lo ha prodotto.
 */
data class RemovalRefusal(val reason: RemovalAction.Stale.Reason, val text: String)

data class SettingsUiState(
    val username: String = "",
    val serverHost: String = "",
    val serverLabel: String = "Personalizzato",
    val status: String = "",
    val expiresAtEpochSeconds: Long? = null,
    val maxConnections: Int? = null,
    val activeConnections: Int? = null,
    val lastUpdateMillis: Long? = null,
    val lastAccountReadMillis: Long? = null,
    val isReadingAccount: Boolean = false,
    val connectionsWarning: Boolean = false,
    val pairing: PairingPanelState = PairingPanelState(),
    val isRefreshing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val showExitConfirm: Boolean = false,
    val clearUserDataOnExit: Boolean = false,
    val versionName: String = BuildConfig.VERSION_NAME,
    val versionCode: Int = BuildConfig.VERSION_CODE,
    val updateStatus: AppUpdateStatus = AppUpdateStatus.Checking,
    val canInstallPackages: Boolean = false,
    /**
     * Sorgenti dell'elenco (S1 Xtream, S2 Lista M3U) con il loro interruttore
     * "Mostra". La riga M3U non mostra mai l'indirizzo della lista.
     */
    val sources: List<Source> = emptyList(),
    /**
     * Una riga per ogni lista M3U in errore (con la sua etichetta `M<n>`) e per
     * l'indice delle liste. Le altre sorgenti restano disponibili.
     */
    val m3uErrors: List<M3uErrorRow> = emptyList(),
    /**
     * Interruttore generale della riga "Liste M3U": spento, nessuna lista entra
     * nel catalogo. Le scelte fatte lista per lista restano salvate.
     */
    val listsVisible: Boolean = true,
    /**
     * Il Log dei problemi permanenti: righe con data e ora, già filtrate di
     * quelle svuotate. La card mostra quante sono, la pagina le elenca.
     */
    val logEntries: List<IssueEntry> = emptyList(),
    /**
     * Righe del pannello "Storico delle date": una per lista il cui storico è
     * fermo in attesa di una decisione. Vuota quando va tutto bene.
     */
    val noveltyRows: List<M3uNoveltyRow> = emptyList(),
    /** Esito dell'ultima azione sulla verifica, da mostrare per un momento. */
    val noveltyMessage: String? = null,
    /**
     * Sezione **"Liste non più nell'indice"**: la proposta di rimozione da
     * confermare (`null` quando non c'è niente da chiedere). È una conferma
     * distinta da [noveltyRows], che riguarda le voci dentro una lista.
     */
    val removalRow: M3uRemovalRow? = null,
    /** Esito dell'ultima azione sulla rimozione. */
    val removalMessage: String? = null,
    /**
     * Perché l'ultima conferma è stata rifiutata (`null` se non c'è un rifiuto).
     *
     * È il **motivo**, non il testo: la pagina decide se offrire "Riprova"
     * guardando questo, non confrontando la frase mostrata. Confrontare il testo
     * è quello che ha rotto il pulsante: appena la spiegazione ha guadagnato il
     * motivo tecnico fra parentesi, l'uguaglianza con la costante è diventata
     * falsa e "Riprova" non è più comparso.
     */
    val removalRefusal: RemovalRefusal? = null,
    /**
     * Esito di una conferma che **non si è potuta applicare** perché l'indice è
     * cambiato mentre il pannello era aperto: resta a schermo anche quando la
     * proposta viene sostituita, perché è la spiegazione del perché non è
     * successo niente.
     */
    val removalNotice: String? = null,
    /**
     * Nomi delle liste già confermate fuori indice: restano righe della pagina
     * (con interruttore e dati intatti) ma non entrano nel catalogo.
     */
    val removedNames: List<String> = emptyList(),
) {
    val isDownloadingUpdate: Boolean
        get() = updateStatus is AppUpdateStatus.Downloading
}

class SettingsViewModel(
    private val container: AppContainer,
    val server: String,
    val username: String,
    private val password: String,
    private val expiresAtEpochSeconds: Long?,
    private val status: String,
    private val maxConnections: Int?,
    private val activeConnections: Int?,
    private val onCredentialsReplaced: (String, String, String) -> Unit,
    private val onSignOut: () -> Unit,
    val credentialStore: CredentialStore = container.credentialStore,
    private val updateClient: UpdateClient = container.updateClient,
    private val updateInstaller: UpdateInstaller = container.updateInstaller,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val updateChecker: UpdateChecker = container.updateChecker,
) : ViewModel() {

    private val coordinator: PairingCoordinator = container.newPairingCoordinator()
    private var currentServerCode: String? = null
    private val _ui = MutableStateFlow(
        SettingsUiState(
            username = username,
            serverHost = extractHost(server),
            serverLabel = "Personalizzato",
            status = status,
            expiresAtEpochSeconds = expiresAtEpochSeconds,
            maxConnections = maxConnections,
            activeConnections = activeConnections,
            versionName = currentVersionName,
            versionCode = currentVersionCode,
            canInstallPackages = updateInstaller.canRequestPackageInstalls(),
        )
    )
    val ui: StateFlow<SettingsUiState> = _ui.asStateFlow()

    /**
     * Dimensione dell'interfaccia scelta. Vive nello store dell'app (la usa
     * anche FvpApp), così la scelta si vede subito in tutte le schermate.
     */
    val interfaceSize: StateFlow<InterfaceSize> = container.interfaceSizeStore.size

    /**
     * Archivio PIN + elenchi nascosti e stato di sessione usati dalla pagina
     * "Contenuti protetti"; la password del provider serve al recupero PIN.
     */
    val protectedContentStore: ProtectedContentStore get() = container.protectedContentStore
    val protectedSession: ProtectedSession get() = container.protectedSession
    val protectedPageAccess: ProtectedPageAccess get() = container.protectedPageAccess
    val clock: Clock get() = container.clock

    /**
     * VPN di FelixVP per il riquadro e la pagina di configurazione. Getter:
     * costruire il ViewModel non crea il controller.
     */
    val vpnController: VpnController get() = container.vpnController
    val vpnRelayClient: VpnRelayApi get() = container.vpnRelayClient

    /**
     * Backup e ripristino: relay del trasferimento, raccolta/cifratura/
     * applicazione e archivi coinvolti. Getter: costruire il ViewModel non li
     * crea.
     */
    val backupRelayClient: BackupRelayApi get() = container.backupRelayClient
    val backupRepository: BackupRepository get() = container.backupRepository

    /**
     * Archivio WebDAV: elenco degli archivi (cifrato) e client di sola lettura
     * per "Prova connessione". Getter: costruire il ViewModel non li crea.
     */
    val archiveRepository: it.felixvision.tv.data.archive.ArchiveRepository
        get() = container.archiveRepository
    val davReader: it.felixvision.tv.data.archive.DavReader get() = container.davReader

    /**
     * Preferenze del player (durata dello zapping): la pagina "Player" le legge
     * e le scrive. Getter: costruire il ViewModel non le crea.
     */
    val playerPreferences: PlayerPreferences get() = container.playerPreferences

    /**
     * Durata dello zapping salvata, osservata dalla schermata: la riga di stato
     * della card Player si aggiorna appena il valore cambia nella pagina, senza
     * rileggere l'archivio durante la composizione. La prima lettura è fatta
     * qui sul thread del ViewModel, non in composizione.
     */
    private val _zappingSeconds = MutableStateFlow(playerPreferences.zappingSeconds)
    val zappingSeconds: StateFlow<Int> = _zappingSeconds.asStateFlow()

    /** Salva la durata dello zapping scelta e la pubblica subito. */
    fun onZappingSecondsSelected(seconds: Int) {
        playerPreferences.zappingSeconds = seconds
        _zappingSeconds.value = playerPreferences.zappingSeconds
    }

    /**
     * Formato del flusso Live salvato (Automatico, TS o HLS). Il player lo
     * legge quando costruisce una sessione nuova: il canale già aperto resta
     * com'è finché non lo si riapre.
     */
    private val _liveStreamFormat = MutableStateFlow(playerPreferences.liveStreamFormat)
    val liveStreamFormat: StateFlow<LiveStreamFormat> = _liveStreamFormat.asStateFlow()

    /** Salva il formato Live scelto e lo pubblica subito. */
    fun onLiveStreamFormatSelected(format: LiveStreamFormat) {
        playerPreferences.liveStreamFormat = format
        _liveStreamFormat.value = playerPreferences.liveStreamFormat
    }

    /** Riepilogo per la riga del riquadro "Contenuti protetti". */
    private val _protectedSummary = MutableStateFlow(ProtectedSummary())
    val protectedSummary: StateFlow<ProtectedSummary> = _protectedSummary.asStateFlow()

    /** Rilegge l'archivio protected e aggiorna la riga del riquadro. */
    fun refreshProtectedSummary() {
        viewModelScope.launch {
            val data = runCatching { container.protectedContentStore.get(server, username) }.getOrNull()
                ?: return@launch
            _protectedSummary.value = ProtectedSummary(
                hasPin = data.hasPin,
            )
        }
    }

    private var pairingJob: Job? = null
    private var pairingVisible = false
    private var accountReadJob: Job? = null
    private var serverLabelJob: Job? = null
    private var downloadJob: Job? = null
    private var activeRelease: ReleaseInfo? = null
    private var awaitingInstallPermission = false
    private var lastInstallNotificationId: Long =
        updateInstaller.notifications.value?.id ?: 0L

    init {
        viewModelScope.launch {
            coordinator.state.collect { panel -> _ui.update { it.copy(pairing = panel) } }
        }
        viewModelScope.launch {
            updateInstaller.notifications.collect { notification ->
                if (notification == null || notification.id <= lastInstallNotificationId) {
                    return@collect
                }
                lastInstallNotificationId = notification.id
                handleInstallEvent(notification.event)
            }
        }
        // Elenco delle sorgenti: si rilegge a ogni modifica dell'interruttore.
        viewModelScope.launch {
            container.sourceRepository.revision.collect { refreshSources() }
        }
        viewModelScope.launch {
            // Una riga per ogni lista in errore (con la sua etichetta), più
            // quella dell'indice: mai l'indirizzo.
            container.m3uSourceService.errors.collect { refreshM3uErrors() }
        }
        viewModelScope.launch {
            container.m3uSourceService.indexError.collect { refreshM3uErrors() }
        }
        // Proposta di rimozione: il Log la vede subito perché passa dalle righe
        // d'errore, la pagina no. Senza questo, una proposta nata mentre le
        // Impostazioni erano già aperte non comparirebbe in "Liste M3U" finché
        // non cambia qualcos'altro (un interruttore, uno spostamento).
        viewModelScope.launch {
            container.m3uSourceService.pendingRemoval.collect { refreshRemovalRow() }
        }
        // Log dei problemi permanenti: la card e la pagina lo leggono da qui.
        viewModelScope.launch {
            container.issueLogStore.entries.collect { entries ->
                _ui.update { it.copy(logEntries = IssueLog.visible(entries)) }
            }
        }
        refreshServerLabel()
        refreshProtectedSummary()
        // L'archivio dei contenuti protetti notifica ogni scrittura con la sua
        // revisione: il riquadro in Impostazioni si aggiorna da solo.
        viewModelScope.launch {
            container.protectedContentStore.revision.collect { refreshProtectedSummary() }
        }
        // Carica last update da cache catalogo
        viewModelScope.launch {
            val last = container.catalogCache.lastUpdateMillis(server, username)
            _ui.update { it.copy(lastUpdateMillis = last) }
        }
        // Stato condiviso degli aggiornamenti: la stessa fonte usata dal menu,
        // così Impostazioni non ripete una richiesta già in corso.
        viewModelScope.launch {
            combine(updateChecker.state, updateChecker.isChecking) { shared, checking ->
                shared to checking
            }.collect { (shared, checking) ->
                applySharedUpdateState(shared = shared, checking = checking)
            }
        }
    }

    /**
     * Riporta nello stato della schermata l'esito del controllo condiviso.
     * Scaricamento e installazione restano locali: lo stato condiviso descrive
     * solo il controllo, e i messaggi locali (permesso, errori di installazione)
     * sono conservati finché la release non cambia.
     */
    private fun applySharedUpdateState(
        shared: UpdateCheckState,
        checking: Boolean,
    ) {
        val local = _ui.value.updateStatus
        val busy = local is AppUpdateStatus.Downloading || local is AppUpdateStatus.Installing
        if (!busy) {
            activeRelease = (shared as? UpdateCheckState.Available)?.release
        }
        _ui.update { current ->
            val currentStatus = current.updateStatus
            if (currentStatus is AppUpdateStatus.Downloading ||
                currentStatus is AppUpdateStatus.Installing
            ) {
                return@update current
            }
            val mapped: AppUpdateStatus = when {
                checking -> AppUpdateStatus.Checking

                shared is UpdateCheckState.Available -> {
                    val previous = currentStatus as? AppUpdateStatus.Available
                    val sameRelease = previous?.release == shared.release
                    AppUpdateStatus.Available(
                        release = shared.release,
                        noticeMessage = previous?.takeIf { sameRelease }?.noticeMessage,
                        errorMessage = previous?.takeIf { sameRelease }?.errorMessage,
                    )
                }

                shared is UpdateCheckState.UpToDate -> AppUpdateStatus.UpToDate

                shared is UpdateCheckState.Failed -> AppUpdateStatus.CheckFailed

                // Nessun controllo ancora eseguito: resta lo stato corrente.
                else -> currentStatus
            }
            if (mapped == currentStatus) current else current.copy(updateStatus = mapped)
        }
    }

    /** Applica e salva la dimensione dell'interfaccia scelta nel riquadro Aspetto. */
    fun onInterfaceSizeSelected(size: InterfaceSize) {
        container.interfaceSizeStore.set(size)
    }

    /**
     * Dopo una modifica agli archivi: le sorgenti rileggono l'elenco (la riga
     * dell'archivio in Account e la voce di menu) senza ricreare i ViewModel.
     */
    fun notifySourcesChanged() {
        container.sourceRepository.notifyChanged()
    }

    fun onSettingsVisible() {
        refreshServerLabel()
        refreshProtectedSummary()
        refreshAccountInfo()
        viewModelScope.launch {
            // All'apertura delle Impostazioni la proposta può essere cambiata
            // mentre la schermata era chiusa: si rilegge dallo store e il Log si
            // riallinea di conseguenza.
            runCatching { container.m3uSourceService.loadPendingRemoval() }
            refreshSources()
            runCatching { container.m3uIssueCollector.refresh() }
        }
        recheckInstallPermission()
        checkForUpdates()
        if (pairingVisible) return
        pairingVisible = true
        startPairingLoop()
    }

    /**
     * Al ritorno nelle Impostazioni (es. dalla schermata di sistema per
     * autorizzare l'installazione di app sconosciute) ricontrolla il permesso
     * senza avviare scaricamenti automatici.
     */
    fun onSettingsResumed() {
        recheckInstallPermission()
    }

    fun recheckInstallPermission() {
        val allowed = updateInstaller.canRequestPackageInstalls()
        val waiting = awaitingInstallPermission
        if (allowed) {
            awaitingInstallPermission = false
        }
        _ui.update { state ->
            val updatedStatus = when (val current = state.updateStatus) {
                is AppUpdateStatus.Available -> {
                    if (allowed && current.noticeMessage == UNKNOWN_SOURCES_INSTRUCTIONS) {
                        current.copy(noticeMessage = null)
                    } else if (!allowed && waiting && current.noticeMessage == null) {
                        current.copy(noticeMessage = UNKNOWN_SOURCES_INSTRUCTIONS)
                    } else {
                        current
                    }
                }
                else -> current
            }
            state.copy(
                canInstallPackages = allowed,
                updateStatus = updatedStatus,
            )
        }
    }

    /**
     * Chiede un controllo aggiornamenti all'apertura delle Impostazioni, come
     * prima. Il controllo vero e proprio (richiesta a GitHub e confronto
     * semantico con la versione installata) sta in [UpdateChecker], condiviso
     * con il menu: se una richiesta è già in corso non ne parte una seconda.
     */
    fun checkForUpdates() {
        val current = _ui.value.updateStatus
        if (current is AppUpdateStatus.Downloading || current is AppUpdateStatus.Installing) {
            return
        }
        updateChecker.checkNow()
    }

    /**
     * Conferma esplicita dell'utente sul pulsante "Aggiorna": verifica il
     * permesso di installazione pacchetti e, se concesso, avvia scaricamento e
     * sessione di installazione.
     */
    fun onUpdateClicked() {
        val available = _ui.value.updateStatus as? AppUpdateStatus.Available ?: return
        val release = available.release
        activeRelease = release

        val allowed = updateInstaller.canRequestPackageInstalls()
        _ui.update { it.copy(canInstallPackages = allowed) }
        if (!allowed) {
            awaitingInstallPermission = true
            val opened = updateInstaller.openUnknownSourcesSettings()
            if (!opened) {
                _ui.update {
                    it.copy(
                        updateStatus = AppUpdateStatus.Available(
                            release = release,
                            noticeMessage = UNKNOWN_SOURCES_INSTRUCTIONS,
                        ),
                    )
                }
            }
            return
        }

        awaitingInstallPermission = false
        startApkDownloadAndInstall(release)
    }

    /** Annulla lo scaricamento in corso (tasto Indietro) e cancella il file parziale. */
    fun cancelUpdateDownload() {
        val downloading = _ui.value.updateStatus as? AppUpdateStatus.Downloading
        val release = downloading?.release ?: activeRelease
        downloadJob?.cancel()
        downloadJob = null
        updateInstaller.cleanupDownloadedFiles()
        if (release != null) {
            _ui.update {
                it.copy(updateStatus = AppUpdateStatus.Available(release = release))
            }
        }
    }

    /**
     * APK di un aggiornamento scaricato o in installazione: "Svuota cache"
     * non deve cancellarlo, altrimenti l'installazione fallisce.
     */
    fun activeUpdateApk(): File? {
        val version = when (val status = _ui.value.updateStatus) {
            is AppUpdateStatus.Downloading -> status.release.version
            is AppUpdateStatus.Installing -> status.release.version
            else -> null
        } ?: return null
        return apkFileForVersion(updateInstaller.updatesDir, version)
    }

    /**
     * Byte occupati dalle cache svuotabili: immagini su disco di Coil
     * (`cacheDir/fvp_images`), cache in memoria dell'`ImageLoader` e file di
     * `cacheDir/updates` tranne l'APK di un aggiornamento in corso.
     *
     * Il catalogo salvato in `filesDir` non è contato e non si tocca; la cache
     * separata della Guida EPG è inclusa e viene rimossa.
     */
    suspend fun cacheOccupiedBytes(): Long = withContext(Dispatchers.IO) {
        CacheCleanup.occupiedBytes(
            imagesDir = container.imageCacheDir,
            updatesDir = updateInstaller.updatesDir,
            memoryCacheBytes = memoryCacheBytes(),
            protectedApk = activeUpdateApk(),
        ) + container.catalogCache.guideCacheBytes()
    }

    /**
     * Svuota le cache e restituisce i byte liberati, cache in memoria compresa.
     * Prima passa da Coil, così il suo indice resta coerente, poi cancella i
     * file rimasti nelle due cartelle.
     */
    suspend fun clearCaches(): Long = withContext(Dispatchers.IO) {
        val memoryBytes = memoryCacheBytes()
        runCatching { container.imageLoader.diskCache?.clear() }
        runCatching { container.imageLoader.memoryCache?.clear() }
        val imageAndUpdateBytes = CacheCleanup.clear(
            imagesDir = container.imageCacheDir,
            updatesDir = updateInstaller.updatesDir,
            memoryCacheBytes = memoryBytes,
            protectedApk = activeUpdateApk(),
        )
        val guideBytes = container.guideEpgRepository.clearCache()
        container.channelEpgClient.clearCache()
        imageAndUpdateBytes + guideBytes
    }

    /** Byte nella cache in memoria di Coil; 0 se non c'è o non è leggibile. */
    private fun memoryCacheBytes(): Long =
        runCatching { container.imageLoader.memoryCache?.size?.toLong() ?: 0L }.getOrDefault(0L)

    private fun startApkDownloadAndInstall(release: ReleaseInfo) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    updateStatus = AppUpdateStatus.Downloading(
                        release = release,
                        progressPercent = 0,
                    ),
                )
            }
            val downloadResult = try {
                updateClient.downloadApk(
                    release = release,
                    updatesDir = updateInstaller.updatesDir,
                    onProgressPercent = { percent ->
                        _ui.update { state ->
                            if (state.updateStatus is AppUpdateStatus.Downloading) {
                                state.copy(
                                    updateStatus = AppUpdateStatus.Downloading(
                                        release = release,
                                        progressPercent = percent.coerceIn(0, 100),
                                    ),
                                )
                            } else {
                                state
                            }
                        }
                    },
                )
            } catch (cancel: CancellationException) {
                updateInstaller.cleanupDownloadedFiles()
                _ui.update {
                    it.copy(updateStatus = AppUpdateStatus.Available(release = release))
                }
                throw cancel
            }

            when (downloadResult) {
                is ApkDownloadResult.Success -> {
                    _ui.update {
                        it.copy(updateStatus = AppUpdateStatus.Installing(release = release))
                    }
                    val startError = updateInstaller.installApk(downloadResult.apkFile)
                    if (startError != null) {
                        _ui.update {
                            it.copy(
                                updateStatus = AppUpdateStatus.Available(
                                    release = release,
                                    errorMessage = startError,
                                ),
                            )
                        }
                    }
                }

                ApkDownloadResult.SizeMismatch -> {
                    updateInstaller.cleanupDownloadedFiles()
                    _ui.update {
                        it.copy(
                            updateStatus = AppUpdateStatus.Available(
                                release = release,
                                errorMessage = DOWNLOAD_SIZE_MISMATCH_MESSAGE,
                            ),
                        )
                    }
                }

                ApkDownloadResult.Failure -> {
                    updateInstaller.cleanupDownloadedFiles()
                    _ui.update {
                        it.copy(
                            updateStatus = AppUpdateStatus.Available(
                                release = release,
                                errorMessage = DOWNLOAD_ERROR_MESSAGE,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun handleInstallEvent(event: InstallEvent) {
        val release = when (val current = _ui.value.updateStatus) {
            is AppUpdateStatus.Installing -> current.release
            is AppUpdateStatus.Available -> current.release
            is AppUpdateStatus.Downloading -> current.release
            else -> activeRelease
        } ?: return

        when (event) {
            InstallEvent.Succeeded -> {
                updateInstaller.cleanupDownloadedFiles()
                _ui.update { it.copy(updateStatus = AppUpdateStatus.UpToDate) }
            }

            InstallEvent.CancelledByUser -> {
                updateInstaller.cleanupDownloadedFiles()
                _ui.update {
                    it.copy(
                        updateStatus = AppUpdateStatus.Available(
                            release = release,
                            noticeMessage = INSTALL_CANCELLED_MESSAGE,
                        ),
                    )
                }
            }

            is InstallEvent.Failed -> {
                updateInstaller.cleanupDownloadedFiles()
                _ui.update {
                    it.copy(
                        updateStatus = AppUpdateStatus.Available(
                            release = release,
                            errorMessage = event.message,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Rilegge le credenziali salvate e aggiorna l'etichetta del server ("001" o
     * "Personalizzato"). Viene chiamata all'inizializzazione e a ogni apertura
     * delle Impostazioni.
     */
    /** Rilegge l'elenco delle sorgenti per il riquadro "Sorgenti". */
    /** Ricalcola le righe d'errore delle liste (etichette comprese) e il Log. */
    private suspend fun refreshM3uErrors() {
        val sources = runCatching { container.sourceRepository.sources() }.getOrDefault(emptyList())
        val rows = container.m3uSourceService.errorRows(sources)
        _ui.update { it.copy(m3uErrors = rows) }
        runCatching { container.m3uIssueCollector.refresh() }
    }

    /** "Svuota log": i problemi in corso non tornano finché non rientrano. */
    fun onClearLog() {
        container.issueLogStore.clear()
    }

    private suspend fun refreshSources() {
        val sources = runCatching { container.sourceRepository.sources() }.getOrDefault(emptyList())
        val errors = container.m3uSourceService.errorRows(sources)
        val listsVisible = container.sourceRepository.listsVisible()
        _ui.update { it.copy(sources = sources, m3uErrors = errors, listsVisible = listsVisible) }
        refreshNoveltyRows()
        refreshRemovalRow()
    }

    /**
     * Rilegge lo stato dello storico di ogni lista e riempie il pannello.
     * Volutamente passivo: legge la copia in memoria o su disco, non scarica.
     */
    /**
     * Legge la proposta di rimozione dal servizio (copia su disco compresa) e la
     * trasforma nella riga del pannello. Volutamente passiva: non scarica.
     */
    private suspend fun refreshRemovalRow() {
        val pending = runCatching { container.m3uSourceService.pendingRemoval.value }.getOrNull()
        val names = runCatching { container.m3uSourceService.pendingRemovalNames() }
            .getOrDefault(emptyList())
        val removed = runCatching {
            // Solo il nome: la posizione (`M2`) è quella delle liste **in elenco**
            // e si ricompatta quando una lista esce, quindi mostrarla qui darebbe
            // due righe con lo stesso numero. Il nome del file basta a riconoscere
            // la lista, e l'indirizzo non si mostra mai.
            val urls = container.m3uSourceService.removedListUrls().toSet()
            val stored = container.sourceRepository.storedM3uSources()
            val names = Sources.displayNames(stored)
            stored
                .filter { it.m3uUrl != null && it.m3uUrl in urls }
                .map { source -> names[source.id] ?: Sources.fileNameOf(source.m3uUrl) }
        }.getOrDefault(emptyList())
        val row = pending?.let { proposal ->
            M3uRemovalPanel.row(
                titles = names,
                count = proposal.removed.size,
                proposedAt = proposal.proposedAtMillis.takeIf { it > 0L }
                    ?.let { millis -> formatMoment(millis) }
                    .orEmpty(),
                fingerprint = proposal.fingerprint,
                suspect = proposal.suspect,
                unverified = proposal.unverified,
            )
        }
        _ui.update { current ->
            // Stessa proposta di prima? Allora è una semplice rilettura e non si
            // tocca la UI (evita di ricomporre la pagina a ogni emissione).
            if (current.removalRow == row && current.removedNames == removed) {
                return@update current
            }
            current.copy(removalRow = row, removedNames = removed)
        }
    }

    /** Data e ora locali di un istante, per datare la verifica. */
    private fun formatMoment(millis: Long): String =
        java.time.Instant.ofEpochMilli(millis)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"))

    /** Conferma la rimozione **esaminata**: vale solo per quell'impronta. */
    fun confirmRemoval(fingerprint: String) {
        viewModelScope.launch {
            // La conferma rilegge l'indice prima di applicare: se non ci riesce
            // (o se è cambiato) non toglie niente e conserva la proposta. La
            // spiegazione mostrata dipende dal motivo, non da un "non si sa".
            val action = runCatching {
                container.m3uSourceService.confirmRemoval(fingerprint)
            }.getOrElse {
                AppLog.warn("Rimozione: la conferma non è finita", it)
                RemovalAction.Unavailable(it.message.orEmpty())
            }
            // Una riga per ogni conferma: esito e motivo tecnico della rilettura.
            // Sull'apparecchio il Log non diceva niente delle liste M3U, quindi
            // una rilettura fallita non lasciava traccia (e "Lista non
            // raggiungibile" non si poteva distinguere da un indice raggiunto e
            // troppo corto).
            AppLog.info(
                "Rimozione: ${removalActionText(action)}" +
                    (container.m3uSourceService.lastRecheckProblem?.let { " — $it" } ?: "") +
                    " — indice: " + container.m3uSourceService.entriesForLog(),
            )
            if (action is RemovalAction.Applied) {
                container.sourceRepository.notifyChanged()
            }
            // Come sopra: lo stato si rilegge prima di scrivere il messaggio.
            refreshSources()
            _ui.update {
                it.copy(
                    // Con un rifiuto la spiegazione la porta già `removalRefusal`:
                    // scriverla anche qui lasciava a schermo **due** frasi quasi
                    // uguali, una con il motivo tecnico e una senza.
                    removalMessage = if (action is RemovalAction.Stale) null
                    else removalActionText(action),
                    // Se la conferma è stata rifiutata, la spiegazione resta
                    // visibile anche se la proposta a schermo nel frattempo cambia.
                    removalNotice = if (action is RemovalAction.Stale) {
                        staleTextWithReason(action.reason)
                    } else {
                        null
                    },
                    removalRefusal = (action as? RemovalAction.Stale)?.let {
                        RemovalRefusal(it.reason, staleTextWithReason(it.reason))
                    },
                )
            }
            runCatching { container.m3uIssueCollector.refresh() }
        }
    }

    /**
     * "Riprova" dopo una conferma rifiutata perché l'indice non era leggibile:
     * rilegge l'indice e applica la proposta se è ancora valida. Niente catalogo
     * aggiornato, niente seconda verifica: una sola lettura.
     */
    fun retryRemoval() {
        viewModelScope.launch {
            val outcome = runCatching {
                container.m3uSourceService.reverifyRemoval()
            }.getOrElse {
                RemovalReverification.Unavailable(it.message.orEmpty())
            }
            // Il "riprova" **non** toglie niente dal catalogo: rinnova solo la
            // verifica. La rimozione resta dietro a un nuovo OK esplicito.
            refreshSources()
            _ui.update {
                it.copy(
                    removalMessage = if (outcome is RemovalReverification.Refused) null
                    else reverifyText(outcome),
                    removalNotice = when (outcome) {
                        is RemovalReverification.Refused -> staleText(outcome.reason)
                        else -> null
                    },
                    removalRefusal = (outcome as? RemovalReverification.Refused)?.let {
                        RemovalRefusal(it.reason, staleText(it.reason))
                    },
                )
            }
            runCatching { container.m3uIssueCollector.refresh() }
        }
    }

    private fun reverifyText(outcome: RemovalReverification): String = when (outcome) {
        is RemovalReverification.Verified -> M3uRemovalPanel.REVERIFIED
        is RemovalReverification.Refused -> staleText(outcome.reason)
        RemovalReverification.NothingPending -> "Non c'è più niente da confermare."
        is RemovalReverification.Unavailable ->
            if (outcome.reason.isBlank()) "Azione non disponibile adesso."
            else "Azione non disponibile: ${outcome.reason}."
    }

    /** Annulla la verifica: niente cambia, le liste restano attive. */
    fun dismissRemoval() {
        viewModelScope.launch {
            runCatching { container.m3uSourceService.dismissRemoval() }
            // Prima si rilegge lo stato (la proposta non c'è più), poi si scrive
            // l'esito: al contrario il riquadro sparirebbe portandosi via il
            // messaggio appena messo.
            refreshSources()
            _ui.update {
                it.copy(
                    removalMessage = M3uRemovalPanel.DISMISS_DONE,
                    removalNotice = null,
                    removalRefusal = null,
                )
            }
            runCatching { container.m3uIssueCollector.refresh() }
        }
    }

    private fun removalActionText(action: RemovalAction): String = when (action) {
        is RemovalAction.Applied ->
            if (action.removed == 1) {
                "Fatto: 1 lista esce dal catalogo. Copia, storico, preferiti e scelte restano."
            } else {
                "Fatto: ${action.removed} liste escono dal catalogo. Copia, storico, preferiti e scelte restano."
            }
        is RemovalAction.Stale -> staleText(action.reason)
        RemovalAction.Busy -> "C'è già una verifica in corso: aspetta che finisca."
        RemovalAction.NothingPending -> "Non c'è più niente da confermare."
        is RemovalAction.Unavailable ->
            if (action.reason.isBlank()) "Azione non disponibile adesso."
            else "Azione non disponibile: ${action.reason}."
    }

    /**
     * Come [staleText], ma per un rifiuto dovuto a una rilettura fallita aggiunge
     * il motivo tecnico (rete, risposta incompleta, contenuto, indice troppo
     * grande): senza, l'utente vede un "no" e non sa se riprovare, aspettare o
     * correggere l'indice.
     */
    private fun staleTextWithReason(reason: RemovalAction.Stale.Reason): String {
        val base = staleText(reason)
        if (reason != RemovalAction.Stale.Reason.Unreadable) return base
        val why = container.m3uSourceService.lastRecheckProblem ?: return base
        return "$base ($why)"
    }

    private fun staleText(reason: RemovalAction.Stale.Reason): String = when (reason) {
        // La proposta è rimasta senza verifica: non c'è un contenuto esaminato.
        RemovalAction.Stale.Reason.UnverifiedLapse -> M3uRemovalPanel.NOT_VERIFIED
        // L'indice riletto non è più quello dell'anteprima.
        RemovalAction.Stale.Reason.Changed -> M3uRemovalPanel.STALE
        // Nessuna certezza sul contenuto attuale: non si applica "alla cieca".
        RemovalAction.Stale.Reason.Unreadable -> M3uRemovalPanel.UNREADABLE
        // Una delle liste è tornata: non c'è più niente da rimuovere.
        RemovalAction.Stale.Reason.Returned -> M3uRemovalPanel.RETURNED
        // Qualcosa è cambiato durante la richiesta: conferma annullata.
        RemovalAction.Stale.Reason.Superseded -> M3uRemovalPanel.SUPERSEDED
    }

    private suspend fun refreshNoveltyRows() {
        val sources = runCatching { container.sourceRepository.sources() }.getOrDefault(emptyList())
        val names = Sources.displayNames(sources)
        val rows = Sources.m3uPageOrder(sources).mapNotNull { source ->
            val review = runCatching { container.m3uSourceService.noveltyReview(source) }.getOrNull()
            M3uNoveltyPanel.row(
                sourceId = source.id,
                label = source.label,
                name = names[source.id] ?: Sources.typeName(source.type),
                review = review,
            )
        }
        _ui.update { it.copy(noveltyRows = rows) }
    }

    /** Conferma la lettura esaminata: vale solo per il contenuto con quell'impronta. */
    fun confirmNovelty(sourceId: String, fingerprint: String) {
        val source = _ui.value.sources.firstOrNull { it.id == sourceId } ?: return
        viewModelScope.launch {
            // Si ricontrolla il contenuto: la lista può essere cambiata mentre il
            // pannello era aperto.
            // `forceRefresh = false`: se la copia in memoria non è scaduta arriva
            // quella (il pannello l'ha vista), così una conferma appena proposta
            // non risulta scaduta solo perché il pannello ha riaperto la lista.
            runCatching { container.m3uSourceService.playlist(source) }
            val action = runCatching {
                container.m3uSourceService.confirmNovelty(source, fingerprint)
            }.getOrElse { M3uNoveltyAction.Unavailable(it.message.orEmpty()) }
            _ui.update { it.copy(noveltyMessage = noveltyActionText(action)) }
            refreshNoveltyRows()
        }
    }

    /** Riallinea lo storico dopo la correzione dell'ora, senza riscrivere le date. */
    fun alignNoveltyClock(sourceId: String) {
        val source = _ui.value.sources.firstOrNull { it.id == sourceId } ?: return
        viewModelScope.launch {
            val action = runCatching {
                container.m3uSourceService.alignNoveltyClock(source)
            }.getOrElse { M3uNoveltyAction.Unavailable(it.message.orEmpty()) }
            _ui.update { it.copy(noveltyMessage = noveltyActionText(action)) }
            refreshNoveltyRows()
        }
    }

    /** Riscarica la lista e rifà la verifica: è l'unico modo per cambiare l'impronta. */
    fun recheckNovelty(sourceId: String) {
        val source = _ui.value.sources.firstOrNull { it.id == sourceId } ?: return
        viewModelScope.launch {
            runCatching { container.m3uSourceService.playlist(source, forceRefresh = true) }
            _ui.update { it.copy(noveltyMessage = M3uNoveltyPanel.RECHECK_DONE) }
            refreshNoveltyRows()
        }
    }

    private fun noveltyActionText(action: M3uNoveltyAction): String = when (action) {
        is M3uNoveltyAction.Applied ->
            if (action.entering == 0) {
                "Fatto: lo storico è aggiornato, nessuna voce entra in Novità."
            } else {
                "Fatto: lo storico è aggiornato, ${action.entering} voci entrano in Novità."
            }
        M3uNoveltyAction.Stale -> "La lista è cambiata: la verifica è stata rifatta, riguarda la nuova proposta."
        M3uNoveltyAction.NothingPending -> "Non c'è più niente da confermare."
        M3uNoveltyAction.Full -> "Storico pieno: non è stato scritto niente, nessuna voce rimossa."
        is M3uNoveltyAction.Unavailable ->
            if (action.reason.isBlank()) "Azione non disponibile adesso." else "Azione non disponibile: ${action.reason}."
    }

    /**
     * Interruttore "Mostra" di una sorgente. La scelta è salvata: l'etichetta
     * (S1, S2, S3) non cambia mai. Accendendo la Lista M3U se ne tenta subito il
     * caricamento, così le sue categorie compaiono senza aspettare un riavvio.
     */
    fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            // L'archivio vive nel suo blob cifrato: l'interruttore "Mostra" si
            // scrive lì, e le sorgenti rileggono la riga alla prossima lettura.
            if (_ui.value.sources.firstOrNull { it.id == sourceId }?.type == SourceType.ARCHIVE) {
                container.archiveRepository.setEnabled(sourceId, enabled)
                refreshSources()
                return@launch
            }
            container.sourceRepository.setEnabled(sourceId, enabled)
            if (enabled) {
                val source = _ui.value.sources.firstOrNull { it.id == sourceId }
                if (source?.type == SourceType.M3U) {
                    runCatching { container.m3uSourceService.playlist(source) }
                }
            }
            refreshSources()
        }
    }

    /**
     * Interruttore generale "Mostra" della riga "Liste M3U": non tocca le
     * singole liste, che restano come sono (riaccendendolo tornano).
     */
    fun setM3uListsVisible(visible: Boolean) {
        viewModelScope.launch {
            container.sourceRepository.setM3uListsVisible(visible)
            refreshSources()
        }
    }

    /**
     * "Sposta su" / "Sposta giù" di una lista nella pagina "Liste M3U". La
     * posizione è il numero dell'etichetta; le spente restano in coda.
     */
    fun moveSource(sourceId: String, up: Boolean) {
        viewModelScope.launch {
            container.sourceRepository.moveM3u(sourceId, up)
            refreshSources()
        }
    }

    fun refreshServerLabel() {
        serverLabelJob?.cancel()
        serverLabelJob = viewModelScope.launch {
            val stored = runCatching { credentialStore.load() }.getOrNull()
            val code = if (stored != null && stored.server == server && stored.username == username) {
                stored.serverCode
            } else {
                null
            }
            currentServerCode = code
            _ui.update { it.copy(serverLabel = serverLabel(code)) }
        }
    }

    /**
     * Rilegge le informazioni dell'account dal server a ogni apertura delle
     * impostazioni. In caso di errore restano i valori dell'ultima lettura.
     */
    fun refreshAccountInfo() {
        if (accountReadJob?.isActive == true) return
        accountReadJob = viewModelScope.launch {
            _ui.update { it.copy(isReadingAccount = true) }
            val result = runCatching { container.xtreamClient.login(server, username, password) }.getOrNull()
            val account = when (result) {
                is LoginResult.Success -> result.account
                is LoginResult.AccountExpired -> result.account
                is LoginResult.AccountDisabled -> result.account
                else -> null
            }
            if (account == null) {
                _ui.update { it.copy(isReadingAccount = false) }
                return@launch
            }
            val playing = container.playbackActivity.isActive.value
            _ui.update {
                it.copy(
                    status = statusLabel(account.status),
                    expiresAtEpochSeconds = account.expiresAtEpochSeconds,
                    maxConnections = account.maxConnections,
                    activeConnections = account.activeConnections,
                    lastAccountReadMillis = container.clock.nowMillis(),
                    connectionsWarning = ConnectionsAdvisory.shouldWarn(
                        activeConnections = account.activeConnections,
                        maxConnections = account.maxConnections,
                        devicePlaying = playing,
                    ),
                    isReadingAccount = false,
                )
            }
        }
    }

    fun onSettingsHidden() {
        pairingVisible = false
        pairingJob?.cancel()
        pairingJob = null
        // Il controllo aggiornamenti è condiviso e appartiene all'app: chiudendo
        // le Impostazioni non si annulla una richiesta che serve anche al menu.
        if (_ui.value.isDownloadingUpdate) {
            cancelUpdateDownload()
        }
    }

    fun onRenewCode() {
        coordinator.reset()
        if (pairingVisible) {
            pairingJob?.cancel()
            pairingJob = null
            startPairingLoop()
        }
    }

    private fun startPairingLoop() {
        if (pairingJob?.isActive == true) return
        pairingJob = viewModelScope.launch {
            while (isActive && pairingVisible) {
                val step = try {
                    coordinator.step()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    PairingStep.Wait(PairingCoordinator.RETRY_DELAYS_MILLIS.first())
                }
                when (step) {
                    is PairingStep.Wait -> if (step.delayMillis > 0) delay(step.delayMillis)
                    is PairingStep.Delivered -> handleRemoteCredentials(step.credentials)
                }
            }
        }
    }

    private fun handleRemoteCredentials(credentials: RemoteCredentials) {
        val remoteServer = credentials.server
        val remoteUser = credentials.username
        val remotePass = credentials.password
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshing = true, error = null, message = null) }
            val resolved = resolveServer(remoteServer) ?: run {
                _ui.update { it.copy(isRefreshing = false, error = "Codice server non trovato") }
                coordinator.reset()
                return@launch
            }
            when (val result = container.xtreamClient.login(resolved.server, remoteUser, remotePass)) {
                is LoginResult.Success -> {
                    // Sostituisce credenziali salvate, cancella cache precedente, ricarica e mostra "Configurato da remoto"
                    val oldServer = server
                    val oldUser = username
                    runCatching { container.catalogCache.clear(oldServer, oldUser) }
                    val effectiveServerCode = credentials.serverCode ?: resolved.serverCode
                    runCatching {
                        credentialStore.save(
                            StoredCredentials(
                                server = result.account.server,
                                username = result.account.username,
                                password = remotePass,
                                serverCode = effectiveServerCode,
                            ),
                        )
                    }
                    _ui.update {
                        it.copy(
                            isRefreshing = false,
                            message = "Configurato da remoto",
                            serverLabel = serverLabel(effectiveServerCode),
                        )
                    }
                    onCredentialsReplaced(result.account.server, result.account.username, remotePass)
                    onSettingsHidden()
                }
                else -> {
                    // Mantiene credenziali attuali, mostra errore e resta pronta a nuovo invio
                    val msg = when (result) {
                        LoginResult.InvalidCredentials -> "Utente o password non validi."
                        is LoginResult.AccountExpired -> "Account scaduto."
                        is LoginResult.AccountDisabled -> "Account disattivato."
                        is LoginResult.Unreachable -> "Server non raggiungibile."
                        is LoginResult.ServerError -> "Errore del server (HTTP ${result.httpCode})."
                        LoginResult.InvalidServerAddress -> "Indirizzo non valido."
                        LoginResult.UnexpectedResponse -> "Risposta non riconosciuta."
                        else -> "Verifica fallita."
                    }
                    _ui.update { it.copy(isRefreshing = false, error = msg) }
                    coordinator.reset()
                }
            }
        }
    }

    private suspend fun resolveServer(input: String): ResolvedServer? {
        return when (val parsed = ServerInput.classify(input)) {
            is ServerInput.Address -> ServerAddress.normalize(parsed.raw)?.let { ResolvedServer(it, null) }
            is ServerInput.Code -> when (val result = container.pairingClient.resolveRubrica(parsed.code)) {
                is ApiResult.Ok -> ServerAddress.normalize(result.value)?.let { ResolvedServer(it, parsed.code) }
                else -> null
            }
        }
    }

    private data class ResolvedServer(val server: String, val serverCode: String?)

    fun onExitClicked() {
        _ui.update { it.copy(showExitConfirm = true, clearUserDataOnExit = false) }
    }

    fun onExitCancel() {
        _ui.update { it.copy(showExitConfirm = false, clearUserDataOnExit = false) }
    }

    fun onToggleClearUserDataOnExit() {
        _ui.update { it.copy(clearUserDataOnExit = !it.clearUserDataOnExit) }
    }

    fun onSetClearUserDataOnExit(clearUserData: Boolean) {
        _ui.update { it.copy(clearUserDataOnExit = clearUserData) }
    }

    fun onExitConfirm() {
        val clearUserData = _ui.value.clearUserDataOnExit
        if (_ui.value.isDownloadingUpdate) {
            cancelUpdateDownload()
        }
        viewModelScope.launch {
            runCatching { credentialStore.clear() }
            runCatching { container.catalogCache.clear(server, username) }
            if (clearUserData) {
                runCatching { container.favoritesStore.clearForAccount(server, username) }
                runCatching { container.progressStore.clearForAccount(server, username) }
                runCatching { container.continueWatchingStore.clearForAccount(server, username) }
            }
            _ui.update { it.copy(showExitConfirm = false, clearUserDataOnExit = false) }
            onSignOut()
        }
    }

    override fun onCleared() {
        // Le letture account e il ciclo di abbinamento non devono sopravvivere
        // alla schermata che li ha avviati. Il controllo aggiornamenti resta
        // all'app: lo stato condiviso alimenta anche il pallino del menu.
        serverLabelJob?.cancel()
        serverLabelJob = null
        accountReadJob?.cancel()
        accountReadJob = null
        if (_ui.value.isDownloadingUpdate) {
            downloadJob?.cancel()
            downloadJob = null
            updateInstaller.cleanupDownloadedFiles()
        } else {
            downloadJob?.cancel()
            downloadJob = null
        }
        pairingJob?.cancel()
        pairingJob = null
        pairingVisible = false
        super.onCleared()
    }

    private fun extractHost(server: String): String {
        return try {
            val withoutScheme = server.substringAfter("://", server)
            withoutScheme.substringBefore("/").substringBefore("?").substringBefore("#")
        } catch (_: Exception) { server }
    }
}

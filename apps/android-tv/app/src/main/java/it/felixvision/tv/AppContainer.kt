package it.felixvision.tv

import android.content.Context
import com.wireguard.android.backend.GoBackend
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import it.felixvision.tv.core.Clock
import it.felixvision.tv.core.FvpJson
import it.felixvision.tv.core.HttpClientFactory
import it.felixvision.tv.core.SystemClock
import it.felixvision.tv.data.archive.ArchiveRepository
import it.felixvision.tv.data.archive.ArchiveStore
import it.felixvision.tv.data.archive.DavReader
import it.felixvision.tv.data.archive.EncryptedArchiveStore
import it.felixvision.tv.data.archive.SharedPreferencesArchiveSettings
import it.felixvision.tv.data.archive.WebDavClient
import it.felixvision.tv.data.archive.WebDavReader
import it.felixvision.tv.data.backup.BackupRelayClient
import it.felixvision.tv.data.backup.BackupRepository
import it.felixvision.tv.data.catalog.CatalogCache
import it.felixvision.tv.data.channels.MyChannelsStore
import it.felixvision.tv.data.catalog.CatalogClient
import it.felixvision.tv.data.continuewatching.ContinueWatchingStore
import it.felixvision.tv.data.favorites.FavoritesStore
import it.felixvision.tv.data.epg.ChannelEpgClient
import it.felixvision.tv.data.epg.ChannelScheduleLoader
import it.felixvision.tv.data.epg.GuideEpgRepository
import it.felixvision.tv.data.epg.XmlTvClient
import it.felixvision.tv.data.images.CacheCleanup
import it.felixvision.tv.data.images.FvpImageLoader
import it.felixvision.tv.data.pairing.PairingClient
import it.felixvision.tv.data.pairing.PairingCoordinator
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uNoveltyStore
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.protection.ProtectedContentStore
import it.felixvision.tv.data.protection.ProtectedPageAccess
import it.felixvision.tv.data.protection.ProtectedSession
import it.felixvision.tv.data.playback.ChannelVideoFormatStore
import it.felixvision.tv.data.playback.PlaybackActivityTracker
import it.felixvision.tv.data.progress.ProgressStore
import it.felixvision.tv.data.sources.EncryptedSourceStore
import it.felixvision.tv.data.m3u.M3uDirectListStore
import it.felixvision.tv.data.m3u.M3uIndexCache
import it.felixvision.tv.data.m3u.M3uRemovalStore
import it.felixvision.tv.data.sources.M3uListsVisibility
import it.felixvision.tv.data.log.IssueLogStore
import it.felixvision.tv.data.log.SharedPreferencesIssueLogStore
import it.felixvision.tv.data.sources.M3uIssueCollector
import it.felixvision.tv.data.sources.M3uSourceService
import it.felixvision.tv.data.sources.M3uUrlRegistry
import it.felixvision.tv.data.sources.SharedPreferencesM3uListsVisibility
import it.felixvision.tv.data.sources.SourceRepository
import it.felixvision.tv.data.sources.SourceStore
import it.felixvision.tv.data.sources.Sources
import it.felixvision.tv.data.sources.XtreamCredentialStore
import it.felixvision.tv.data.store.CredentialStore
import it.felixvision.tv.data.store.DataStoreSecurePreferences
import it.felixvision.tv.data.store.KeystoreCredentialCipher
import it.felixvision.tv.data.update.AndroidUpdateInstaller
import it.felixvision.tv.data.update.GithubUpdateClient
import it.felixvision.tv.data.update.UpdateChecker
import it.felixvision.tv.data.update.UpdateClient
import it.felixvision.tv.data.update.UpdateInstaller
import it.felixvision.tv.data.update.isDebugVersion
import it.felixvision.tv.data.volume.VolumeStore
import it.felixvision.tv.data.xtream.XtreamClient
import it.felixvision.tv.player.PlayerPreferences
import it.felixvision.tv.ui.catalog.CategorySortStore
import it.felixvision.tv.ui.settings.InterfaceSizeStore
import it.felixvision.tv.vpn.KeystoreVpnConfigCipher
import it.felixvision.tv.vpn.VpnController
import it.felixvision.tv.vpn.VpnRelayClient
import it.felixvision.tv.vpn.VpnStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Costruzione manuale delle dipendenze: niente framework di dependency
 * injection. Un'unica istanza per processo, creata da [FvpApplication].
 */
class AppContainer(
    private val context: Context,
    credentialStoreOverride: CredentialStore? = null,
    updateClientOverride: UpdateClient? = null,
    updateInstallerOverride: UpdateInstaller? = null,
    playerPreferencesOverride: PlayerPreferences? = null,
) {

    val json = FvpJson
    val clock: Clock = SystemClock

    /** Scope di processo per le scritture che devono sopravvivere alla UI (avanzamento player). */
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Vero mentre questa TV ha una riproduzione aperta. */
    val playbackActivity = PlaybackActivityTracker()

    /** Un solo [OkHttpClient] per tutta l'app (vedi [HttpClientFactory]). */
    val httpClient: OkHttpClient by lazy { HttpClientFactory.create() }

    /** Client dedicato alle immagini: max 4 download simultanee, nessuna retry, cache 200MB via Coil. */
    val imageHttpClient: OkHttpClient by lazy { FvpImageLoader.createImageHttpClient() }

    val imageLoader by lazy { FvpImageLoader.create(context, httpClient = imageHttpClient) }

    /**
     * Cartella della cache su disco delle immagini (`cacheDir/fvp_images`): la
     * pagina Catalogo delle Impostazioni ne mostra lo spazio occupato e la
     * svuota (vedi [CacheCleanup]).
     */
    val imageCacheDir: File get() = CacheCleanup.imageCacheDir(context.cacheDir)

    val xtreamClient: XtreamClient by lazy {
        XtreamClient(http = httpClient, json = json, clock = clock)
    }

    val channelEpgClient: ChannelEpgClient by lazy { ChannelEpgClient(http = httpClient, clock = clock) }

    /** Guida "in onda / a seguire": solo i canali richiesti, al massimo 4 richieste insieme. */
    val channelScheduleLoader: ChannelScheduleLoader by lazy {
        ChannelScheduleLoader(client = channelEpgClient)
    }

    /** XMLTV persistente e fallback seriale per la pagina Guida TV. */
    val guideEpgRepository: GuideEpgRepository by lazy {
        GuideEpgRepository(
            cache = catalogCache,
            xmlTvClient = XmlTvClient(http = httpClient, clock = clock),
            channelEpgClient = channelEpgClient,
            applicationScope = applicationScope,
            clock = clock,
        )
    }

    val catalogClient: CatalogClient by lazy {
        CatalogClient(http = httpClient, json = json)
    }

    val catalogCache: CatalogCache by lazy {
        CatalogCache(context = context, json = json)
    }

    val favoritesStore: FavoritesStore by lazy {
        FavoritesStore(context = context, json = json, clock = clock)
    }

    /** "I miei canali": lista personale numerata, una per server+utente. */
    val myChannelsStore: MyChannelsStore by lazy {
        MyChannelsStore(context = context, json = json, clock = clock)
    }

    val progressStore: ProgressStore by lazy {
        ProgressStore(context = context, json = json, clock = clock)
    }

    /** Contenuti per adulti: PIN (solo hash) ed elenchi nascosti, per server+utente. */
    val protectedContentStore: ProtectedContentStore by lazy {
        ProtectedContentStore(context = context)
    }

    /**
     * Visibilità dei contenuti protetti: solo in memoria, spenta a ogni avvio.
     * In questa fase comanda soltanto la pagina "Contenuti protetti".
     */
    val protectedSession: ProtectedSession by lazy {
        ProtectedSession(clock = clock)
    }

    /**
     * Autorizzazione alla pagina di gestione dei contenuti protetti: accanto a
     * [protectedSession], solo in memoria e falsa a ogni avvio. Concessa dal
     * PIN verificato per la visita corrente, revocata uscendo dalla pagina e
     * dagli stessi eventi (ON_STOP, ACTION_SCREEN_OFF) che ribloccano la
     * sessione. `lock()` dell'interruttore non la revoca.
     */
    val protectedPageAccess: ProtectedPageAccess by lazy {
        ProtectedPageAccess()
    }

    /** Livello del volume del player (0-15), ripristinato a ogni avvio. */
    val volumeStore: VolumeStore by lazy {
        VolumeStore(context = context)
    }

    /**
     * Dimensione dell'interfaccia scelta nelle Impostazioni (predefinita
     * "Compatta"). Letta in modo sincrono all'avvio, così il primo fotogramma
     * ha già la misura giusta.
     */
    val interfaceSizeStore: InterfaceSizeStore by lazy {
        InterfaceSizeStore(context)
    }

    /**
     * Ordinamento scelto per ogni categoria di Film e Serie (`fvp_sort`): dato
     * non sensibile, letto in modo sincrono quando la griglia si compone.
     */
    val categorySortStore: CategorySortStore by lazy {
        CategorySortStore(context)
    }

    /** Formato dello schermo scelto per ogni canale Live, per server+utente. */
    val channelVideoFormatStore: ChannelVideoFormatStore by lazy {
        ChannelVideoFormatStore(context = context)
    }

    /**
     * Preferenze del player TV (`fvp_player`): per ora l'intervallo dello
     * zapping automatico. Pacchetto solo TV, mai `data/` o `core/`.
     */
    val playerPreferences: PlayerPreferences by lazy {
        playerPreferencesOverride ?: PlayerPreferences(context = context)
    }

    /** Archivio "Continua a guardare": una voce per film e una per serie. */
    val continueWatchingStore: ContinueWatchingStore by lazy {
        ContinueWatchingStore(context = context, json = json, clock = clock)
    }

    val pairingClient: PairingClient by lazy {
        PairingClient(
            http = httpClient,
            baseUrl = BuildConfig.PAIRING_RELAY_URL,
            json = json,
            clock = clock,
        )
    }

    /** Trasferimento del file di backup con il telefono, sul canale cifrato del relay. */
    val backupRelayClient: BackupRelayClient by lazy {
        BackupRelayClient(
            http = httpClient,
            baseUrl = BuildConfig.PAIRING_RELAY_URL,
            json = json,
        )
    }

    /** Raccolta, cifratura e applicazione del backup (vedi BackupRepository). */
    val backupRepository: BackupRepository by lazy {
        BackupRepository(
            favorites = favoritesStore,
            myChannels = myChannelsStore,
            progress = progressStore,
            protectedContent = protectedContentStore,
        )
    }

    /** Trasferimento della configurazione VPN dal telefono, sul canale cifrato del relay. */
    val vpnRelayClient: VpnRelayClient by lazy {
        VpnRelayClient(
            http = httpClient,
            baseUrl = BuildConfig.PAIRING_RELAY_URL,
            json = json,
        )
    }

    /**
     * VPN WireGuard di FelixVP: un solo controller per processo, creato al
     * primo uso. Il backend WireGuard (libreria nativa) nasce solo al primo
     * avvio del tunnel, mai alla costruzione.
     */
    val vpnController: VpnController by lazy {
        VpnController(
            context = context,
            store = VpnStore(context = context, cipher = KeystoreVpnConfigCipher()),
            httpClient = httpClient,
            imageHttpClient = imageHttpClient,
            scope = applicationScope,
            clock = clock,
            backendFactory = { GoBackend(context.applicationContext) },
            relayBaseUrl = BuildConfig.PAIRING_RELAY_URL,
        )
    }

    val updateClient: UpdateClient by lazy {
        updateClientOverride ?: GithubUpdateClient(
            http = httpClient,
            json = json,
        )
    }

    val updateInstaller: UpdateInstaller by lazy {
        updateInstallerOverride ?: AndroidUpdateInstaller(context = context)
    }

    /**
     * Controllo unico degli aggiornamenti, a livello di app: un solo flusso di
     * stato osservato sia dal menu laterale sia dalle Impostazioni, così non ci
     * sono richieste duplicate. Vive nello scope di applicazione.
     */
    val updateChecker: UpdateChecker by lazy {
        UpdateChecker(
            client = updateClient,
            currentVersion = BuildConfig.VERSION_NAME,
            scope = applicationScope,
            isDebugBuild = BuildConfig.DEBUG || isDebugVersion(BuildConfig.VERSION_NAME),
            clock = clock,
        )
    }

    /**
     * Elenco delle sorgenti, cifrato come le credenziali. Contiene l'account
     * Xtream (S1, migrato dal vecchio blob singolo) e una sorgente per ogni
     * lista M3U prevista da `FVP_M3U_URL` (S2, S3): più indirizzi separati da
     * virgola. Senza indirizzi le sorgenti M3U non esistono.
     */
    /**
     * Archivio degli archivi WebDAV, **cifrato con lo stesso meccanismo** delle
     * credenziali Xtream: utente e password dentro AES-GCM con la chiave del
     * Keystore, Base64 in DataStore. Nessun campo in chiaro su disco.
     */
    val archiveStore: ArchiveStore by lazy {
        EncryptedArchiveStore(
            preferences = DataStoreSecurePreferences(credentialPreferences),
            cipher = KeystoreCredentialCipher(),
            json = json,
        )
    }

    /** Preferenze non sensibili dell'archivio: ultimo usato e intervallo foto. */
    val archiveSettings by lazy {
        SharedPreferencesArchiveSettings(context = context)
    }

    /** Facciata dell'archivio per la UI: elenco, interruttore, archivio in uso. */
    val archiveRepository: ArchiveRepository by lazy {
        ArchiveRepository(store = archiveStore, settings = archiveSettings)
    }

    /**
     * Client WebDAV **in sola lettura** (PROPFIND e GET): un solo client per
     * tutta l'app, costruito sullo [OkHttpClient] condiviso.
     */
    val webDavClient: WebDavClient by lazy { WebDavClient.withDefaults(httpClient) }

    /** Il client visto come interfaccia a due sole letture. */
    val davReader: DavReader by lazy { WebDavReader(webDavClient) }

    val sourceStore: SourceStore by lazy {
        EncryptedSourceStore(
            preferences = DataStoreSecurePreferences(credentialPreferences),
            cipher = KeystoreCredentialCipher(),
            json = json,
            m3uUrls = { m3uUrlRegistry.playlists() },
            // Le sorgenti mostrano l'archivio fra le altre, con l'interruttore
            // "Mostra": qui passano solo id, etichetta e interruttore, mai le
            // credenziali Basic (che restano nel blob dell'archivio).
            // Lettura senza sospensione, solo per comporre l'elenco delle
            // sorgenti: le credenziali Basic restano nel blob dell'archivio.
            archives = { runCatching { archiveStore.loadBlocking() }.getOrDefault(emptyList()) },
            // Liste la cui uscita dall'indice è confermata: la riga resta in
            // "Non più nell'indice", il catalogo no. Il registro è in memoria e
            // parte vuoto, quindi all'avvio la traccia arriva da qui.
            removedLists = { m3uRemovalStore.confirmedBlocking() },
        )
    }

    /**
     * Interruttore generale della riga "Liste M3U": spegne tutte le liste in una
     * volta senza toccare le scelte fatte lista per lista.
     */
    val m3uListsVisibility: M3uListsVisibility by lazy {
        SharedPreferencesM3uListsVisibility(context = context)
    }

    /** Interruttore "Mostra" delle sorgenti, con la revisione per la UI. */
    val sourceRepository: SourceRepository by lazy {
        SourceRepository(store = sourceStore, listsVisibility = m3uListsVisibility)
    }

    /**
     * L'accesso e le Impostazioni continuano a parlare di un solo account
     * Xtream: questa facciata legge e scrive la sorgente Xtream dell'elenco.
     */
    val credentialStore: CredentialStore by lazy {
        credentialStoreOverride ?: XtreamCredentialStore(sources = sourceStore)
    }

    /** Copia su disco della lista M3U (6 ore), una per sorgente. */
    /**
     * Indirizzi delle liste: le voci configurate con `FVP_M3U_URL` (una lista
     * oppure un indice di liste) e le liste che ne derivano.
     */
    val m3uUrlRegistry: M3uUrlRegistry by lazy {
        M3uUrlRegistry(Sources.parseM3uUrls(BuildConfig.FVP_M3U_URL))
    }

    /** Storico delle date di Novità, un file per lista (vedi M3uNoveltyStore). */
    val m3uNoveltyStore: M3uNoveltyStore by lazy {
        M3uNoveltyStore(context = context, clock = clock)
    }

    val m3uCache: M3uCache by lazy {
        M3uCache(context = context, json = json)
    }

    /** Copia dell'ultima risoluzione dell'indice, usata se l'indice non risponde. */
    val m3uIndexCache: M3uIndexCache by lazy {
        M3uIndexCache(context = context, json = json)
    }

    /**
     * Voci di `FVP_M3U_URL` già riconosciute come **lista diretta** (e non come
     * indice): al riavvio il registro degli indirizzi è vuoto e senza questa
     * traccia la lista non comparirebbe fra le sorgenti finché la rete non
     * risponde. Solo indirizzi, in un file della cartella privata.
     */
    val m3uDirectListStore: M3uDirectListStore by lazy {
        M3uDirectListStore(context = context)
    }

    /**
     * Liste uscite dall'indice e non ancora confermate: finché la proposta è in
     * sospeso le liste restano nel catalogo con la loro copia, e Impostazioni e
     * Log dicono cosa è in attesa. Solo indirizzi, in un file della cartella
     * privata.
     */
    val m3uRemovalStore: M3uRemovalStore by lazy {
        M3uRemovalStore(context = context)
    }

    /** Sorgente "Lista M3U": download, copia, catalogo e ripresa. */
    val m3uSourceService: M3uSourceService by lazy {
        M3uSourceService(
            client = M3uClient(http = httpClient),
            cache = m3uCache,
            indexCache = m3uIndexCache,
            registry = m3uUrlRegistry,
            directListStore = m3uDirectListStore,
            removalStore = m3uRemovalStore,
            // Storico delle date: vive accanto alla copia delle liste, un file
            // per sorgente. La UI non lo legge ancora.
            noveltyStore = m3uNoveltyStore,
            clock = clock,
            scope = applicationScope,
        )
    }

    /**
     * Log dei problemi permanenti: una riga per problema, con data e ora.
     * Sopravvive al riavvio e si svuota dalle Impostazioni.
     */
    val issueLogStore: IssueLogStore by lazy {
        SharedPreferencesIssueLogStore(context = context, clock = clock, json = json)
    }

    /** Porta nel Log i problemi delle liste M3U (indice, liste sparite, errori definitivi). */
    val m3uIssueCollector: M3uIssueCollector by lazy {
        M3uIssueCollector(
            service = m3uSourceService,
            sources = sourceRepository,
            log = issueLogStore,
        )
    }

    /** Macchina a stati del pannello di abbinamento, usata dal ViewModel di accesso. */
    fun newPairingCoordinator(): PairingCoordinator = PairingCoordinator(
        api = pairingClient,
        relayUrl = BuildConfig.PAIRING_RELAY_URL,
        clock = clock,
    )

    private val credentialPreferences by lazy {
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { File(context.filesDir, "fvp_credentials.preferences_pb") },
        )
    }

    /**
     * Controllo in sottofondo del servizio di abbinamento, eseguito all'avvio
     * prima della prima creazione di una sessione.
     */
    fun checkPairingServiceHealth(scope: CoroutineScope) {
        scope.launch { pairingClient.healthCheck() }
    }

    /** Elimina eventuali APK scaricati rimasti da un aggiornamento precedente. */
    fun cleanupDownloadedUpdates(scope: CoroutineScope) {
        scope.launch { updateInstaller.cleanupDownloadedFiles() }
    }
}

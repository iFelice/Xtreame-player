package it.felixvision.tv.data.sources

import it.felixvision.tv.core.Clock
import it.felixvision.tv.core.SystemClock
import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.images.ImageHeaders
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.m3u.M3uDateIndex
import it.felixvision.tv.data.m3u.M3uEntry
import it.felixvision.tv.data.m3u.M3uFetchResult
import it.felixvision.tv.data.m3u.M3uDirectListStore
import it.felixvision.tv.data.m3u.M3uIndex
import it.felixvision.tv.data.m3u.M3uIndexCache
import it.felixvision.tv.data.m3u.M3uIndexIntegrity
import it.felixvision.tv.data.m3u.M3uIndexResolution
import it.felixvision.tv.data.m3u.M3uIndexResult
import it.felixvision.tv.data.m3u.M3uLibrary
import it.felixvision.tv.data.m3u.M3uPlaybackTarget
import it.felixvision.tv.data.m3u.M3uPlaylist
import it.felixvision.tv.data.m3u.ConfirmDecision
import it.felixvision.tv.data.m3u.M3uNoveltyAction
import it.felixvision.tv.data.m3u.M3uNoveltyReview
import it.felixvision.tv.data.m3u.M3uNoveltyReviews
import it.felixvision.tv.data.m3u.M3uNoveltyRules
import it.felixvision.tv.data.m3u.M3uNoveltyStore
import it.felixvision.tv.data.m3u.ReadDecision
import it.felixvision.tv.data.m3u.M3uRefreshSchedule
import it.felixvision.tv.data.m3u.M3uTextResult
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Esito di una registrazione delle date ([M3uSourceService.recordDates]).
 *
 * [started] è falso quando lo storico non c'è o non è leggibile: in quel caso la
 * lista non ha né baseline né novità e il catalogo usa solo le date dichiarate.
 * [noveltyIds] sono gli identificativi (già legati alla sorgente) comparsi per la
 * prima volta in questa lettura; [decision] porta il resto del motivo, comprese
 * le conferme richieste e i casi in cui non si è scritto nulla.
 */
data class ReadOutcome(
    val started: Boolean,
    val noveltyIds: List<String> = emptyList(),
    val decision: ReadDecision? = null,
)

/** Errore da mostrare in una riga non bloccante, legato a una sorgente. */
data class M3uSourceError(
    val sourceId: String,
    val message: String,
)

/**
 * Riga d'errore pronta per l'interfaccia: titolo della sorgente ("Lista M3U ·
 * M1", oppure l'indice) e messaggio. Non contiene mai indirizzi.
 */
data class M3uErrorRow(
    val sourceId: String,
    val title: String,
    val message: String,
)

/**
 * Sorgenti "Lista M3U": risolve l'eventuale indice, scarica le liste e tiene una
 * copia in memoria e una su disco (valida fino al primo dei quattro orari
 * giornalieri di [M3uRefreshSchedule]).
 *
 * Regole:
 * - una voce configurata (`FVP_M3U_URL`) può essere una lista oppure un indice
 *   di liste: si distingue dal contenuto (`#EXTM3U`);
 * - una lista tolta dall'indice **scompare** dall'elenco, ma la sua riga resta
 *   su disco con l'etichetta `M<n>`, quindi se torna riprende la stessa;
 * - le liste si scaricano **in parallelo**, al massimo
 *   [maxConcurrentDownloads] alla volta: una lista lenta non blocca le altre;
 * - quando una lista non risponde si usa la copia salvata, l'errore finisce in
 *   [errors] (una riga per lista) e i tentativi successivi sono in silenzio, con
 *   attese crescenti e un numero massimo;
 * - se l'indice non è raggiungibile si usano le liste dell'ultima copia salvata
 *   e l'errore finisce in [indexError].
 */
class M3uSourceService(
    private val client: M3uClient,
    private val cache: M3uCache,
    private val indexCache: M3uIndexCache,
    private val registry: M3uUrlRegistry,
    /**
     * Voci configurate già riconosciute come lista diretta: servono al primo
     * avvio, quando il registro è vuoto e la copia dell'indice può essere
     * ancora valida. Facoltativo: senza, il registro si popola come prima.
     */
    private val directListStore: M3uDirectListStore? = null,
    /**
     * Storico delle date. Facoltativo: senza, le voci M3U restano senza data e
     * nessuna è una novità, esattamente come prima di questa funzione.
     */
    private val noveltyStore: M3uNoveltyStore? = null,
    private val clock: Clock = SystemClock,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelaysMillis: List<Long> = DEFAULT_RETRY_DELAYS,
    private val maxConcurrentDownloads: Int = MAX_CONCURRENT_DOWNLOADS,
) {

    private val mutex = Mutex()

    /** Ultima lista buona per sorgente, anche quella arrivata dalla copia su disco. */
    private val playlists = MutableStateFlow<Map<String, M3uPlaylist>>(emptyMap())

    private val _errors = MutableStateFlow<Map<String, M3uSourceError>>(emptyMap())

    /** Errori dell'ultimo aggiornamento, uno per sorgente. */
    val errors: StateFlow<Map<String, M3uSourceError>> = _errors.asStateFlow()

    /**
     * Indice delle date per sorgente, ricostruito dopo una lettura. È vuoto
     * finché lo storico non viene letto: nessun effetto sul catalogo finché
     * qualcuno non lo consuma.
     */
    private val _dateIndices = MutableStateFlow<Map<String, M3uDateIndex>>(emptyMap())

    /** Ultimo indice delle date per sorgente (`m3u_…`). */
    val dateIndices: StateFlow<Map<String, M3uDateIndex>> = _dateIndices.asStateFlow()

    private val _indexError = MutableStateFlow<String?>(null)

    /** Errore dell'indice delle liste (non raggiungibile o non valido). */
    val indexError: StateFlow<String?> = _indexError.asStateFlow()

    /**
     * Una risoluzione delle voci configurate è già stata provata in questa
     * sessione. Serve a [M3uIndexResolution]: la forzatura vale una volta sola.
     */
    @Volatile
    private var indexAttempted: Boolean = false

    /** Tentativi in silenzio già avviati, per sorgente. */
    private val retryJobs = HashMap<String, Job>()

    /** Tentativi già consumati, per sorgente (letto anche dal Log). */
    private val retryAttempts = ConcurrentHashMap<String, Int>()

    /** Lista di [source]: dalla copia in memoria, dal disco o dalla rete. */
    suspend fun playlist(source: Source, forceRefresh: Boolean = false): M3uPlaylist? {
        val current = withContext(io) {
            val cached = cache.load(source.id)
            mutex.withLock {
                val previous = playlists.value[source.id]
                if (previous != null) previous else cached?.also { rememberLocked(it) }
            }
        }
        if (!forceRefresh && current != null && !cache.shouldRefresh(current.fetchedAtMillis, clock.nowMillis())) {
            // La copia è ancora valida: non si scarica, ma le date si leggono
            // comunque dallo storico già salvato. Senza questo, dopo un avvio
            // l'indice resterebbe vuoto fino alla prossima lettura e Novità e
            // ordinamento per data sparirebbero pur essendo tutto su disco.
            ensureDates(source, current)
            return current
        }
        return when (val result = client.fetch(source.m3uUrl.orEmpty())) {
            is M3uFetchResult.Success -> {
                val playlist = M3uPlaylist(
                    sourceId = source.id,
                    fetchedAtMillis = clock.nowMillis(),
                    entries = result.entries,
                )
                cache.save(playlist)
                mutex.withLock {
                    rememberLocked(playlist)
                    retryAttempts[source.id] = 0
                    _errors.value = _errors.value - source.id
                }
                refreshDates(source, playlist)
                playlist
            }
            is M3uFetchResult.Failure -> {
                mutex.withLock {
                    _errors.value = _errors.value + (source.id to M3uSourceError(source.id, result.message))
                }
                scheduleRetry(source)
                // Anche con la rete giù si usa la copia: le date si ricostruiscono
                // dallo storico, senza scrivere niente.
                current?.let { ensureDates(source, it) }
                current
            }
        }
    }

    /**
     * Risolve le voci configurate: per ognuna scarica il contenuto e capisce se
     * è una lista o un indice, poi aggiorna il registro delle liste da mostrare.
     *
     * @param forceRefresh `true` per "Aggiorna catalogo": ignora la scadenza.
     * @return `true` se l'elenco delle liste è cambiato.
     */
    suspend fun prepare(forceRefresh: Boolean = false): Boolean {
        val entries = registry.entries()
        if (entries.isEmpty()) return false
        val snapshot = withContext(io) { indexCache.load() }
        // Il registro vive in memoria: a ogni avvio riparte vuoto. Le voci già
        // riconosciute come lista diretta tornano da qui, senza rete.
        if (registry.directLists().isEmpty()) restoreDirectLists(snapshot)
        val due = M3uRefreshSchedule.shouldRefresh(snapshot?.fetchedAtMillis, clock.nowMillis())
        val mustResolve = M3uIndexResolution.mustResolveNow(
            hasConfiguredEntries = true,
            attempted = indexAttempted,
            knownLists = registry.playlists(),
        )
        if (!forceRefresh && !due && !mustResolve) {
            return false
        }
        indexAttempted = true
        val knownDirect = registry.directLists().toSet()
        val gate = Semaphore(maxConcurrentDownloads.coerceAtLeast(1))
        val raw = coroutineScope {
            entries
                .map { entry ->
                    async(io) {
                        gate.withPermit { resolveEntry(entry, snapshot, knownDirect) }
                    }
                }
                .awaitAll()
        }
        // Controllo sull'integrità dell'elenco: un indice raggiungibile che
        // rimpicciolisce di colpo (o che resta senza liste dopo averne avute) è
        // più probabilmente troncato, o una pagina d'errore servita con 200, che
        // una scelta. Lo stato è esplicito, non dedotto dal contenuto: la regola
        // non si aggira con un file costruito ad arte.
        //
        // La prima lettura corta non tocca niente; la seconda, indipendente, la
        // conferma e viene accettata ([M3uIndexIntegrity.confirmed]). Così una
        // lista tolta davvero sparisce un giro dopo, un file arrivato male no.
        val previousSuspicious = snapshot?.suspicious.orEmpty()
        val shrinkCandidates = raw.mapNotNull { resolution ->
            resolution.entry.takeIf {
                M3uIndexIntegrity.shrunk(
                    previous = snapshot?.entries?.get(resolution.entry).orEmpty(),
                    current = resolution.playlists,
                    answered = resolution.answered,
                )
            }
        }.toSet()
        val suspicious = shrinkCandidates.filterTo(HashSet()) { entry ->
            !M3uIndexIntegrity.confirmed(previousSuspicious[entry] ?: 0)
        }
        val resolutions = raw.map { resolution ->
            if (resolution.entry in suspicious) {
                resolution.copy(
                    error = resolution.error ?: M3uIndexIntegrity.SHRUNK_MESSAGE,
                    answered = false,
                    warning = resolution.warning ?: M3uIndexIntegrity.SHRUNK_MESSAGE,
                )
            } else {
                resolution
            }
        }
        _indexError.value = resolutions.mapNotNull { it.error }.firstOrNull()
        rememberDirectLists(resolutions)
        // Elenco effettivo. Regola unica: **niente sparisce** finché non è tutto
        // pulito — ogni voce ha risposto, nessun elenco è sospetto. In quel caso
        // vale l'elenco letto (anche se è vuoto); in ogni altro caso si tiene
        // tutto quello che si conosceva già, più quello che si è appena letto.
        // Così un file troncato, una pagina d'errore o un errore di rete non
        // possono togliere una sorgente, e non serve ricordarsi un caso per uno.
        val current = LinkedHashSet<String>()
        for (resolution in resolutions) current += resolution.playlists
        val known = LinkedHashSet<String>()
        known += registry.playlists()
        known += snapshot?.entries.orEmpty().values.flatten()
        val canReplace = resolutions.isNotEmpty() &&
            suspicious.isEmpty() &&
            resolutions.all { it.answered }
        val effective = if (canReplace) current.toList() else (known + current).toList()
        // Si salva solo un elenco non ambiguo: uno sospetto o incompleto non
        // diventa la copia di domani, e la voce in dubbio conserva le liste di
        // ieri (così la lettura successiva confronta ancora con quelle).
        val mapping = resolutions.associate { resolution ->
            val previousForEntry = snapshot?.entries?.get(resolution.entry).orEmpty()
            val value = if (resolution.entry in suspicious) {
                (previousForEntry + resolution.playlists).distinct()
            } else {
                resolution.playlists
            }
            resolution.entry to value
        }.filterValues { it.isNotEmpty() }
        val suspiciousCounts = resolutions.mapNotNull { resolution ->
            val previousCount = previousSuspicious[resolution.entry] ?: 0
            val inDoubt = raw.first { it.entry == resolution.entry }.let { it.entry in suspicious }
            when {
                // Ancora in dubbio: si conta la lettura.
                inDoubt -> resolution.entry to (previousCount + 1)
                // Il dubbio decade quando la voce risponde e l'elenco non è più
                // sospetto (confermato o tornato coerente). Un errore di rete,
                // invece, non lo cancella: la prossima lettura confronterà
                // ancora con le liste di ieri.
                resolution.answered -> null
                else -> previousCount.takeIf { it > 0 }?.let { resolution.entry to it }
            }
        }.toMap()
        if (mapping.isNotEmpty() || suspiciousCounts.isNotEmpty()) {
            withContext(io) {
                indexCache.save(
                    M3uIndexCache.Snapshot(
                        fetchedAtMillis = clock.nowMillis(),
                        entries = mapping,
                        suspicious = suspiciousCounts,
                    ),
                )
            }
        }
        val previous = registry.playlists()
        // Tutte le voci hanno risposto **e** nessuna è sospetta: anche un elenco
        // vuoto è una risposta vera (indice intenzionalmente vuoto) e non va
        // coperto con le liste di prima. In ogni altro caso si tiene l'ultima
        // copia buona, come sempre.
        if (canReplace) {
            registry.replaceResolved(effective.toList())
        } else {
            registry.update(effective.toList())
        }
        return registry.playlists() != previous
    }

    /**
     * Catalogo delle liste abilitate, scaricato in parallelo: al massimo
     * [maxConcurrentDownloads] richieste alla volta.
     */
    suspend fun playlists(
        sources: List<Source>,
        forceRefresh: Boolean = false,
    ): List<CatalogPart> = coroutineScope {
        val lists = sources.filter { it.type == SourceType.M3U }
        if (lists.isEmpty()) return@coroutineScope emptyList()
        val gate = Semaphore(maxConcurrentDownloads.coerceAtLeast(1))
        lists
            .map { source ->
                async(io) {
                    gate.withPermit { playlist(source, forceRefresh = forceRefresh) }
                    CatalogPart(source = source, catalog = catalogFor(source) ?: Catalog())
                }
            }
            .awaitAll()
    }

    /**
     * Vero quando la lista di [source] non è in memoria o ha superato il primo
     * orario di rilettura successivo al download.
     */
    fun isRefreshDue(source: Source, nowMillis: Long = clock.nowMillis()): Boolean {
        val current = playlists.value[source.id] ?: return true
        return cache.shouldRefresh(current.fetchedAtMillis, nowMillis)
    }

    /**
     * Vero quando l'indice va riscaricato: mai scaricato, orario passato, oppure
     * nessuna lista disponibile e nessun tentativo fatto in questa sessione
     * ([M3uIndexResolution]).
     */
    suspend fun isIndexRefreshDue(): Boolean {
        if (registry.entries().isEmpty()) return false
        if (M3uIndexResolution.mustResolveNow(
                hasConfiguredEntries = true,
                attempted = indexAttempted,
                knownLists = registry.playlists(),
            )
        ) {
            return true
        }
        val snapshot = withContext(io) { indexCache.load() }
        return M3uRefreshSchedule.shouldRefresh(snapshot?.fetchedAtMillis, clock.nowMillis())
    }

    /**
     * Catalogo Film della lista già scaricata, `null` se non c'è una copia.
     *
     * Se l'indice delle date c'è, ogni voce riceve la sua data di ordinamento
     * (pubblicazione, inserimento dichiarato o primo avvistamento locale); se non
     * c'è — lista mai letta con questa versione — le voci restano senza data,
     * come prima. Gli identificativi non cambiano: preferiti e avanzamento
     * continuano a trovarsi.
     */
    fun catalogFor(source: Source): Catalog? =
        playlists.value[source.id]?.let { playlist ->
            M3uLibrary.buildCatalog(source.id, playlist.entries, _dateIndices.value[source.id])
        }

    /**
     * Costruisce l'indice delle date di una lista: letto lo storico, la lista
     * diventa per la prima volta base di riferimento (nessuna novità) e l'indice
     * viene pubblicato in [dateIndices].
     *
     * Chiamatelo dopo un caricamento **completo e riuscito**: è l'unico punto in
     * cui lo storico può cambiare. Errori, letture parziali e conferme in sospeso
     * non applicano niente ([M3uNoveltyStore.applyRead] restituisce la decisione
     * e non scrive), quindi la lista resta com'era.
     */
    suspend fun recordDates(source: Source, playlist: M3uPlaylist): ReadOutcome {
        val store = noveltyStore ?: return ReadOutcome(started = false)
        val ids = M3uDateIndex.localIds(playlist.entries).map { SourceIds.scoped(source.id, it) }
        val decision = store.applyRead(source.id, ids)
        val state = store.load(source.id)
        val index = M3uDateIndex(
            sourceId = source.id,
            entries = playlist.entries,
            state = state,
            nowSeconds = clock.nowMillis() / 1000L,
        )
        mutex.withLock { _dateIndices.value = _dateIndices.value + (source.id to index) }
        return ReadOutcome(
            started = state != null,
            noveltyIds = M3uNoveltyRules.noveltyIds(decision),
            decision = decision,
        )
    }

    /**
     * Ricostruisce l'indice delle date di una lista che arriva **dalla copia su
     * disco**, senza scaricare, senza riscrivere lo storico e senza toccare la
     * baseline.
     *
     * È la lettura in sola lettura dello storico ([M3uNoveltyStore.load]): stesso
     * risultato di una registrazione appena fatta, perché le date di una voce
     * (pubblicazione, inserimento dichiarato, primo avvistamento) e la sua
     * idoneità a Novità dipendono solo da storico + lista. Uno storico assente o
     * illeggibile lascia l'indice com'era (le voci restano senza data, come
     * prima della funzione); una conferma in sospeso resta in sospeso, perché
     * qui non si decide nulla e non si scrive nulla.
     *
     * Se un indice per quella lista esiste già (pubblicato da una lettura vera,
     * o da una ricostruzione precedente) non fa niente: il catalogo non si
     * ricompone a ogni avvio e una lettura vera non viene mai sovrascritta.
     */
    suspend fun ensureDates(source: Source, playlist: M3uPlaylist) {
        val store = noveltyStore ?: return
        if (mutex.withLock { _dateIndices.value[source.id] } != null) return
        val state = runCatching { store.load(source.id) }.getOrNull() ?: return
        val index = M3uDateIndex(
            sourceId = source.id,
            entries = playlist.entries,
            state = state,
            nowSeconds = clock.nowMillis() / 1000L,
        )
        mutex.withLock {
            // Un'altra lettura può averlo pubblicato nel frattempo: vince la sua.
            if (_dateIndices.value[source.id] == null) {
                _dateIndices.value = _dateIndices.value + (source.id to index)
            }
        }
    }

    /** Indice delle date della lista, `null` se non è ancora stato costruito. */
    fun datesFor(source: Source): M3uDateIndex? = _dateIndices.value[source.id]

    /** Dimentica le date di una lista sparita o spenta. */
    fun forgetDates(sourceId: String) {
        if (sourceId !in _dateIndices.value) return
        _dateIndices.value = _dateIndices.value - sourceId
    }

    // ---------------------------------------------------------------- verifiche
    //
    // Quando lo storico non può accettare una lettura resta fermo e aspetta una
    // decisione. Le tre azioni qui sotto sono l'unico modo per sbloccarlo: la
    // conferma vale **solo** per il contenuto esaminato (impronta), non tocca
    // l'identità delle voci e non cancella niente.

    /**
     * Cosa chiede lo storico di questa lista, `null` se non c'è niente da
     * chiedere. Non scrive e non scarica: legge lo storico e la copia in memoria.
     */
    suspend fun noveltyReview(source: Source): M3uNoveltyReview? {
        val store = noveltyStore ?: return null
        val entries = noveltyEntries(source) ?: return null
        val ids = M3uDateIndex.localIds(entries).map { SourceIds.scoped(source.id, it) }
        val state = store.load(source.id)
        return M3uNoveltyReviews.review(
            state = state,
            entryIds = ids,
            nowMillis = clock.nowMillis(),
            corrupted = state == null && store.corruptedCopy(source.id) != null,
        )
    }

    /**
     * Conferma la lettura esaminata. Se la lista è cambiata dopo la verifica lo
     * storico resta com'è e la conferma va rifatta ([M3uNoveltyAction.Stale]).
     */
    suspend fun confirmNovelty(source: Source, fingerprint: String): M3uNoveltyAction {
        val store = noveltyStore ?: return M3uNoveltyAction.Unavailable("storico non disponibile")
        val entries = noveltyEntries(source)
            ?: return M3uNoveltyAction.Unavailable("nessuna lista in memoria")
        val ids = M3uDateIndex.localIds(entries).map { SourceIds.scoped(source.id, it) }
        val decision = store.confirm(source.id, ids, fingerprint)
        return finishAction(
            source = source,
            action = when (decision) {
                is ConfirmDecision.Applied -> M3uNoveltyAction.Applied(decision.noveltyIds.size)
                is ConfirmDecision.Stale -> M3uNoveltyAction.Stale
                is ConfirmDecision.Full -> M3uNoveltyAction.Full
            },
        )
    }

    /**
     * Riallinea lo storico dopo la correzione dell'ora: nessuna data già scritta
     * viene modificata, le voci mai viste entrano come novità con l'ora attuale.
     */
    suspend fun alignNoveltyClock(source: Source): M3uNoveltyAction {
        val store = noveltyStore ?: return M3uNoveltyAction.Unavailable("storico non disponibile")
        val entries = noveltyEntries(source)
            ?: return M3uNoveltyAction.Unavailable("nessuna lista in memoria")
        val ids = M3uDateIndex.localIds(entries).map { SourceIds.scoped(source.id, it) }
        return finishAction(
            source = source,
            action = when (val decision = store.alignClock(source.id, ids)) {
                is ReadDecision.Apply -> M3uNoveltyAction.Applied(decision.noveltyIds.size)
                is ReadDecision.Rejected -> M3uNoveltyAction.Full
                else -> M3uNoveltyAction.NothingPending
            },
        )
    }

    /**
     * Voci della lista per le azioni sullo storico: prima la copia in memoria,
     * poi quella su disco. Il pannello non deve scaricare la lista solo per
     * sapere se c'è una conferma; se la copia su disco è vecchia, la conferma
     * risulta scaduta e la verifica viene rifatta, che è il comportamento giusto.
     */
    private suspend fun noveltyEntries(source: Source): List<M3uEntry>? =
        playlists.value[source.id]?.entries
            ?: runCatching { cache.load(source.id) }.getOrNull()?.entries

    /** Dopo un'azione applicata l'indice va ricostruito, altrimenti resta vecchio. */
    private suspend fun finishAction(source: Source, action: M3uNoveltyAction): M3uNoveltyAction {
        val entries = noveltyEntries(source) ?: return action
        val store = noveltyStore ?: return action
        val state = store.load(source.id)
        val index = M3uDateIndex(
            sourceId = source.id,
            entries = entries,
            state = state,
            nowSeconds = clock.nowMillis() / 1000L,
        )
        mutex.withLock { _dateIndices.value = _dateIndices.value + (source.id to index) }
        return action
    }

    /** Voci della lista già scaricata, `null` se non c'è una copia. */
    fun entriesFor(source: Source): List<M3uEntry>? = playlists.value[source.id]?.entries

    /**
     * Coda di riproduzione di una categoria della lista, nell'ordine del file.
     * È la coda che il player usa per Successivo/Precedente e per il passaggio
     * automatico alla voce dopo.
     */
    fun queueFor(source: Source, categoryId: String): List<VodStream> {
        val entries = playlists.value[source.id]?.entries ?: return emptyList()
        return M3uLibrary.entriesInCategory(entries, source.id, categoryId).map { it.first }
    }

    /**
     * Indirizzi di riproduzione delle voci della lista, per identificativo
     * aggregato. Vuoto se la lista non è ancora in memoria.
     */
    fun directUrlsFor(source: Source): Map<String, String> =
        directTargetsFor(source).mapValues { (_, target) -> target.url }

    /**
     * Indirizzo e header di ogni voce della lista, per identificativo
     * aggregato: gli header sono quelli che la lista chiede con `#EXTVLCOPT`.
     */
    fun directTargetsFor(source: Source): Map<String, M3uPlaybackTarget> {
        val entries = playlists.value[source.id]?.entries ?: return emptyMap()
        return M3uLibrary.targetsById(entries, source.id)
    }

    /** Indirizzo diretto di una voce, `null` se non è della lista o non c'è. */
    fun directUrl(source: Source, streamId: String): String? =
        directUrlsFor(source)[streamId]

    /** Sorgente proprietaria di un identificativo aggregato, tra quelle note. */
    /**
     * Aggiorna lo storico e l'indice dopo un download riuscito. Silenzioso per
     * scelta: un problema dello storico non deve far fallire il catalogo, che
     * resta utilizzabile con le date dichiarate dalla lista.
     */
    private suspend fun refreshDates(source: Source, playlist: M3uPlaylist) {
        if (noveltyStore == null) return
        runCatching { recordDates(source, playlist) }
    }

    fun sourceOf(streamId: String, sources: List<Source>): Source? {
        val sourceId = SourceIds.sourceOf(streamId) ?: return null
        return sources.firstOrNull { it.id == sourceId && it.type == SourceType.M3U }
    }

    /**
     * Una riga di errore per ogni sorgente in errore (con la sua etichetta) e,
     * se c'è, una per l'indice delle liste. Le altre sorgenti restano usabili.
     */
    fun errorRows(sources: List<Source>): List<M3uErrorRow> {
        val current = errors.value
        val names = Sources.displayNames(sources)
        val rows = Sources.ordered(sources)
            .mapNotNull { source ->
                val error = current[source.id] ?: return@mapNotNull null
                M3uErrorRow(
                    sourceId = source.id,
                    title = names[source.id] ?: Sources.typeName(source.type),
                    message = error.message,
                )
            }
            .toMutableList()
        indexError.value?.let { message ->
            rows += M3uErrorRow(sourceId = INDEX_SOURCE_ID, title = INDEX_ROW_TITLE, message = message)
        }
        return rows
    }

    /**
     * Indirizzi delle liste dell'ultima risoluzione dell'indice: quelli appena
     * risolti, altrimenti quelli della copia su disco. Vuoto se l'indice non è
     * mai stato letto (all'avvio, prima della prima preparazione).
     */
    suspend fun indexedListUrls(): List<String> {
        val resolved = registry.playlists()
        if (resolved.isNotEmpty()) return resolved
        return withContext(io) { indexCache.load()?.entries?.values?.flatten().orEmpty() }
    }

    /**
     * Errori **definitivi** delle singole liste: quelli rimasti dopo tutti i
     * tentativi automatici. Fino a quel momento l'errore è passeggero e non
     * entra nel Log (la riga dell'indice si gestisce a parte).
     */
    fun permanentErrorRows(sources: List<Source>): List<M3uErrorRow> =
        errorRows(sources).filter { row ->
            row.sourceId != INDEX_SOURCE_ID &&
                (retryAttempts[row.sourceId] ?: 0) >= retryDelaysMillis.size
        }

    /** Toglie le righe di errore (per esempio dopo un aggiornamento riuscito). */
    fun clearError() {
        _errors.value = emptyMap()
        _indexError.value = null
    }

    /**
     * Tiene la lista in memoria e ne registra gli header delle copertine.
     *
     * La registrazione avviene qui perché questo è l'unico punto da cui passano
     * le liste, sia quelle appena scaricate sia quelle riprese dalla copia su
     * disco: dopo, ogni schermata che disegna un `tvg-logo` trova gli header
     * nel registro senza saperne niente (vedi
     * [it.felixvision.tv.data.images.ImageHeaders]).
     */
    private fun rememberLocked(playlist: M3uPlaylist) {
        playlists.value = playlists.value + (playlist.sourceId to playlist)
        ImageHeaders.register(playlist.sourceId, M3uLibrary.logoHeaders(playlist.entries))
    }

    /** Scarica una voce e stabilisce se è una lista o un indice. */
    private suspend fun resolveEntry(
        entry: String,
        snapshot: M3uIndexCache.Snapshot?,
        knownDirect: Set<String>,
    ): EntryResolution =
        when (val fetched = client.fetchText(entry)) {
            is M3uTextResult.Success -> {
                if (M3uIndex.looksLikePlaylist(fetched.text)) {
                    // Il contenuto è la lista: è l'unico caso in cui l'indirizzo
                    // configurato può comparire fra le sorgenti senza indice.
                    EntryResolution(
                        entry = entry,
                        playlists = listOf(entry),
                        answered = true,
                        directList = true,
                    )
                } else {
                    when (val index = M3uIndex.parse(fetched.text)) {
                        is M3uIndexResult.Success -> EntryResolution(
                            entry = entry,
                            playlists = index.urls,
                            // Un indice troncato ha risposto, ma la risposta è
                            // incompleta: non vale come "qui non ci sono liste".
                            answered = index.complete,
                            warning = index.warning?.message,
                        )
                        is M3uIndexResult.Failure -> EntryResolution(
                            entry = entry,
                            playlists = index.reason.replacement(snapshot?.entries?.get(entry)),
                            error = index.reason.message,
                            // Solo un indice leggibile e **certamente** vuoto
                            // conta come risposta vera. Una pagina d'errore,
                            // un file troncato o un indice troppo grande non
                            // sono "vuoto per scelta": resta l'ultima copia.
                            answered = index.reason.isDeliberatelyEmpty,
                        )
                    }
                }
            }
            is M3uTextResult.Failure -> EntryResolution(
                entry = entry,
                // Una lista diretta già riconosciuta, o una voce con una copia
                // dell'indice, non raggiungibile resta nell'elenco: la sua copia
                // su disco può essere ancora buona. Un indice che non ha mai
                // risposto, invece, non diventa una sorgente `M<n>` solo perché
                // la rete è giù: nessun indirizzo da mostrare, nessuna riga.
                playlists = snapshot?.entries?.get(entry)
                    ?: if (entry in knownDirect) listOf(entry) else emptyList(),
                error = fetched.error.message,
            )
        }

    /**
     * Nuovo tentativo in silenzio dopo [retryDelaysMillis] crescenti. Al
     * massimo un ciclo di tentativi per sorgente alla volta.
     */
    private fun scheduleRetry(source: Source) {
        val attempt = retryAttempts[source.id] ?: 0
        if (attempt >= retryDelaysMillis.size) return
        if (retryJobs[source.id]?.isActive == true) return
        val wait = retryDelaysMillis[attempt]
        retryAttempts[source.id] = attempt + 1
        retryJobs[source.id] = scope.launch {
            delay(wait)
            playlist(source, forceRefresh = true)
        }.also { job ->
            job.invokeOnCompletion {
                synchronized(retryJobs) {
                    if (retryJobs[source.id] === job) retryJobs.remove(source.id)
                }
            }
        }
    }

    /** Esito della risoluzione di una voce configurata. */
    private data class EntryResolution(
        val entry: String,
        val playlists: List<String>,
        val error: String? = null,
        /** La voce ha risposto, qualunque cosa contenesse. */
        val answered: Boolean = false,
        /** La voce ha risposto e il contenuto era una lista (`#EXTM3U`). */
        val directList: Boolean = false,
        /** Avviso non bloccante (per esempio un indice troncato). */
        val warning: String? = null,
    )

    /**
     * Rimette nel registro le liste dirette riconosciute in un avvio
     * precedente. Solo dalla copia su disco: nessuna rete e nessuna scrittura
     * dei dati dell'utente.
     *
     * Alla prima esecuzione di questa versione l'elenco non c'è ancora: si
     * ricostruisce da due prove che stanno già su disco, entrambe necessarie —
     * la copia dell'indice dice `voce → [voce]` *e* esiste la copia della lista
     * per quell'identificativo. La sola prima non basta: una voce in errore
     * viene salvata allo stesso modo. Con la seconda, la voce è stata scaricata
     * e analizzata come lista M3U almeno una volta.
     */
    private suspend fun restoreDirectLists(snapshot: M3uIndexCache.Snapshot?) {
        val store = directListStore ?: return
        var known = store.load()
        if (known.isEmpty()) {
            val entries = snapshot?.entries.orEmpty()
            val fromCache = withContext(io) {
                entries
                    // voce → solo sé stessa: la forma di una lista diretta, ma
                    // anche quella di una voce che non ha risposto.
                    .filter { (entry, lists) -> lists == listOf(entry) }
                    // …e per quella voce esiste la copia della lista, quindi è
                    // stata davvero scaricata e analizzata come M3U.
                    .filterKeys { entry -> cache.fileFor(Sources.m3uId(entry)).exists() }
                    .keys
                    .toList()
            }
            if (fromCache.isNotEmpty()) {
                store.save(fromCache)
                known = fromCache
            }
        }
        if (known.isEmpty()) return
        registry.markDirect(known)
    }

    /**
     * Aggiorna l'elenco delle liste dirette dopo una risoluzione **riuscita**.
     *
     * Per le voci appena risolte vale il contenuto: una voce che ora è un
     * indice esce dall'elenco, e con lei la sua riga fra le sorgenti
     * (l'interruttore resta nella riga salvata, quindi una lista spenta non
     * torna accesa). Le voci che non hanno risposto restano come sono: un
     * errore di rete non fa sparire una lista diretta già riconosciuta, e non
     * ne promuove una mai vista.
     */
    private suspend fun rememberDirectLists(resolutions: List<EntryResolution>) {
        val store = directListStore ?: return
        val previous = store.load()
        val byEntry = resolutions.associateBy { it.entry }
        // Le voci che hanno risposto decidono: chi ora è un indice esce
        // dall'elenco. Chi non ha risposto resta com'era (rete giù).
        val kept = previous.filter { entry ->
            val resolution = byEntry[entry]
            resolution == null || !resolution.answered || resolution.directList
        }
        val updated = (kept + resolutions.filter { it.directList }.map { it.entry }).distinct()
        if (updated != previous) store.save(updated)
        registry.markDirect(updated)
    }

    companion object {

        /** Attese crescenti dei tentativi in silenzio: 30 s, 2 min, 5 min. */
        val DEFAULT_RETRY_DELAYS: List<Long> = listOf(30_000L, 120_000L, 300_000L)

        /** Richieste simultanee massime quando si scaricano più liste. */
        const val MAX_CONCURRENT_DOWNLOADS = 3

        /** Identificativo della riga d'errore dell'indice. */
        const val INDEX_SOURCE_ID = "index"

        /** Titolo della riga d'errore dell'indice. */
        const val INDEX_ROW_TITLE = "Indice delle liste"
    }
}

package it.felixvision.tv.data.sources

import it.felixvision.tv.core.AppLog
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
import it.felixvision.tv.data.m3u.M3uIndexFailure
import it.felixvision.tv.data.m3u.M3uIndexIntegrity
import it.felixvision.tv.data.m3u.M3uRemovalRules
import it.felixvision.tv.data.m3u.M3uRemovalStore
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

/**
 * Esito di una conferma di rimozione.
 *
 * - [Applied] le liste esaminate escono dal catalogo (copia, storico e scelte
 *   restano su disco);
 * - [Stale] la conferma non si applica (indice non rileggibile, contenuto
 *   incompleto o lista tornata): non è stato applicato niente, la proposta
 *   resta e la verifica va rifatta;
 * - [NothingPending] non c'era niente da confermare;
 * - [Unavailable] il meccanismo non è disponibile (proposta illeggibile).
 *
 * La conferma non si applica mai "alla cieca": prima di togliere qualcosa dal
 * catalogo l'indice viene **riletto** e confrontato con quello esaminato.
 */
sealed interface RemovalAction {
    data class Applied(val removed: Int) : RemovalAction

    /**
     * @param reason perché non si è applicato([UnverifiedLapse] per una
     *   proposta rimasta senza verifica, [Changed] per un indice diverso,
     *   [Unreadable] per una rilettura impossibile, [Returned] per una lista
     *   tornata nell'indice).
     */
    data class Stale(val reason: Reason) : RemovalAction {
        enum class Reason {
            /** La proposta non era verificata (ricostruita senza indice letto). */
            UnverifiedLapse,

            /** L'indice riletto è diverso da quello esaminato. */
            Changed,

            /** La rilettura non è andata a buon fine (rete, contenuto non valido). */
            Unreadable,

            /** Una delle liste da rimuovere è tornata nell'indice. */
            Returned,

            /**
             * Durante la richiesta è cambiato qualcosa (indice risolto, proposta
             * salvata, voci configurate): la conferma riguardava un altro stato
             * e viene annullata senza applicare niente.
             */
            Superseded,
        }
    }

    data object NothingPending : RemovalAction
    /**
     * Una conferma era già in corso: questa non ha fatto niente, **nemmeno
     * rileggere l'indice**. Due pressioni ravvicinate lanciavano due conferme in
     * parallelo: la seconda aspettava il suo turno dentro il mutex e poi
     * applicava la proposta che la prima aveva appena verificato, senza un
     * secondo OK. La rimozione deve restare legata a **un** gesto.
     */
    data object Busy : RemovalAction

    data class Unavailable(val reason: String) : RemovalAction
}

/**
 * Esito di "Riprova" ([M3uSourceService.reverifyRemoval]): rilegge l'indice e, se
 * la proposta è ancora valida, la rende **di nuovo verificata** — ma non la
 * applica. La rimozione avviene solo con un nuovo OK esplicito.
 */
sealed interface RemovalReverification {
    /** Proposta riletta e ancora valida: aspetta un nuovo OK. */
    data class Verified(val names: List<String>) : RemovalReverification

    /** Niente applicato: la proposta resta com'è. */
    data class Refused(val reason: RemovalAction.Stale.Reason) : RemovalReverification

    data object NothingPending : RemovalReverification

    data class Unavailable(val reason: String) : RemovalReverification
}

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
     * Proposta di rimozione delle liste uscite dall'indice: finché non viene
     * confermata niente esce dalle sorgenti. Facoltativo: senza, l'elenco
     * segue la risposta come prima.
     */
    private val removalStore: M3uRemovalStore? = null,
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

    /**
     * Liste sparite dall'indice in attesa di conferma: `null` quando non c'è
     * niente da chiedere. È lo stato che Log, pagina Liste M3U e catalogo
     * leggono; cambia solo dentro [prepare]/[confirmRemoval].
     */
    private val _pendingRemoval = MutableStateFlow<M3uRemovalRules.Pending?>(null)

    /** Proposta di rimozione in sospeso, `null` se non c'è. */
    val pendingRemoval: StateFlow<M3uRemovalRules.Pending?> = _pendingRemoval.asStateFlow()

    private val _indexError = MutableStateFlow<String?>(null)

    /** Errore dell'indice delle liste (non raggiungibile o non valido). */
    val indexError: StateFlow<String?> = _indexError.asStateFlow()

    /**
     * Una risoluzione delle voci configurate è già stata provata in questa
     * sessione. Serve a [M3uIndexResolution]: la forzatura vale una volta sola.
     */
    @Volatile
    private var indexAttempted: Boolean = false

    /**
     * Cosa dire della copia salvata: se in questa sessione l'indice non è mai
     * stato letto, si sta usando la copia (e va detto); se invece una lettura
     * riuscita c'è stata, il catalogo è quello e la nota dice quando, così la
     * riga non fa credere che le liste a schermo siano vecchie.
     */
    private fun copyNote(): String {
        val last = lastResolvedAtMillis
        if (last <= 0L) return "(l'indice non è stato riletto in questa sessione; si usa la copia salvata)"
        val time = java.time.Instant.ofEpochMilli(last)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        return "(ultima lettura riuscita alle $time; le liste restano quelle)"
    }

    /** Quando l'indice è stato letto con successo in questa sessione (0 = mai). */
    @Volatile
    private var lastResolvedAtMillis: Long = 0L

    /**
     * Motivo dell'ultima rilettura dell'indice **non riuscita** (`null` se è
     * andata bene). Serve a dire all'utente *cosa* è successo quando una conferma
     * viene rifiutata: rete, risposta incompleta, contenuto, indice troppo grande.
     */
    @Volatile
    var lastRecheckProblem: String? = null
        private set

    /**
     * Descrizione delle voci configurate per il log: solo schema e nome del file,
     * mai host o parametri (le credenziali viaggiano in query string). Serve a
     * riconoscere "una voce sola, quella giusta" da "due voci, una muta".
     */
    fun entriesForLog(): String {
        val entries = registry.entries()
        if (entries.isEmpty()) return "nessuna voce"
        return entries.mapIndexed { index, entry ->
            val safe = Sources.fileNameOf(entry)
            val host = runCatching { java.net.URI(entry).scheme }.getOrNull() ?: "?"
            "v${index + 1}=$host/$safe"
        }.joinToString(", ")
    }

    /** Serializza le risoluzioni dell'indice: una alla volta, mai sovrapposte. */
    private val prepareMutex = Mutex()

    /**
     * Una conferma di rimozione alla volta. `tryLock`: se un'altra è in corso,
     * la seconda risponde [RemovalAction.Busy] invece di mettersi in coda —
     * accodarsi significherebbe applicare la proposta verificata dalla prima
     * senza un nuovo OK.
     */
    private val confirmationGate = Mutex()

    /**
     * Progressivo delle risoluzioni. Ogni esito (anche quello di una lettura
     * fallita) vale solo se è il **più recente**: una risposta in ritardo non
     * deve sovrascrivere lo stato con una diagnosi superata.
     */
    @Volatile
    private var resolveStamp: Long = 0L

    /** Tentativi in silenzio già avviati, per sorgente. */
    private val retryJobs = HashMap<String, Job>()

    /** Tentativi già consumati, per sorgente (letto anche dal Log). */
    private val retryAttempts = ConcurrentHashMap<String, Int>()

    /**
     * Contatore delle risoluzioni dell'indice (e dei cambi di configurazione che
     * le invalidano). Una conferma lo legge prima di rileggere l'indice e lo
     * ricontrolla prima di scrivere: se è cambiato, la risposta che ha in mano
     * descrive un altro stato e la conferma non si applica.
     */
    @Volatile
    private var indexGeneration: Long = 0L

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
    suspend fun prepare(forceRefresh: Boolean = false): Boolean = prepareMutex.withLock {
        // Una risoluzione alla volta. Due `prepare` sovrapposti (avvio,
        // "Aggiorna catalogo", controllo dei 5 minuti) scrivevano lo stato
        // nell'ordine in cui finivano le richieste: una lettura **fallita** che
        // arrivava dopo una riuscita lasciava la sua riga d'errore addosso a un
        // catalogo appena aggiornato. Non è un errore attuale: è un residuo.
        prepareLocked(forceRefresh)
    }

    private suspend fun prepareLocked(forceRefresh: Boolean): Boolean {
        val entries = registry.entries()
        if (entries.isEmpty()) return false
        val stamp = ++resolveStamp
        val snapshot = withContext(io) { indexCache.load() }
        // Il registro vive in memoria: a ogni avvio riparte vuoto. Le voci già
        // riconosciute come lista diretta tornano da qui, senza rete.
        if (registry.directLists().isEmpty()) restoreDirectLists(snapshot)
        // Liste uscite dall'indice **confermate**: restano fuori dal catalogo
        // anche quando la risoluzione non c'è (registro vuoto all'avvio). Senza
        // questa traccia una lista non ancora risolta in questa sessione
        // sembrerebbe uscita dall'indice.
        restoreConfirmedRemovals()
        // Proposta salvata: si mostra subito, anche se la risoluzione non è
        // dovuta adesso (Log e Impostazioni devono dire cosa è in attesa).
        if (_pendingRemoval.value == null) {
            _pendingRemoval.value = withContext(io) { removalStore?.load() }
        }
        val due = M3uRefreshSchedule.shouldRefresh(snapshot?.fetchedAtMillis, clock.nowMillis())
        val mustResolve = M3uIndexResolution.mustResolveNow(
            hasConfiguredEntries = true,
            attempted = indexAttempted,
            knownLists = registry.playlists(),
        )
        if (!forceRefresh && !due && !mustResolve) {
            // Niente da leggere: l'elenco delle liste è quello riportato dal
            // registro o dalla copia, e una lista **confermata fuori indice**
            // deve restare fuori. Le altre non si toccano: non sono "uscite
            // dall'indice", sono solo non ancora risolte in questa sessione.
            //
            // Nel log, perché dalla schermata è indistinguibile da una lettura
            // che è andata male: in tutti e due i casi la pagina non cambia.
            AppLog.info(
                "Indice M3U: nessuna lettura (forceRefresh=$forceRefresh dovuta=$due " +
                    "necessaria=$mustResolve copia=${snapshot?.fetchedAtMillis ?: 0L})",
            )
            return syncConfirmedRemovals()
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
        // Diagnosi dell'integrità: un indice raggiungibile che rimpicciolisce di
        // colpo (o che resta senza liste dopo averne avute) è più probabilmente
        // troncato, o una pagina d'errore servita con 200, che una scelta. Lo
        // stato è esplicito, non dedotto dal contenuto.
        //
        // La diagnosi **non** decide: un elenco più corto non viene accettato
        // dopo due letture uguali (due letture uguali dimostrano che la risposta
        // si ripete, non che sia completa). Togliere una lista conosciuta
        // richiede la conferma dell'utente sull'anteprima ([M3uRemovalRules]).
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
        // Nessuna soglia e nessuna auto-conferma: un elenco più corto resta
        // sospetto (e quindi nessuna rimozione viene dedotta da quella voce)
        // finché l'utente non conferma l'anteprima.
        val suspicious = shrinkCandidates
        // La diagnosi si aggiunge alla risposta, non la cancella: la voce ha
        // risposto (`answered` resta vero) e la sua risposta resta quella letta.
        // Non serve più marcare la voce come "non risolta", perché togliere una
        // lista conosciuta richiede comunque la conferma dell'utente; un contenuto
        // troncato, invece, resta escluso dalle letture pulite dal suo `warning`.
        val resolutions = raw.map { resolution ->
            if (resolution.entry in suspicious && resolution.error == null) {
                resolution.copy(error = M3uIndexIntegrity.SHRUNK_MESSAGE)
            } else {
                resolution
            }
        }
        // Errore dell'indice: la frase dice **quale** dei tre casi è — rete,
        // contenuto non valido, risposta incompleta — perché l'utente deve poter
        // distinguerli senza aprire il Log.
        // Anche un avviso (indice troncato) è una diagnosi da mostrare: è il
        // motivo per cui una risposta non conta come lettura pulita.
        // L'errore si **azzera** a ogni risoluzione: prima si scriveva solo
        // quando c'era un problema, quindi la riga restava nel Log anche dopo
        // letture riuscite, fino al riavvio — e l'app diceva "non raggiungibile"
        // mentre l'indice rispondeva.
        // Una voce che ha risposto con un contenuto inutilizzabile non è
        // "irraggiungibile": il messaggio lo dice, perché altrimenti si cerca un
        // guasto di rete che non c'è (il server ha risposto 200).
        val unreachable = resolutions.any { it.error != null && it.errorWasNetwork }
        val diagnosis = resolutions.mapNotNull { it.error ?: it.warning }.firstOrNull()?.let { message ->
            when {
                message == M3uIndexIntegrity.SHRUNK_MESSAGE -> message
                message.contains("non contiene indirizzi") -> message
                message.contains("righe non valide") -> message
                message.contains("non è un testo valido") -> message
                message.contains("supera i 64 KB") -> message
                // La voce non ha risposto: è un problema di rete.
                unreachable -> "Indice non raggiungibile: $message " + copyNote()
                // Ha risposto, ma con qualcosa che non si può usare: il
                // messaggio dice questo, senza mandare a cercare la rete.
                else -> "Contenuto non valido: $message " + copyNote()
            }
        }
        // Una riga che non cambia non si riscrive: il controllo periodico è ogni
        // cinque minuti e non deve spostare la data del problema.
        //
        // Solo l'esito **più recente** conta: se nel frattempo è partita (e
        // finita) un'altra risoluzione, questa diagnosi è già vecchia.
        if (stamp == resolveStamp) {
            _indexError.value = diagnosis
        }
        rememberDirectLists(resolutions)
        // Lettura **pulita per forma**: ogni voce ha risposto e nessuna risposta
        // era troncata o con righe non valide. Solo in quel caso si può parlare
        // di "quali liste contiene l'indice"; con rete giù o contenuto malformato
        // non c'è nessuna rimozione da proporre.
        //
        // Una lettura pulita ma **molto più corta** delle precedenti produce una
        // proposta lo stesso — perché non si può escludere che l'indice sia stato
        // davvero ridotto — ma la proposta porta `suspect` e lo dice a chi la
        // legge: potrebbe essere un file arrivato a metà.
        val cleanRead = resolutions.isNotEmpty() &&
            resolutions.all { it.answered } &&
            // Un contenuto in dubbio per forma (riga non valida, troncatura) non
            // è una lettura pulita nemmeno se la voce ha risposto: da lì non si
            // deduce nessuna rimozione.
            resolutions.all { it.warning == null }
        val current = LinkedHashSet<String>()
        for (resolution in resolutions) {
            // Un indice svuotato per scelta non "contiene ancora" le liste di
            // prima: la risposta è zero. Le liste restano visibili perché sono
            // in attesa di conferma, non perché l'indice le elenchi.
            if (resolution.emptyAnswer) continue
            current += resolution.playlists
        }
        // Traccia della risoluzione: fino a qui l'app non scriveva **niente** sulle
        // liste M3U in logcat, quindi una rilettura che non arrivava (o che
        // arrivava senza liste) non si poteva osservare dall'esterno. Una riga per
        // risoluzione, senza indirizzi: voci, liste lette, esito e motivo.
        AppLog.info(
            "Indice M3U: voci=${entries.size} lette=${current.size} " +
                "pulita=$cleanRead sospetta=${suspicious.isNotEmpty()} " +
                (diagnosis?.let { "diagnosi=$it" } ?: "diagnosi=nessuna"),
        )
        val confirmed = registry.confirmedRemovedLists()
        // Proposta già salvata: le sue liste sono **conosciute** (l'utente deve
        // ancora decidere). Senza questo, una copia dell'indice scritta da una
        // versione precedente — che non le conteneva — cancellerebbe la proposta
        // al primo aggiornamento del catalogo dopo l'aggiornamento dell'app.
        val saved = removalStore?.let { withContext(io) { it.load() } }
        val known = LinkedHashSet<String>()
        known += registry.playlists()
        // La copia dell'indice non ripropone le liste già confermate fuori
        // indice: non è un fatto nuovo, è una decisione già presa.
        known += snapshot?.entries.orEmpty().values.flatten().filter { it !in confirmed }
        known += saved?.removed.orEmpty().filter { it !in confirmed }
        // Elenco di lavoro: con una lettura pulita è quello letto; altrimenti si
        // tiene tutto quello che si conosceva, più quello che si è appena letto.
        val effective = if (cleanRead) current.toList() else (known + current).toList()
        // Rimozioni: nessuna soglia e nessuna auto-conferma. Una lista conosciuta
        // che la lettura pulita non contiene è una **proposta**, non un fatto: due
        // letture identiche dimostrano che la risposta si ripete, non che sia
        // completa. Resta fuori dall'elenco solo dopo un OK esplicito.
        val removal = if (cleanRead) {
            M3uRemovalRules.removed(known, current)
        } else {
            // Lettura non pulita (rete, contenuto malformato, troncato): non c'è
            // niente da decidere, quindi la proposta di prima resta **com'era**.
            // Non si filtra nemmeno con `current`: su una lettura fallita `current`
            // è la copia salvata, che può contenere la lista in attesa (proprio
            // perché la copia la conserva) e la proposta sparirebbe da sola. Solo
            // una lettura pulita può dire che una lista è tornata.
            saved?.removed.orEmpty()
        }
        val pending = if (removal.isEmpty()) {
            null
        } else {
            M3uRemovalRules.keep(
                previous = _pendingRemoval.value,
                removed = removal,
                proposedAtMillis = clock.nowMillis(),
                fingerprint = if (cleanRead) {
                    M3uRemovalRules.fingerprint(current + removal)
                } else {
                    // Impronta degli elenchi noti: descrive la segnalazione, non
                    // un indice letto adesso, e non è confermabile.
                    M3uRemovalRules.fingerprint(known)
                },
                // Avviso "indice corto": la stessa diagnosi di [M3uIndexIntegrity]
                // applicata all'elenco complessivo, così anche un indice svuotato
                // per intero lo dice a chi deve confermare.
                //
                // Il confronto è fra l'indice letto e quello che la **copia**
                // diceva contenere (senza le liste in attesa): se lo si facesse
                // contro gli elenchi noti, che al riavvio possono essere una
                // ricostruzione, il semplice riavvio farebbe apparire "corto" un
                // indice che non è cambiato.
                suspect = M3uIndexIntegrity.shrunk(
                    previous = snapshot?.entries?.values.orEmpty().flatten(),
                    current = current.toList(),
                    answered = true,
                ),
                // Solo una lettura pulita produce una verifica confermabile.
                verifiedNow = cleanRead,
            )
        }
        // Liste confermate che l'indice contiene di nuovo: rientrano nel
        // catalogo con lo stato che avevano (la riga non è mai stata toccata,
        // quindi una lista spenta resta spenta).
        if (cleanRead) markReturnedToIndex(confirmed, current)
        val held = pending?.removed.orEmpty().toSet()
        // Le liste in attesa restano attive: la copia su disco è ancora valida e
        // togliere il catalogo prima della conferma sarebbe una rimozione di
        // fatto. Il registro è la sola fonte delle sorgenti
        // ([EncryptedSourceStore]), quindi le si aggiunge lì.
        val visible = LinkedHashSet(effective)
        visible += held
        // Si salva solo un elenco non ambiguo: uno sospetto o incompleto non
        // diventa la copia di domani, e la voce in dubbio conserva le liste di
        // ieri (così la lettura successiva confronta ancora con quelle).
        // La copia dell'indice serve a sapere **cosa l'indice conteneva**: tiene
        // quello appena letto e, per le liste in attesa di conferma, anche loro
        // (altrimenti al riavvio "conosciuto" perderebbe la lista sparita, e la
        // proposta non potrebbe più essere ricostruita né confrontata). Non è un
        // catalogo: le liste in attesa restano attive perché sono nei sorgenti,
        // non perché stiano in questa copia.
        val mapping = resolutions.associate { resolution ->
            val previousForEntry = snapshot?.entries?.get(resolution.entry).orEmpty()
            val base = if (resolution.entry in suspicious) {
                (previousForEntry + resolution.playlists).distinct()
            } else {
                resolution.playlists
            }
            resolution.entry to (base + held).distinct()
        }.filterValues { it.isNotEmpty() }
        // Il contatore delle letture sospette serve solo a documentare quante
        // volte di fila lo stesso elenco corto è stato visto: non fa più scattare
        // nessuna accettazione automatica.
        val suspiciousCounts = resolutions.mapNotNull { resolution ->
            val previousCount = previousSuspicious[resolution.entry] ?: 0
            val inDoubt = resolution.entry in suspicious
            when {
                inDoubt -> resolution.entry to (previousCount + 1)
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
        withContext(io) {
            removalStore?.save(pending ?: M3uRemovalRules.Pending())
        }
        // L'intenzione è "rimuovere queste liste"; l'esito si legge dal salvataggio
        // (una proposta vuota cancella il file). Così un file che non si è potuto
        // scrivere non lascia in memoria una conferma che al prossimo avvio non
        // esisterebbe.
        _pendingRemoval.value = withContext(io) {
            removalStore?.save(pending ?: M3uRemovalRules.Pending())
        }
        // Da qui la proposta descrive **questa** lettura: una conferma che sta
        // già rileggendo l'indice deve sapere che è cambiato tutto.
        indexGeneration += 1
        if (cleanRead) lastResolvedAtMillis = clock.nowMillis()
        val previous = registry.playlists()
        // Con una lettura pulita l'elenco scritto è esattamente quello letto
        // (le rimozioni in attesa restano fuori dall'indice **conosciuto** e
        // vengono aggiunte a parte al catalogo): così un indice svuotato per
        // scelta non resta bloccato, e le liste in attesa non si confondono con
        // quelle davvero presenti. Negli altri casi si tiene tutto il noto.
        if (cleanRead) {
            registry.replaceResolved(visible.toList())
        } else {
            registry.update(visible.toList())
        }
        return syncConfirmedRemovals() || registry.playlists() != previous
    }

    /**
     * Dichiara nel Log che la risoluzione dell'indice non è riuscita per un
     * motivo inatteso (non un errore di rete già descritto da `prepare`).
     *
     * Esiste perché un'eccezione non gestita veniva inghiottita in silenzio: le
     * liste restavano quelle di prima e l'utente vedeva solo "Aggiorna catalogo"
     * che non cambiava niente, senza nessuna riga che dicesse perché.
     */
    fun reportIndexFailure(message: String) {
        _indexError.value = message
    }

    /**
     * Rilegge la proposta di rimozione salvata (per esempio all'avvio, prima
     * della prima risoluzione). Non scarica e non decide: pubblica quello che
     * c'è, così Log e Impostazioni lo mostrano subito.
     */
    suspend fun loadPendingRemoval() {
        val store = removalStore ?: return
        _pendingRemoval.value = withContext(io) { store.load() }
        restoreConfirmedRemovals()
    }

    /** Riporta nel registro le liste la cui uscita dall'indice è confermata. */
    private suspend fun restoreConfirmedRemovals() {
        val store = removalStore ?: return
        val removed = withContext(io) { store.loadConfirmed() }
        registry.markConfirmedRemoved(removed.urls)
    }

    /**
     * [urls] tornano nell'indice: escono dai confermati e rientrano nel catalogo
     * con lo stato abilitato o disabilitato che avevano.
     */
    private suspend fun markReturnedToIndex(confirmed: List<String>, current: Collection<String>) {
        val store = removalStore ?: return
        if (confirmed.isEmpty()) return
        val back = confirmed.filter { url -> current.any { it.trim() == url } }
        if (back.isEmpty()) return
        val stored = withContext(io) { store.loadConfirmed() }
        val remaining = M3uRemovalRules.clearRemoved(stored.urls, back)
        withContext(io) {
            store.saveConfirmed(
                M3uRemovalRules.Removed(urls = remaining, removedAtMillis = stored.removedAtMillis),
            )
        }
        registry.markConfirmedRemoved(remaining)
    }

    /**
     * Toglie dal registro le liste la cui uscita dall'indice è confermata e che
     * una risoluzione non ha rimesso (non sono tornate). Torna `true` se
     * l'elenco è cambiato, così la UI sa che deve ricaricare.
     */
    private fun syncConfirmedRemovals(): Boolean {
        val confirmed = registry.confirmedRemovedLists()
        if (confirmed.isEmpty()) return false
        val current = registry.playlists()
        if (current.isEmpty()) return false
        val held = confirmed.toHashSet()
        val kept = current.filter { it !in held }
        if (kept.size == current.size) return false
        registry.replaceResolved(kept)
        return true
    }

    /** Indirizzi delle liste confermate fuori indice (mai mostrati, solo confronti). */
    fun removedListUrls(): List<String> = registry.confirmedRemovedLists()

    /** Liste confermate fuori indice: righe da mostrare in "Non più nell'indice". */
    fun removedNames(): List<String> =
        registry.confirmedRemovedLists().map { Sources.fileNameOf(it) }.distinct().sorted()

    /**
     * Conferma la rimozione delle liste esaminate: vale **solo** per la proposta
     * con quell'impronta. Se l'indice è cambiato nel frattempo la conferma non
     * si applica (`Stale`) e serve una nuova verifica.
     *
     * Cosa tocca: l'elenco delle liste conosciute (le confermate escono dal
     * catalogo). Cosa **non** tocca: la copia su disco della lista, lo storico
     * delle date, preferiti e avanzamento, l'interruttore "Mostra". Una lista
     * riabilitata in futuro riprende il suo stato salvato.
     */
    suspend fun confirmRemoval(fingerprint: String): RemovalAction {
        val store = removalStore ?: return RemovalAction.Unavailable("nessuna proposta")
        // Un gesto alla volta: una seconda pressione mentre la rilettura è in
        // corso non deve accodarsi e applicare al posto della prima.
        if (!confirmationGate.tryLock()) return RemovalAction.Busy
        try {
            return confirmRemovalLocked(store, fingerprint)
        } finally {
            confirmationGate.unlock()
        }
    }

    private suspend fun confirmRemovalLocked(
        store: M3uRemovalStore,
        fingerprint: String,
    ): RemovalAction {
        val pending = withContext(io) { store.load() } ?: return RemovalAction.NothingPending
        // Una proposta senza lettura pulita non è una domanda: non c'è un
        // contenuto esaminato a cui legare l'OK.
        if (!M3uRemovalRules.canConfirm(pending)) {
            return RemovalAction.Stale(RemovalAction.Stale.Reason.UnverifiedLapse)
        }
        // Impronta diversa da quella mostrata: l'anteprima non è più questa.
        if (!M3uRemovalRules.matches(pending, fingerprint)) {
            return RemovalAction.Stale(RemovalAction.Stale.Reason.Changed)
        }
        // L'indice si rilegge **sempre**, anche se il catalogo è stato aggiornato
        // un secondo prima: l'impronta salvata è un'istantanea, e l'OK vale solo
        // se quello che si toglie non c'è più in una risposta di adesso.
        val entries = registry.entries()
        val generation = indexGeneration
        val recheck = recheckIndex(entries)
        if (recheck !is Recheck.Read) {
            return RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable)
        }
        return mutex.withLock {
            // Concorrenza: se durante la richiesta sono cambiati l'indice o la
            // configurazione, la conferma riguardava un altro stato.
            if (indexGeneration != generation || registry.entries() != entries) {
                return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Superseded)
            }
            // Proposta annullata (o sostituita) mentre si rileggeva: la conferma
            // riguardava una proposta che non c'è più.
            val current = withContext(io) { store.load() }
                ?: return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Superseded)
            if (current != pending) return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Superseded)
            if (!M3uRemovalRules.canConfirm(current)) {
                return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.UnverifiedLapse)
            }
            if (!M3uRemovalRules.matches(current, fingerprint)) {
                return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Changed)
            }
            // Una lista tornata nell'indice non è più "sparita": la proposta è da
            // rivedere, non da applicare.
            if (current.removed.any { it in recheck.current }) {
                return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Returned)
            }
            // Impronta calcolata adesso sullo stesso contenuto: se non è quella
            // esaminata, l'indice è cambiato.
            val fresh = M3uRemovalRules.fingerprint(recheck.current + current.removed)
            if (fresh != current.fingerprint) {
                return@withLock RemovalAction.Stale(RemovalAction.Stale.Reason.Changed)
            }
            apply(current, store)
        }
    }

    /**
     * "Riprova": rilegge l'indice e, se la proposta è ancora valida, la rende di
     * nuovo **verificata** — senza applicare niente. La rimozione richiede poi un
     * secondo OK esplicito, perché è l'unico gesto che toglie liste dal catalogo.
     */
    suspend fun reverifyRemoval(): RemovalReverification {
        val store = removalStore ?: return RemovalReverification.Unavailable("nessuna proposta")
        val pending = withContext(io) { store.load() } ?: return RemovalReverification.NothingPending
        if (!M3uRemovalRules.canConfirm(pending)) {
            return RemovalReverification.Refused(RemovalAction.Stale.Reason.UnverifiedLapse)
        }
        val entries = registry.entries()
        val generation = indexGeneration
        val recheck = recheckIndex(entries)
        if (recheck !is Recheck.Read) {
            return RemovalReverification.Refused(RemovalAction.Stale.Reason.Unreadable)
        }
        return mutex.withLock {
            if (indexGeneration != generation || registry.entries() != entries) {
                return@withLock RemovalReverification.Refused(RemovalAction.Stale.Reason.Superseded)
            }
            val current = withContext(io) { store.load() }
                ?: return@withLock RemovalReverification.Refused(RemovalAction.Stale.Reason.Superseded)
            if (current != pending) {
                return@withLock RemovalReverification.Refused(RemovalAction.Stale.Reason.Superseded)
            }
            if (current.removed.any { it in recheck.current }) {
                return@withLock RemovalReverification.Refused(RemovalAction.Stale.Reason.Returned)
            }
            val fresh = M3uRemovalRules.fingerprint(recheck.current + current.removed)
            if (fresh != current.fingerprint) {
                return@withLock RemovalReverification.Refused(RemovalAction.Stale.Reason.Changed)
            }
            // Solo la verifica si rinnova: nessuna lista esce dal catalogo.
            val refreshed = current.copy(fingerprint = fresh, unverified = false)
            withContext(io) { store.save(refreshed) }
            _pendingRemoval.value = refreshed
            RemovalReverification.Verified(current.removed.map { Sources.fileNameOf(it) })
        }
    }

    /** Esito della rilettura dell'indice prima di applicare una rimozione. */
    private sealed interface Recheck {
        /** Rilettura riuscita e **certa**: [current] è quello che l'indice contiene. */
        data class Read(val current: Set<String>) : Recheck

        /** Rilettura fallita (rete, contenuto non valido o incompleto). */
        data object Unreadable : Recheck
    }

    /**
     * Rilegge l'indice **senza** toccare catalogo, proposta salvata o copia su
     * disco: serve solo a sapere se quello che si vuole togliere non c'è più.
     *
     * Non passa dal mutex: [prepare] non lo prende mentre scarica, e la conferma
     * non deve tenere fermo il catalogo (né il catalogo la conferma).
     */
    private suspend fun recheckIndex(entries: List<String>): Recheck {
        if (entries.isEmpty()) {
            lastRecheckProblem = "nessun indirizzo configurato per l'indice"
            return Recheck.Unreadable
        }
        val current = LinkedHashSet<String>()
        // Il risultato vale come "quello che l'indice contiene" solo se **tutte**
        // le voci hanno dato una risposta certa: una voce muta renderebbe
        // "sparita" ogni sua lista.
        var allCertain = true
        var problem: String? = null
        for (entry in entries) {
            val outcome = when (val fetched = client.fetchText(entry)) {
                is M3uTextResult.Success -> {
                    if (M3uIndex.looksLikePlaylist(fetched.text)) {
                        current += entry
                        true
                    } else {
                        when (val index = M3uIndex.parse(fetched.text)) {
                            is M3uIndexResult.Success -> when {
                                // Troncato o righe non valide: ha risposto, ma non
                                // è una risposta certa. Le righe lette si tengono
                                // (servono a capire cosa è cambiato), però da qui
                                // non si toglie niente.
                                index.warning != null -> {
                                    current += index.urls
                                    problem = problem ?: index.warning.message
                                    false
                                }
                                // Indice completo; se è troncato per numero di
                                // righe `complete` è falso: stessa cautela.
                                else -> {
                                    current += index.urls
                                    if (!index.complete) {
                                        problem = problem ?: M3uIndexFailure.TRUNCATED.message
                                    }
                                    index.complete
                                }
                            }
                            is M3uIndexResult.Failure -> {
                                // Un indice leggibile e **certamente** vuoto è una
                                // risposta: non aggiunge niente e vale come certa.
                                if (!index.reason.isDeliberatelyEmpty) {
                                    problem = problem ?: index.reason.message
                                }
                                index.reason.isDeliberatelyEmpty
                            }
                        }
                    }
                }
                // Rete giù per quella voce: non si sa cosa contiene.
                is M3uTextResult.Failure -> {
                    problem = problem ?: fetched.error.message
                    false
                }
            }
            if (!outcome) allCertain = false
        }
        // Il motivo per cui la rilettura non vale: senza, un rifiuto è un "no"
        // senza spiegazione (rete? contenuto? indice troppo grande?).
        lastRecheckProblem = if (allCertain) null else problem
        AppLog.info(
            "Indice M3U: rilettura voci=${entries.size} " +
                (if (allCertain) "riuscita" else "fallita: $problem"),
        )
        return if (allCertain) Recheck.Read(current) else Recheck.Unreadable
    }

    /** Applica una proposta già verificata (dentro il mutex, dopo la rilettura). */
    private suspend fun apply(pending: M3uRemovalRules.Pending, store: M3uRemovalStore): RemovalAction {
        // Applica: il registro non contiene più quelle liste. Con un registro
        // ancora vuoto non c'è niente da togliere (e non si deve inventare).
        val known = registry.playlists()
        val remaining = known.filter { it !in pending.removed.toSet() }
        if (known.isNotEmpty()) registry.replaceResolved(remaining)
        // Da qui in poi le liste sono "Non più nell'indice": la riga resta, con
        // copia, storico, preferiti e interruttore. Il registro le tiene fuori
        // dal catalogo anche dopo un riavvio.
        val stored = withContext(io) { store.loadConfirmed() }
        val merged = M3uRemovalRules.addRemoved(stored.urls, pending.removed)
        withContext(io) {
            store.saveConfirmed(
                M3uRemovalRules.Removed(urls = merged, removedAtMillis = clock.nowMillis()),
            )
        }
        registry.markConfirmedRemoved(merged)
        withContext(io) { store.save(M3uRemovalRules.Pending()) }
        _pendingRemoval.value = null
        return RemovalAction.Applied(pending.removed.size)
    }

    /**
     * Annulla la proposta **senza** toccare le liste: la verifica verrà rifatta
     * alla prossima lettura completa. Serve a togliere di mezzo una proposta
     * sbagliata (per esempio un indice servito per metà) senza confermarla.
     */
    suspend fun dismissRemoval() = mutex.withLock {
        withContext(io) { removalStore?.save(M3uRemovalRules.Pending()) }
        _pendingRemoval.value = null
    }

    /** Nomi dei file delle liste in attesa, per Log e interfaccia (mai indirizzi). */
    fun pendingRemovalNames(): List<String> =
        _pendingRemoval.value?.removed.orEmpty().map { Sources.fileNameOf(it) }.sorted()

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
        // Rimozione da confermare: è uno stato diverso dall'errore (non è un
        // guasto, è una domanda per l'utente) e ha la sua riga, con i nomi.
        // Se la proposta non è verificabile (ultima lettura non pulita) la riga
        // resta, ma dice che la verifica non è disponibile adesso: non promette
        // una conferma che non si potrebbe dare.
        val pending = _pendingRemoval.value
        if (pending != null && !pending.isEmpty()) {
            val names = pending.removed.map { Sources.fileNameOf(it) }
            rows += M3uErrorRow(
                sourceId = REMOVAL_SOURCE_ID,
                title = REMOVAL_ROW_TITLE,
                message = if (pending.unverified) {
                    M3uRemovalRules.unverifiedMessage(names)
                } else {
                    M3uRemovalRules.logMessage(names, suspect = pending.suspect)
                },
            )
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
            // La proposta di rimozione non è un errore con tentativi: c'è
            // finché c'è qualcosa da confermare.
            row.sourceId == REMOVAL_SOURCE_ID ||
                (row.sourceId != INDEX_SOURCE_ID &&
                    (retryAttempts[row.sourceId] ?: 0) >= retryDelaysMillis.size)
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
                            // Un indice letto ma inutilizzabile ha risposto: il
                            // guasto è nel contenuto, non nella rete.
                            errorWasNetwork = false,
                            // Solo un indice leggibile e **certamente** vuoto
                            // conta come risposta vera. Una pagina d'errore,
                            // un file troncato o un indice troppo grande non
                            // sono "vuoto per scelta": resta l'ultima copia.
                            answered = index.reason.isDeliberatelyEmpty,
                            emptyAnswer = index.reason.isDeliberatelyEmpty,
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
                errorWasNetwork = true,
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
        /**
         * La voce ha risposto con un indice **volutamente vuoto**: le liste di
         * prima restano nel registro finché non si conferma, ma non contano come
         * "ancora presenti nell'indice" quando si calcolano le rimozioni.
         */
        val emptyAnswer: Boolean = false,
        /** L'errore viene dalla rete (connessione, timeout, 5xx), non dal contenuto. */
        val errorWasNetwork: Boolean = false,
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
        val removedConfirmed = registry.confirmedRemovedLists()
        val kept = previous.filter { entry ->
            // Una voce la cui lista è uscita dall'indice con conferma non torna
            // "lista diretta": altrimenti `playlists()` la rimetterebbe nel
            // catalogo solo perché la sua copia è ancora su disco.
            if (entry in removedConfirmed) return@filter false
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

        /**
         * Identificativo della riga "liste rimosse da confermare": non è una
         * sorgente ma uno stato, e non è un errore dell'indice.
         */
        const val REMOVAL_SOURCE_ID = "removals"

        /** Titolo della riga delle liste in attesa di conferma. */
        const val REMOVAL_ROW_TITLE = "Liste non più nell'indice"

    }
}

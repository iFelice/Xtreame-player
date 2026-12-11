package it.felixvision.tv.data.m3u

import android.content.Context
import it.felixvision.tv.core.Clock
import it.felixvision.tv.core.FvpJson
import it.felixvision.tv.core.SystemClock
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Storico delle date di Novità, un file JSON per lista.
 *
 * Non è una cache della lista ma la **memoria di cosa è già stato visto**: non
 * scade, non si pota per anzianità e non si cancella da solo. Per questo
 * [applyRead] non butta mai via lo stato precedente quando la lettura è
 * dubbia: la decisione arriva da [M3uNoveltyRules], che in quel caso non
 * produce nessun nuovo stato.
 *
 * Il file è scritto in modo atomico (temporaneo + rinomina) come
 * [M3uCache]. Se il file è illeggibile non viene sovrascritto al primo
 * caricamento: viene rinominato in `<nome>.corrotto` e lo storico riparte
 * dalla conferma del primo caricamento.
 *
 * Non contiene indirizzi: solo identificativi già legati alla sorgente, date e
 * l'impronta di una lettura in sospeso. Niente credenziali, niente da cifrare.
 */
class M3uNoveltyStore(
    private val dir: File,
    private val json: Json = FvpJson,
    private val clock: Clock = SystemClock,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    constructor(
        context: Context,
        json: Json = FvpJson,
        clock: Clock = SystemClock,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(dir = context.filesDir, json = json, clock = clock, io = io)

    private val mutex = Mutex()

    /** Nome del file dello storico di [sourceId]: stabile e distinto per lista. */
    fun fileFor(sourceId: String): File {
        val safe = sourceId.lowercase().replace(Regex("[^a-z0-9._-]"), "_").take(40)
        val hash = sourceId.hashCode().toString(36)
        return File(dir, "m3u_novelty_${safe}_${hash}.json")
    }

    /** Storico salvato di [sourceId], `null` se non c'è o se è illeggibile. */
    suspend fun load(sourceId: String): M3uNoveltyState? = withContext(io) {
        mutex.withLock { readLocked(sourceId) }
    }

    /**
     * Cosa fare con la lettura [entryIds] della lista [sourceId]. Non scrive:
     * le decisioni che si applicano sono [M3uNoveltyRules.decideRead] con esito
     * `Seed`, `Apply`; le altre restano in mano all'utente.
     */
    suspend fun inspect(
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long = clock.nowMillis(),
    ): ReadDecision = withContext(io) {
        mutex.withLock {
            M3uNoveltyRules.decideRead(readLocked(sourceId), sourceId, entryIds, nowMillis)
        }
    }

    /**
     * Applica la lettura secondo [M3uNoveltyRules.decideRead] e salva **solo**
     * se la decisione è `Seed` o `Apply`. Nei casi dubbi (conferma, storico
     * pieno, orologio indietro) il file resta com'è e la decisione viene
     * restituita com'è, così l'interfaccia può mostrarla.
     */
    suspend fun applyRead(
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long = clock.nowMillis(),
    ): ReadDecision = withContext(io) {
        mutex.withLock {
            val decision = M3uNoveltyRules.decideRead(readLocked(sourceId), sourceId, entryIds, nowMillis)
            when (decision) {
                is ReadDecision.Seed -> writeLocked(
                    M3uNoveltyState(
                        sourceId = sourceId,
                        historyUpdatedAtMillis = nowMillis,
                        entries = decision.entries,
                        lastReadAtMillis = nowMillis,
                    ),
                )
                is ReadDecision.Apply -> writeLocked(decision.state)
                is ReadDecision.ConfirmFirstRead -> writeLocked(
                    M3uNoveltyState(
                        sourceId = sourceId,
                        historyUpdatedAtMillis = nowMillis,
                        awaitingFirstRead = true,
                        pending = decision.pending,
                    ),
                )
                is ReadDecision.ConfirmReduction -> writeLocked(
                    (readLocked(sourceId) ?: M3uNoveltyState(sourceId = sourceId))
                        .copy(pending = decision.pending),
                )
                is ReadDecision.Rejected, is ReadDecision.ClockBehind -> Unit
            }
            decision
        }
    }

    /**
     * Conferma la lettura in sospeso **solo** se il contenuto esaminato è ancora
     * quello proposto ([M3uNoveltyRules.applyConfirmation]): altrimenti non
     * scrive e restituisce [ConfirmDecision.Stale].
     */
    suspend fun confirm(
        sourceId: String,
        entryIds: List<String>,
        fingerprint: String,
        nowMillis: Long = clock.nowMillis(),
    ): ConfirmDecision = withContext(io) {
        mutex.withLock {
            val state = readLocked(sourceId) ?: return@withLock ConfirmDecision.Stale(
                PendingRead(nowMillis, entryIds.size, 0, entryIds.size, M3uNoveltyRules.fingerprint(entryIds)),
            )
            val decision = M3uNoveltyRules.applyConfirmation(state, entryIds, fingerprint, nowMillis)
            if (decision is ConfirmDecision.Applied) writeLocked(decision.state)
            decision
        }
    }

    /**
     * Riallinea lo storico dopo la correzione dell'ora: nessuna cancellazione,
     * nessuna data precedente modificata, solo `historyUpdatedAtMillis` portato a
     * [nowMillis] e le voci mai viste registrate con quella data.
     */
    suspend fun alignClock(
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long = clock.nowMillis(),
    ): ReadDecision = withContext(io) {
        mutex.withLock {
            val state = readLocked(sourceId) ?: return@withLock M3uNoveltyRules.decideFirstRead(
                sourceId,
                entryIds,
                nowMillis,
            )
            val decision = M3uNoveltyRules.alignClock(state, entryIds, nowMillis)
            if (decision is ReadDecision.Apply) writeLocked(decision.state)
            decision
        }
    }

    /**
     * Cosa succederebbe con un riallineamento, senza scrivere: serve al
     * messaggio di conferma ("N voci entrerebbero in Novità") e all'elenco
     * delle date salvate che risultano nel futuro.
     */
    suspend fun alignPreview(
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long = clock.nowMillis(),
    ): AlignPreview = withContext(io) {
        mutex.withLock {
            val state = readLocked(sourceId)
                ?: return@withLock AlignPreview(unseenIds = entryIds.distinct(), futureDates = emptyList())
            val know = state.entries.mapTo(HashSet()) { it.id }
            AlignPreview(
                unseenIds = entryIds.distinct().filterNot { it in know },
                futureDates = M3uNoveltyRules.futureDates(state, nowMillis),
            )
        }
    }

    /**
     * Copia messa da parte di uno storico illeggibile, `null` se non c'è.
     *
     * Serve a due cose: dire all'utente che lo storico è stato ritrovato
     * corrotto (invece di far finta che la lista sia nuova) e conservare il file
     * originale per l'ispezione. Non si cancella da solo.
     */
    fun corruptedCopy(sourceId: String): File? {
        val file = fileFor(sourceId)
        return File(file.parentFile, file.name + CORRUPTED_SUFFIX).takeIf { it.exists() }
    }

    /** Notizia da mostrare per una lista, `null` quando lo storico è in ordine. */
    suspend fun notice(sourceId: String): M3uNoveltyNotice? = withContext(io) {
        mutex.withLock {
            val state = readLocked(sourceId) ?: return@withLock null
            when {
                state.awaitingFirstRead || state.pending != null && state.entries.isEmpty() ->
                    M3uNoveltyNotice.FIRST_READ_CONFIRMATION
                state.pending != null -> M3uNoveltyNotice.REDUCTION_CONFIRMATION
                state.entries.size >= M3uNoveltyRules.MAX_TRACKED_ENTRIES -> M3uNoveltyNotice.FULL
                clock.nowMillis() < state.historyUpdatedAtMillis - M3uNoveltyRules.CLOCK_TOLERANCE_MILLIS ->
                    M3uNoveltyNotice.CLOCK_BEHIND
                // Dopo il riallineamento lo storico non è più bloccato, ma le date
                // scritte con l'orologio avanti restano nel futuro: vanno dette,
                // senza toccarle.
                M3uNoveltyRules.futureDates(state, clock.nowMillis()).isNotEmpty() ->
                    M3uNoveltyNotice.FUTURE_DATES
                else -> null
            }
        }
    }

    /**
     * Legge lo stato senza registrarne l'assenza: quando il file corrotto viene
     * trovato, viene messo da parte una volta sola così non si perde.
     */
    private fun readLocked(sourceId: String): M3uNoveltyState? {
        val file = fileFor(sourceId)
        if (!file.exists()) return null
        return try {
            val state = json.decodeFromString(M3uNoveltyState.serializer(), file.readText())
            if (state.version > M3uNoveltyState.VERSION) null else state
        } catch (_: Exception) {
            // Lo storico corrotto non si sovrascrive: si conserva per l'ispezione
            // e si riparte dalla conferma del primo caricamento.
            runCatching { file.renameTo(File(file.parentFile, file.name + CORRUPTED_SUFFIX)) }
            null
        }
    }

    private companion object {
        /** Suffisso della copia conservata di uno storico illeggibile. */
        const val CORRUPTED_SUFFIX: String = ".corrotto"
    }

    private fun writeLocked(state: M3uNoveltyState) {
        val file = fileFor(state.sourceId)
        val previous = if (file.exists()) file.readText() else null
        val encoded = json.encodeToString(M3uNoveltyState.serializer(), state)
        val temp = File(file.parentFile, file.name + ".tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(encoded.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            if (!temp.renameTo(file)) {
                // Rinomina non riuscita (file system senza sostituzione): si
                // ripristina il contenuto precedente invece di lasciare un
                // file a metà.
                previous?.let { file.writeText(it) }
                temp.delete()
            }
        } catch (_: Exception) {
            temp.delete()
        }
    }
}

/**
 * Anteprima di un riallineamento: [unseenIds] sono le voci che entrerebbero in
 * Novità con la data della conferma, [futureDates] le date già salvate che con
 * l'ora corretta risultano nel futuro (identificativo e millisecondi).
 */
data class AlignPreview(
    val unseenIds: List<String>,
    val futureDates: List<Pair<String, Long>>,
)

package it.felixvision.tv.data.m3u

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/**
 * Stato dello storico delle date di **una** lista: quali voci sono già state
 * viste, da quando, e se lo storico può accettare una nuova lettura.
 *
 * Il file è il contenuto dello storico, non una cache: non si rigenera da solo e
 * non si pota per anzianità. Cancellarlo riporta la lista al primo avvio (tutto
 * vecchio, nessuna novità), quindi non lo cancella nessuno. [version] serve a
 * riconoscere un formato futuro e a **non** sovrascriverlo.
 */
@Serializable
data class M3uNoveltyState(
    val version: Int = VERSION,
    val sourceId: String = "",
    /** Millisecondi del più recente stato applicato: serve al controllo dell'orologio. */
    val historyUpdatedAtMillis: Long = 0L,
    /** Voci note, in ordine di primo avvistamento (l'ultima è la più recente). */
    val entries: List<M3uNoveltyEntry> = emptyList(),
    /** Voci note ma non più presenti nell'ultima lettura applicata. */
    val missing: List<String> = emptyList(),
    /** Ultima lettura completa applicata: serve a riferire la conferma a quel contenuto. */
    val lastReadAtMillis: Long = 0L,
    /** Vero finché la prima lettura non è stata confermata (lista corta o lista vuota). */
    val awaitingFirstRead: Boolean = false,
    /** Lettura sospesa in attesa di conferma, `null` quando non c'è. */
    val pending: PendingRead? = null,
) {

    companion object {
        /** Versione del formato scritto da questa app. */
        const val VERSION: Int = 1
    }
}

/**
 * Una voce nota: identificativo, prima volta vista e ultima volta vista.
 *
 * [baseline] dice se la voce c'era già alla **prima** lettura della lista. Non è
 * un dettaglio: una voce della baseline non ha una data di primo avvistamento nel
 * senso di Novità (non "è comparsa" davanti all'utente), quindi non è idonea e
 * non riceve una data inventata per l'ordinamento delle categorie. La data grezza
 * di [firstSeenAtMillis] serve solo a sapere quando è stato scritto lo storico.
 */
@Serializable
data class M3uNoveltyEntry(
    val id: String,
    val firstSeenAtMillis: Long,
    val lastSeenAtMillis: Long,
    val baseline: Boolean = false,
)

/**
 * Lettura in attesa di conferma: si applica **solo** se è ancora lei quando
 * l'utente conferma. Se nel frattempo è arrivata una lettura diversa, la
 * conferma si riferisce a un contenuto che non c'è più e va rifatta.
 */
@Serializable
data class PendingRead(
    val readAtMillis: Long,
    val total: Int,
    val known: Int,
    val unseen: Int,
    /** SHA-256 degli identificativi ordinati: la stessa lista dà la stessa impronta. */
    val fingerprint: String,
)

/** Cosa fare con una nuova lettura della lista. */
sealed interface ReadDecision {

    /**
     * Prima lettura con abbastanza voci: si crea la baseline. Tutte le voci sono
     * note, nessuna ha una data di primo avvistamento: niente Novità.
     */
    data class Seed(val entries: List<M3uNoveltyEntry>) : ReadDecision

    /** Prima lettura corta o vuota: serve una conferma esplicita su questo contenuto. */
    data class ConfirmFirstRead(val pending: PendingRead) : ReadDecision

    /**
     * Lettura normale: [noveltyIds] sono le voci davvero nuove, con la data di
     * questo avvistamento.
     */
    data class Apply(
        val state: M3uNoveltyState,
        val noveltyIds: List<String>,
    ) : ReadDecision

    /** Riduzione sospetta: serve una conferma esplicita su questo contenuto. */
    data class ConfirmReduction(
        val pending: PendingRead,
        val currentCount: Int,
        val previousCount: Int,
    ) : ReadDecision

    /** Lo storico è pieno: non si scrive niente e resta lo stato precedente. */
    data class Rejected(val reason: String) : ReadDecision

    /** L'orologio della TV è indietro rispetto allo storico: non si tocca niente. */
    data class ClockBehind(
        val nowMillis: Long,
        val historyUpdatedAtMillis: Long,
    ) : ReadDecision
}

/** Esito della conferma di una lettura sospesa. */
sealed interface ConfirmDecision {

    /** La conferma è valida: il nuovo stato va salvato così com'è. */
    data class Applied(
        val state: M3uNoveltyState,
        val noveltyIds: List<String>,
    ) : ConfirmDecision

    /**
     * La lista è cambiata dopo la lettura esaminata: la conferma non si applica
     * e la verifica va rifatta sul contenuto nuovo.
     */
    data class Stale(val pending: PendingRead) : ConfirmDecision

    /** Storico pieno: la conferma è valida ma non c'è posto, quindi non si scrive. */
    data class Full(val message: String) : ConfirmDecision
}

/** Stato per l'interfaccia o per il Log: perché una lista non aggiorna lo storico. */
enum class M3uNoveltyNotice {

    /** Prima lettura corta o vuota, in attesa di conferma. */
    FIRST_READ_CONFIRMATION,

    /** Riduzione sospetta, in attesa di conferma. */
    REDUCTION_CONFIRMATION,

    /** Lo storico è pieno: nessuna scrittura. */
    FULL,

    /** Orologio della TV indietro: nessuna scrittura. */
    CLOCK_BEHIND,

    /**
     * Storico non più bloccato, ma con date registrate da un orologio avanti che
     * restano nel futuro. Non si correggono: si segnalano finché il tempo non le
     * raggiunge.
     */
    FUTURE_DATES,

    /** Lo storico è illeggibile: serve un nuovo primo caricamento confermato. */
    UNREADABLE,
}

/**
 * Regole dello storico, pure e senza disco: ricevono lo stato precedente e la
 * lettura, e dicono cosa fare.
 *
 * Le regole nascono da tre vincoli:
 *
 * 1. **Identità prima di tutto**: una voce già nota non ridiventa nuova, mai. Il
 *    confronto è fra insiemi di identificativi, non fra timestamp: due letture
 *    possono cadere nello stesso secondo, e un orologio spostato non deve
 *    cambiare la storia.
 * 2. **Il dubbio non scrive**: prima lettura corta, riduzione sospetta e orologio
 *    indietro non aggiornano niente; chiedono una conferma legata al contenuto
 *    esaminato ([PendingRead.fingerprint]), così una lista cambiata nel frattempo
 *    non viene approvata per sbaglio.
 * 3. **Il pieno non pota**: raggiunto [MAX_TRACKED_ENTRIES] lo stato resta com'è.
 *    Potare per fare posto riporterebbe come nuove voci conosciute.
 *
 * Gli identificativi sono quelli **già legati alla sorgente**
 * ([it.felixvision.tv.data.sources.SourceIds.scoped]): due liste possono avere
 * la stessa voce e devono restare indipendenti.
 */
object M3uNoveltyRules {

    /**
     * Sotto questa soglia la prima lettura non crea la baseline: una lista
     * appena popolata o letta a metà non deve diventare "la verità". Non è un
     * errore, è una conferma in più.
     */
    const val MIN_FIRST_READ_ENTRIES: Int = 3

    /** Riduzione sospetta: meno della metà delle voci dell'ultima lettura applicata. */
    const val SUSPICIOUS_REDUCTION_NUMERATOR: Int = 1
    const val SUSPICIOUS_REDUCTION_DENOMINATOR: Int = 2

    /**
     * Tetto dello storico per lista. Oltre questo numero nessuna scrittura: uno
     * storico troncato non è accettabile, perché le voci potate tornerebbero
     * nuove. Con liste reali (poche migliaia di voci) è molto lontano.
     */
    const val MAX_TRACKED_ENTRIES: Int = 20_000

    /**
     * Tolleranza dell'orologio: uno scarto di pochi secondi (o un salvataggio
     * appena precedente) non è "TV indietro".
     */
    const val CLOCK_TOLERANCE_MILLIS: Long = 60_000L

    /** Vero quando la lettura è sospetta rispetto alle voci già presenti. */
    fun isSuspiciousReduction(previousCount: Int, currentCount: Int): Boolean {
        if (previousCount <= 0) return false
        return currentCount * SUSPICIOUS_REDUCTION_DENOMINATOR <
            previousCount * SUSPICIOUS_REDUCTION_NUMERATOR
    }

    /**
     * Cosa fare con la lettura degli [entryIds] al momento [nowMillis].
     *
     * [state] è lo stato precedente, `null` quando la lista non è mai stata letta
     * (o quando il file era illeggibile: [unreadable] lo distingue).
     */
    fun decideRead(
        state: M3uNoveltyState?,
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long,
    ): ReadDecision {
        val current = entryIds.distinct()
        val previous = state
        if (previous == null) {
            return decideFirstRead(sourceId, current, nowMillis)
        }
        if (previous.historyUpdatedAtMillis > 0L &&
            nowMillis < previous.historyUpdatedAtMillis - CLOCK_TOLERANCE_MILLIS
        ) {
            return ReadDecision.ClockBehind(nowMillis, previous.historyUpdatedAtMillis)
        }
        val pending = pendingRead(current, previous, nowMillis)
        val previousCount = knownCount(previous)
        val know = previous.entries.mapTo(HashSet()) { it.id }
        val novelty = current.filterNot { it in know }
        // Il pieno viene prima dei dubbi: con lo storico al tetto nessuna
        // scrittura è possibile, e chiedere una conferma che non si potrebbe
        // applicare sarebbe un vicolo cieco.
        if (previousCount + novelty.size > MAX_TRACKED_ENTRIES) {
            return ReadDecision.Rejected(
                "Storico pieno ($previousCount voci note, ${novelty.size} nuove): " +
                    "nessuna scrittura. Lo storico non viene potato per non far " +
                    "ricomparire come nuove voci già conosciute.",
            )
        }
        // Una conferma in sospeso non si applica da sola: ogni lettura nuova
        // sostituisce la proposta e resta in attesa.
        if (previous.pending != null) {
            return ReadDecision.ConfirmReduction(pending, current.size, previousCount)
        }
        if (isSuspiciousReduction(previousCount, current.size)) {
            return ReadDecision.ConfirmReduction(pending, current.size, previousCount)
        }
        return ReadDecision.Apply(applyRead(previous, current, novelty, nowMillis), novelty)
    }

    /** Prima lettura: baseline se la lista è abbastanza grande, altrimenti conferma. */
    fun decideFirstRead(
        sourceId: String,
        entryIds: List<String>,
        nowMillis: Long,
    ): ReadDecision {
        val current = entryIds.distinct()
        val pending = PendingRead(
            readAtMillis = nowMillis,
            total = current.size,
            known = 0,
            unseen = current.size,
            fingerprint = fingerprint(current),
        )
        if (current.size < MIN_FIRST_READ_ENTRIES) {
            return ReadDecision.ConfirmFirstRead(pending)
        }
        val seeded = current.map { id ->
            M3uNoveltyEntry(
                id = id,
                firstSeenAtMillis = nowMillis,
                lastSeenAtMillis = nowMillis,
                baseline = true,
            )
        }
        return ReadDecision.Seed(seeded)
    }

    /**
     * Applica la conferma a una lettura esaminata. [confirmedFingerprint] è
     * l'impronta che l'interfaccia ha mostrato all'utente: se non è più quella
     * dello stato in sospeso, la conferma è scaduta.
     *
     * Regola per le voci **mai viste** di una riduzione confermata: entrano
     * nella storia **e** in Novità, con la data della lettura confermata. La
     * conferma dice "la riduzione è voluta", non "tutto dentro è vecchio".
     */
    fun applyConfirmation(
        state: M3uNoveltyState,
        entryIds: List<String>,
        confirmedFingerprint: String,
        nowMillis: Long,
    ): ConfirmDecision {
        val pending = state.pending
            ?: return ConfirmDecision.Stale(
                PendingRead(nowMillis, entryIds.size, knownCount(state), entryIds.size, fingerprint(entryIds)),
            )
        if (pending.fingerprint != confirmedFingerprint) return ConfirmDecision.Stale(pending)
        // La lista può essere cambiata dopo la proposta: si ricontrolla il contenuto.
        if (fingerprint(entryIds) != pending.fingerprint) return ConfirmDecision.Stale(pending)
        val current = entryIds.distinct()
        // Conferma della **prima** lettura: non è una riduzione ma una lista
        // corta o vuota che diventa la baseline. Nessuna voce è una novità,
        // altrimenti una lista appena aggiunta farebbe un'ondata di "nuovo".
        if (state.awaitingFirstRead && state.entries.isEmpty()) {
            return applyFirstReadConfirmation(state, current, nowMillis)
        }
        val know = state.entries.mapTo(HashSet()) { it.id }
        val novelty = current.filterNot { it in know }
        if (knownCount(state) + novelty.size > MAX_TRACKED_ENTRIES) {
            // Storico pieno: la conferma è buona, ma non c'è posto. Dirlo con
            // `Stale` farebbe rifare la verifica all'infinito.
            return ConfirmDecision.Full(
                "Storico pieno: la conferma non registra ${novelty.size} voci nuove. " +
                    "Lo storico non viene potato.",
            )
        }
        return ConfirmDecision.Applied(applyRead(state, current, novelty, nowMillis), novelty)
    }

    /**
     * Basale creata dopo la conferma di una prima lettura corta o vuota: tutte
     * le voci sono note con la stessa data e nessuna entra in Novità. È lo
     * stesso esito di [decideFirstRead], senza il limite minimo di voci.
     */
    private fun applyFirstReadConfirmation(
        state: M3uNoveltyState,
        current: List<String>,
        nowMillis: Long,
    ): ConfirmDecision.Applied {
        val entries = current.map { id ->
            M3uNoveltyEntry(
                id = id,
                firstSeenAtMillis = nowMillis,
                lastSeenAtMillis = nowMillis,
                baseline = true,
            )
        }
        return ConfirmDecision.Applied(
            state.copy(
                entries = entries,
                missing = emptyList(),
                historyUpdatedAtMillis = maxOf(state.historyUpdatedAtMillis, nowMillis),
                lastReadAtMillis = nowMillis,
                awaitingFirstRead = false,
                pending = null,
            ),
            noveltyIds = emptyList(),
        )
    }

    /**
     * Riallineamento dopo la correzione dell'ora: non cancella niente e non tocca
     * le date già salvate. Le voci mai viste diventano note con la data del
     * riallineamento e sono restituite come novità, così l'interfaccia può dire
     * prima quante sarebbero.
     */
    fun alignClock(
        state: M3uNoveltyState,
        entryIds: List<String>,
        nowMillis: Long,
    ): ReadDecision {
        val current = entryIds.distinct()
        val know = state.entries.mapTo(HashSet()) { it.id }
        val novelty = current.filterNot { it in know }
        if (knownCount(state) + novelty.size > MAX_TRACKED_ENTRIES) {
            return ReadDecision.Rejected(
                "Storico pieno: il riallineamento non registra ${novelty.size} voci " +
                    "nuove. Lo storico non viene potato.",
            )
        }
        val aligned = applyRead(state, current, novelty, nowMillis)
        // Il riallineamento esiste per togliere di mezzo l'ora sbagliata: il
        // riferimento passa all'ora corretta, altrimenti ogni lettura successiva
        // resterebbe ferma dallo stesso controllo e la lista non si sbloccherebbe
        // mai. Le date delle voci non si toccano: quelle nel futuro restano
        // segnalate finché l'orologio non le raggiunge.
        return ReadDecision.Apply(aligned.copy(historyUpdatedAtMillis = nowMillis), novelty)
    }

    /**
     * Date già salvate che, con l'ora corretta, risultano nel futuro. Non si
     * correggono: si segnalano, perché sono state registrate con un orologio
     * sbagliato e l'utente deve saperlo.
     *
     * Si guarda il **primo** avvistamento, non l'ultimo: è la data che ordina le
     * voci e che decide l'idoneità a Novità, ed è l'unica che nessuna lettura
     * successiva riscrive. L'ultimo avvistamento, per definizione, cambia a ogni
     * lettura con l'ora corrente.
     */
    fun futureDates(state: M3uNoveltyState, nowMillis: Long): List<Pair<String, Long>> {
        val limit = nowMillis + CLOCK_TOLERANCE_MILLIS
        return state.entries
            .filter { it.firstSeenAtMillis > limit }
            .map { it.id to it.firstSeenAtMillis }
    }

    /**
     * Impronta del contenuto esaminato: stessa lista di identificativi, stessa
     * impronta, indipendentemente dall'ordine. Serve a legare una conferma al
     * contenuto che l'utente ha visto.
     */
    fun fingerprint(entryIds: List<String>): String {
        val text = entryIds.distinct().sorted().joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { byte -> (byte.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    /** Voci note dell'ultima lettura applicata. */
    fun knownCount(state: M3uNoveltyState): Int = state.entries.size

    /** Voci nuove di una decisione [ReadDecision.Apply], per l'interfaccia. */
    fun noveltyIds(decision: ReadDecision): List<String> = when (decision) {
        is ReadDecision.Apply -> decision.noveltyIds
        else -> emptyList()
    }

    private fun pendingRead(
        current: List<String>,
        state: M3uNoveltyState,
        nowMillis: Long,
    ): PendingRead {
        val know = state.entries.mapTo(HashSet()) { it.id }
        return PendingRead(
            readAtMillis = nowMillis,
            total = current.size,
            known = current.count { it in know },
            unseen = current.count { it !in know },
            fingerprint = fingerprint(current),
        )
    }

    private fun applyRead(
        previous: M3uNoveltyState,
        current: List<String>,
        novelty: List<String>,
        nowMillis: Long,
    ): M3uNoveltyState {
        // La lettura accettata consuma comunque l'eventuale conferma in sospeso:
        // altrimenti ogni lettura successiva resterebbe "in attesa".
        val currentSet = current.toHashSet()
        val updated = ArrayList<M3uNoveltyEntry>(previous.entries.size + novelty.size)
        // Ordine di primo avvistamento: le voci nuove vanno in fondo, così lo
        // storico resta leggibile e confrontabile fra una lettura e l'altra.
        for (entry in previous.entries) {
            if (entry.id in currentSet) {
                updated += entry.copy(lastSeenAtMillis = nowMillis)
            } else {
                updated += entry
            }
        }
        for (id in novelty) {
            // Comparsa dopo la baseline: è l'unica che può essere una novità.
            updated += M3uNoveltyEntry(
                id = id,
                firstSeenAtMillis = nowMillis,
                lastSeenAtMillis = nowMillis,
                baseline = false,
            )
        }
        val missing = previous.missing.toMutableList()
        for (entry in previous.entries) {
            if (entry.id !in currentSet && entry.id !in missing) missing += entry.id
        }
        missing.removeAll { it in currentSet }
        return previous.copy(
            entries = updated,
            missing = missing,
            historyUpdatedAtMillis = maxOf(previous.historyUpdatedAtMillis, nowMillis),
            lastReadAtMillis = nowMillis,
            awaitingFirstRead = false,
            pending = null,
        )
    }
}

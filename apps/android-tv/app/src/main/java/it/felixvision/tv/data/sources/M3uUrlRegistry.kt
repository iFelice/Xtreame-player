package it.felixvision.tv.data.sources

/**
 * Indirizzi delle liste attive.
 *
 * - [entries] sono le voci configurate alla compilazione (`FVP_M3U_URL`): ognuna
 *   può essere una lista M3U diretta oppure un indice di liste;
 * - [playlists] sono le liste effettive da mostrare, cioè l'esito della
 *   risoluzione dell'indice (per una lista diretta: sé stessa).
 * [EncryptedSourceStore] legge da qui quali sorgenti M3U esistono.
 *
 * ## Cosa si vede prima che l'indice sia risolto
 *
 * Il registro vive in memoria: a ogni avvio riparte vuoto, e fino alla prima
 * risoluzione `FVP_M3U_URL` non produceva **nessuna** sorgente. Con il server
 * irraggiungibile e la copia dell'indice ancora valida la risoluzione non parte
 * nemmeno, quindi le liste (e la loro copia su disco) restavano invisibili per
 * un tempo indefinito.
 *
 * Per questo [playlists] ripiega su [directLists]: le voci che il contenuto ha
 * già dimostrato essere **liste dirette** (`#EXTM3U`), non un indice. Sono
 * l'unico caso in cui l'indirizzo configurato *è* la lista, quindi mostrarlo
 * non inventa niente. Un indice — risolto o no — non compare mai qui: le sue
 * liste arrivano solo dalla risoluzione, così non nascono sorgenti `M<n>`
 * fittizie per l'indirizzo dell'indice.
 *
 * L'elenco delle liste dirette arriva da [it.felixvision.tv.data.m3u.M3uIndexCache]
 * ed è sempre filtrato sulle voci ancora configurate: una lista tolta da
 * `FVP_M3U_URL` non riappare, e una voce spenta resta spenta perché
 * l'interruttore vive nella riga salvata, non qui ([markDirect] non tocca
 * `enabled`).
 */
class M3uUrlRegistry(entries: List<String>) {

    private val configuredEntries: List<String> = entries
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    @Volatile
    private var resolvedLists: List<String> = emptyList()

    /** Voci riconosciute come lista diretta dal loro contenuto. */
    @Volatile
    private var directEntries: List<String> = emptyList()

    /**
     * Liste la cui uscita dall'indice è stata **confermata**: restano fra le
     * righe salvate, ma non fanno più parte del catalogo.
     */
    @Volatile
    private var confirmedRemoved: List<String> = emptyList()

    /** Voci configurate alla compilazione. */
    fun entries(): List<String> = configuredEntries

    /**
     * Liste effettive (una sorgente per ciascuna): quelle dell'ultima
     * risoluzione; finché non c'è, solo le liste dirette riconosciute.
     */
    fun playlists(): List<String> {
        val resolved = resolvedLists
        if (resolved.isNotEmpty()) return withoutConfirmedRemoved(resolved)
        val direct = directEntries
        if (direct.isEmpty()) return emptyList()
        // Ordine della configurazione: stabile fra un avvio e l'altro.
        return withoutConfirmedRemoved(configuredEntries.filter { it in direct })
    }

    /** Rimozioni confermate: restano fuori dal catalogo finché non tornano. */
    fun confirmedRemovedLists(): List<String> = confirmedRemoved

    /**
     * Registra le rimozioni **confermate**. Serve anche a distinguere una lista
     * uscita davvero dall'indice (riga "Non più nell'indice") da una lista non
     * ancora risolta in questa sessione: la prima resta fuori, la seconda entra
     * appena la risoluzione la conosce.
     */
    fun markConfirmedRemoved(urls: List<String>) {
        confirmedRemoved = normalize(urls)
    }

    private fun withoutConfirmedRemoved(lists: List<String>): List<String> {
        val removed = confirmedRemoved
        if (removed.isEmpty()) return lists
        val out = removed.toHashSet()
        return lists.filter { it !in out }
    }

    /** Liste dirette riconosciute, filtrate sulle voci ancora configurate. */
    fun directLists(): List<String> {
        val direct = directEntries
        if (direct.isEmpty()) return emptyList()
        return configuredEntries.filter { it in direct }
    }

    /**
     * Solo le liste dell'ultima risoluzione, senza il ripiego sulle liste
     * dirette: vuoto vuol dire "in questa sessione l'indice non è stato letto
     * (o non conteneva liste)".
     */
    fun resolved(): List<String> = resolvedLists

    /** Aggiorna le liste dopo la risoluzione dell'indice. */
    fun update(lists: List<String>) {
        val clean = normalize(lists)
        if (clean.isNotEmpty()) resolvedLists = clean
    }

    /**
     * Sostituisce le liste risolte, **anche** con nessuna: si usa quando tutte
     * le voci hanno risposto, quindi un elenco vuoto è una risposta vera
     * (indice intenzionalmente vuoto) e non un errore da coprire con le liste
     * di prima.
     */
    fun replaceResolved(lists: List<String>) {
        resolvedLists = normalize(lists)
    }

    /**
     * Registra le voci che il contenuto ha dimostrato essere liste dirette.
     * Non tocca [playlists] finché una risoluzione vera non c'è, e non
     * riabilita nulla: le voci non più configurate vengono scartate.
     */
    fun markDirect(list: List<String>) {
        directEntries = configuredOnly(list)
    }

    /**
     * Liste effettive: nessun vuoto, nessun doppione. **Non** si filtra sulle
     * voci configurate: le liste di un indice non sono voci di `FVP_M3U_URL`.
     */
    private fun normalize(values: List<String>): List<String> = values
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    /** Voci riconosciute come lista diretta: qui sì, solo fra quelle configurate. */
    private fun configuredOnly(values: List<String>): List<String> =
        normalize(values).filter { it in configuredEntries }
}

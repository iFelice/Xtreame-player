package it.felixvision.tv.data.m3u

/**
 * Quando l'elenco delle liste va ricalcolato **anche** se la copia dell'indice
 * è ancora valida.
 *
 * [M3uRefreshSchedule] decide quando *rileggere dalla rete*; questa regola
 * riguarda un caso diverso: l'app non ha **nessuna** lista da mostrare, quindi
 * aspettare il prossimo orario vuol dire restare senza sorgenti per ore. Con il
 * server irraggiungibile e la copia dell'indice ancora valida `prepare` usciva
 * subito e nessuno riprovava: le liste sparivano dal catalogo e restavano
 * sparite.
 *
 * La forzatura è **una sola per sessione**:
 * - appena c'è una lista da mostrare (anche una lista diretta ripresa dalla
 *   copia su disco) valgono di nuovo gli orari, e all'avvio non parte nessuna
 *   richiesta;
 * - dopo il primo tentativo vale la scadenza di [M3uRefreshSchedule]: un indice
 *   vuoto o irraggiungibile non fa ripartire la rete a ogni controllo.
 */
object M3uIndexResolution {

    /**
     * Vero quando `prepare` deve risolvere le voci configurate **ignorando**
     * gli orari.
     *
     * @param hasConfiguredEntries c'è almeno una voce in `FVP_M3U_URL`.
     * @param attempted in questa sessione una risoluzione è già stata fatta
     *   (riuscita o no).
     * @param knownLists liste disponibili adesso, cioè quelle che il catalogo
     *   può già mostrare.
     */
    fun mustResolveNow(
        hasConfiguredEntries: Boolean,
        attempted: Boolean,
        knownLists: List<String>,
    ): Boolean {
        if (!hasConfiguredEntries) return false
        if (attempted) return false
        return knownLists.isEmpty()
    }
}

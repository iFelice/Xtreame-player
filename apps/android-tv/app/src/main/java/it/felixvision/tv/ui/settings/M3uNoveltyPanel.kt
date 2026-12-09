package it.felixvision.tv.ui.settings

import it.felixvision.tv.data.m3u.M3uNoveltyNotice
import it.felixvision.tv.data.m3u.M3uNoveltyReview

/**
 * Pannello "Storico delle date" della pagina **Liste M3U**: una riga per lista
 * con lo stato dello storico. Non contiene identificativi né indirizzi: solo
 * conteggi e il nome del file.
 *
 * Serve a rendere **trovabili** le conferme in sospeso: senza questa riga uno
 * storico fermo resterebbe invisibile e la lista non aggiornerebbe mai più le
 * date.
 */
data class M3uNoveltyRow(
    val sourceId: String,
    /** Etichetta (`M1`) e nome del file, come nel resto della pagina. */
    val title: String,
    /** Frase che spiega cosa ferma lo storico e cosa succede se non si tocca. */
    val status: String,
    /** Cosa succede **prima** di confermare, con i numeri; `null` se non serve. */
    val preview: String?,
    /** Prima azione disponibile, `null` se non c'è niente da fare. */
    val confirmLabel: String?,
    /**
     * Impronta del contenuto esaminato: va restituita alla conferma, perché la
     * conferma appartiene a quel contenuto e non alla lista in generale.
     */
    val fingerprint: String?,
    /** Seconda azione (riallinea l'ora / riprova), `null` quando non serve. */
    val secondaryLabel: String?,
    /** Vero quando lo storico è fermo e la lista non aggiorna le date. */
    val blocked: Boolean,
)

/**
 * Riga del pannello per una lista, `null` quando lo storico è in ordine (in quel
 * caso la pagina non mostra niente: niente rumore quando va tutto bene).
 *
 * I testi sono deliberati: dicono **cosa** succede, non solo che c'è un
 * problema. Chi legge deve capire, prima di toccare OK, se una voce entrerà in
 * Novità e se le date già salvate cambiano.
 */
object M3uNoveltyPanel {

    /** Titolo della sezione, mostrato solo quando c'è almeno una riga. */
    const val SECTION_TITLE: String = "Storico delle date"

    /** Nota comune: cosa non fa mai il pannello. */
    const val SECTION_NOTE: String =
        "Queste scelte non cancellano lo storico e non uniscono voci diverse: " +
            "se la lista cambia, la verifica va rifatta."

    fun row(
        sourceId: String,
        label: String,
        name: String,
        review: M3uNoveltyReview?,
    ): M3uNoveltyRow? {
        // Niente revisione significa "storico in ordine": una riga in più qui
        // sarebbe solo rumore.
        val notice = review?.notice ?: return null
        return M3uNoveltyRow(
            sourceId = sourceId,
            title = "$label · $name",
            status = status(notice, review),
            preview = preview(notice, review),
            confirmLabel = confirmLabel(notice),
            fingerprint = review.takeIf { it.awaitingConfirmation }?.fingerprint,
            secondaryLabel = secondaryLabel(notice),
            // Un avviso sulle date future non ferma lo storico: la lista continua
            // ad aggiornarsi, le date restano solo segnalate.
            blocked = notice != M3uNoveltyNotice.FUTURE_DATES,
        )
    }

    private fun status(notice: M3uNoveltyNotice, review: M3uNoveltyReview): String = when (notice) {
        M3uNoveltyNotice.FIRST_READ_CONFIRMATION ->
            "Prima lettura con ${review.total} voci: lo storico non è ancora stato creato."
        M3uNoveltyNotice.REDUCTION_CONFIRMATION ->
            "La lista è passata da ${review.known} a ${review.total} voci: " +
                "può essere una riduzione voluta o una lettura a metà."
        M3uNoveltyNotice.CLOCK_BEHIND ->
            "L'ora della TV è indietro rispetto all'ultimo aggiornamento dello storico " +
                "(${review.futureDates} date salvate risultano nel futuro)."
        M3uNoveltyNotice.FUTURE_DATES ->
            "${review.futureDates} date salvate risultano ancora nel futuro: " +
                "sono state registrate con un orologio avanti e non vengono corrette."
        M3uNoveltyNotice.FULL ->
            "Storico pieno (${review.known} voci): non c'è posto per altre voci."
        M3uNoveltyNotice.UNREADABLE ->
            "Lo storico salvato non è leggibile: il file è stato messo da parte, non cancellato."
    }

    /**
     * Cosa succederà alla conferma. È il cuore della richiesta: niente si applica
     * senza che l'effetto sia scritto prima.
     */
    private fun preview(notice: M3uNoveltyNotice, review: M3uNoveltyReview): String? = when (notice) {
        M3uNoveltyNotice.FIRST_READ_CONFIRMATION ->
            "Confermando, le ${review.total} voci diventano la base di riferimento: " +
                "nessuna diventa una novità e nessuna riceve una data inventata."
        M3uNoveltyNotice.REDUCTION_CONFIRMATION ->
            "Confermando, ${review.unseen} voci mai viste entrano in Novità e " +
                "${review.missing} voci già note restano nello storico come \"sparite\": " +
                "se tornano non diventano nuove. Lo storico non viene svuotato."
        M3uNoveltyNotice.CLOCK_BEHIND ->
            "Riallineando, ${review.unseen} voci mai viste entrano in Novità con l'ora attuale. " +
                "Le ${review.futureDates} date già salvate che risultano nel futuro non vengono " +
                "modificate: restano segnalate."
        M3uNoveltyNotice.FUTURE_DATES ->
            "Non c'è niente da confermare: lo storico aggiorna di nuovo le date. " +
                "Quelle nel futuro non vengono corrette e spariranno da sole quando " +
                "l'orologio le raggiungerà."
        M3uNoveltyNotice.FULL ->
            "Non si può applicare: lo storico non viene potato, perché le voci tolte " +
                "tornerebbero nuove. Serve una decisione sul tetto."
        M3uNoveltyNotice.UNREADABLE ->
            "Rileggendo la lista, lo storico riparte dalla conferma della prima lettura: " +
                "nessuna voce diventa una novità. Il file originale resta accanto a quello nuovo."
    }

    /**
     * Un file illeggibile non ha una proposta da confermare: la conferma nasce
     * dalla lettura successiva. Offrire qui un pulsante di conferma sarebbe un
     * vicolo cieco, perché non c'è niente a cui riferirla.
     */
    private fun confirmLabel(notice: M3uNoveltyNotice): String? = when (notice) {
        M3uNoveltyNotice.FIRST_READ_CONFIRMATION -> CONFIRM_FIRST_READ
        M3uNoveltyNotice.REDUCTION_CONFIRMATION -> CONFIRM_REDUCTION
        M3uNoveltyNotice.UNREADABLE, M3uNoveltyNotice.CLOCK_BEHIND, M3uNoveltyNotice.FULL,
        M3uNoveltyNotice.FUTURE_DATES -> null
    }

    private fun secondaryLabel(notice: M3uNoveltyNotice): String? = when (notice) {
        M3uNoveltyNotice.CLOCK_BEHIND -> ALIGN_CLOCK
        M3uNoveltyNotice.REDUCTION_CONFIRMATION, M3uNoveltyNotice.FIRST_READ_CONFIRMATION,
        M3uNoveltyNotice.FULL, M3uNoveltyNotice.UNREADABLE -> RECHECK
        M3uNoveltyNotice.FUTURE_DATES -> null
    }

    const val CONFIRM_FIRST_READ: String = "Crea la base di riferimento"
    const val CONFIRM_REDUCTION: String = "Conferma la riduzione"
    const val ALIGN_CLOCK: String = "Riallinea all'ora della TV"
    const val RECHECK: String = "Verifica di nuovo la lista"

    /** Conferma mostrata dopo una nuova verifica chiesta dall'utente. */
    const val RECHECK_DONE: String = "Lista riletta: la verifica è aggiornata."
}

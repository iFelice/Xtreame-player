package it.felixvision.tv.ui.settings

import it.felixvision.tv.data.m3u.M3uNoveltyNotice
import it.felixvision.tv.data.m3u.M3uRemovalRules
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
 * Riga della sezione **"Liste non più nell'indice"**: le liste che l'ultima
 * lettura dell'indice non contiene, e che restano attive finché non si conferma.
 *
 * È una conferma distinta da quella dello storico delle date: qui si decide
 * **se la lista fa ancora parte dell'indice**, non cosa succede alle date delle
 * sue voci. I testi lo dicono esplicitamente.
 */
data class M3uRemovalRow(
    /** Titoli delle liste coinvolte (`M2 · lista2`), senza indirizzi. */
    val titles: List<String>,
    /** Cosa succede se non si tocca niente. */
    val status: String,
    /** Impronta del contenuto esaminato: va restituita alla conferma. */
    val fingerprint: String,
    /** Quando la proposta è nata, per datare la verifica. */
    val proposedAt: String,
    /**
     * Avviso da mostrare quando l'indice letto è molto più corto del solito:
     * potrebbe essere un file arrivato a metà. Vuoto quando non serve.
     */
    val caution: String = "",
    /**
     * Secondo avviso: la proposta viene da una lettura **non avvenuta** (indice
     * irraggiungibile o contenuto malformato). La riga resta, ma la conferma non
     * è disponibile: non c'è un contenuto esaminato su cui dare un OK.
     */
    val unverified: Boolean = false,
)

/** Testi e composizione della sezione delle rimozioni da confermare. */
object M3uRemovalPanel {

    /**
     * Titolo della sezione: dice **quale** è la domanda. Non è "Storico delle
     * date" (quella riguarda le voci dentro una lista) e non è l'errore
     * dell'indice (quella riga dice che l'indice non è raggiungibile o non è
     * valido: un guasto, non una domanda).
     */
    const val SECTION_TITLE: String = "Liste sparite dall'indice: verifica richiesta"

    /** Cosa fa la conferma, detto una volta per tutte e senza giri di parole. */
    const val CONFIRM_EXPLANATION: String =
        "Confermando, queste liste escono dal catalogo finché non tornano nell'indice. " +
            "La copia su disco, lo storico delle date, i preferiti e l'avanzamento restano: " +
            "se la lista torna, riprende lo stato abilitato o disabilitato che aveva."

    /** Cosa fa l'annullamento: niente, e la verifica si rifà. */
    const val DISMISS_EXPLANATION: String =
        "Annullando non cambia niente: le liste restano attive e la verifica verrà rifatta " +
            "alla prossima lettura completa dell'indice."

    /** Sezione delle liste già confermate fuori indice. */
    const val REMOVED_SECTION_TITLE: String = "Non più nell'indice"

    /**
     * Cosa resta di una lista uscita dall'indice: niente si cancella, e nessun
     * interruttore la fa rientrare a mano (rientra se e quando l'indice la
     * contiene di nuovo, con lo stato che aveva).
     */
    const val REMOVED_SECTION_NOTE: String =
        "Fuori dal catalogo. Copia su disco, storico delle date, preferiti e avanzamento " +
            "restano: se la lista torna nell'indice, rientra da sola con lo stato che aveva."

    const val CONFIRM_LABEL: String = "Conferma la rimozione"
    const val DISMISS_LABEL: String = "Annulla la verifica"

    /** Etichetta del secondo pulsante quando non c'è una verifica da annullare. */
    const val DISMISS_ONLY_LABEL: String = "Togli la segnalazione"

    /**
     * Riga che distingue esplicitamente le due conferme: l'utente deve sapere
     * che questa non tocca le date delle voci e che quella dello storico non
     * tocca l'elenco delle liste.
     */
    const val NOT_THE_SAME_AS_NOVELTY: String =
        "Questa verifica riguarda l'elenco delle liste. Le voci dentro le liste " +
            "(date, novità) hanno una conferma separata, più sotto, \"Storico delle date\"."

    /** Perché il pulsante di conferma è spento, quando lo è. */
    const val CONFIRM_UNAVAILABLE: String =
        "Non c'è ancora una verifica da confermare: l'ultima lettura dell'indice non è andata a " +
            "buon fine. Le liste restano attive; si può solo togliere la segnalazione."

    /** Esito dell'annullamento. */
    const val DISMISS_DONE: String =
        "Verifica annullata: nessuna lista è cambiata, la proposta non è più in attesa."

    /** Avviso quando l'indice è cambiato dopo l'anteprima. */
    const val STALE: String = "L'indice è cambiato: la verifica è stata rifatta, guarda la nuova proposta."

    /** Pulsante che rilegge l'indice e rinnova la verifica, se è ancora valida. */
    const val RETRY_LABEL: String = "Riprova"

    /**
     * Esito di "Riprova": la verifica è rinnovata, ma la rimozione **non** è
     * stata applicata. Serve un secondo OK esplicito (dicono anche i due pulsanti
     * che restano a schermo).
     */
    const val REVERIFIED: String =
        "Verifica rifatta: le liste sparite ci sono ancora. Niente è uscito dal catalogo: " +
            "serve una nuova conferma."

    /** Durante la richiesta è cambiato qualcosa: la conferma è stata annullata. */
    const val SUPERSEDED: String =
        "Niente è cambiato: durante la verifica l'indice o la proposta sono stati aggiornati, " +
            "quindi la conferma è stata annullata. Guarda la proposta aggiornata."

    /** La rilettura dell'indice prima della conferma non è andata a buon fine. */
    const val UNREADABLE: String =
        "Niente è cambiato: l'indice non è stato riletto, quindi la lista non esce dal " +
            "catalogo. Le liste restano attive; riprova quando l'indice risponde."

    /** Una delle liste da togliere è tornata nell'indice. */
    const val RETURNED: String =
        "Niente è cambiato: una delle liste è di nuovo nell'indice. La proposta è da rivedere."

    /**
     * Perché una conferma non si è potuta applicare quando la proposta, più che
     * cambiata, non è **verificata**: l'ultima lettura dell'indice non è andata a
     * buon fine, quindi non c'è un contenuto esaminato.
     */
    const val NOT_VERIFIED: String =
        "Non c'è ancora una verifica da confermare: l'ultima lettura dell'indice non è andata a " +
            "buon fine. Le liste restano attive; si può solo togliere la segnalazione."

    /**
     * Riga da mostrare, `null` se non c'è niente in attesa. Non contiene
     * indirizzi: solo etichette e nomi di file.
     */
    fun row(
        titles: List<String>,
        count: Int,
        proposedAt: String,
        fingerprint: String?,
        suspect: Boolean = false,
        unverified: Boolean = false,
    ): M3uRemovalRow? {
        if (count <= 0 || fingerprint.isNullOrBlank()) return null
        val elenco = if (titles.isEmpty()) "una lista" else titles.joinToString(", ")
        return M3uRemovalRow(
            titles = titles,
            status = buildString {
                if (unverified) {
                    append("Risultano non più nell'indice: $elenco. ")
                    append("L'ultima lettura dell'indice non è andata a buon fine, quindi non c'è ")
                    append("ancora niente da confermare. Le liste restano attive.")
                } else {
                    append("L'ultimo indice non contiene più: $elenco. ")
                    append("Le liste restano attive finché non confermi.")
                }
            },
            fingerprint = fingerprint,
            proposedAt = proposedAt,
            caution = M3uRemovalRules.cautionText(suspect),
            unverified = unverified,
        )
    }
}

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

    /** Nota comune: cosa non fa mai il pannello, e che riguarda le voci, non le liste. */
    const val SECTION_NOTE: String =
        "Riguarda le voci dentro ogni lista (quali sono nuove, quali date si sono spostate), " +
            "non l'elenco delle liste. Queste scelte non cancellano lo storico e non uniscono " +
            "voci diverse: se la lista cambia, la verifica va rifatta."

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

package it.felixvision.tv.data.m3u

/**
 * Stato dello storico di una lista, ridotto a quello che serve a chi deve
 * chiedere una conferma: **niente** identificativi delle voci e niente
 * indirizzi.
 *
 * Le conferme non si applicano da sole: quando lo storico non può accettare una
 * lettura, resta fermo e aspetta una scelta dell'utente. Questo tipo dice quale
 * scelta ha senso offrire e con quali numeri, così il pannello delle
 * Impostazioni può spiegare cosa succederà **prima** del tocco.
 */
data class M3uNoveltyReview(
    /** Motivo per cui lo storico è fermo. */
    val notice: M3uNoveltyNotice,
    /** Voci note in questo momento. */
    val known: Int,
    /** Voci della lettura che ha generato l'attesa. */
    val total: Int,
    /** Voci della lettura mai viste prima. */
    val unseen: Int,
    /** Voci della lettura già note: spariscono se si conferma una riduzione. */
    val missing: Int,
    /** Voci che entrerebbero in Novità confermando. */
    val entering: Int,
    /**
     * Impronta del contenuto esaminato. Va restituita alla conferma: se la lista
     * è cambiata nel frattempo, la conferma non si applica e serve un'altra
     * verifica.
     */
    val fingerprint: String,
    /** Date già salvate che con l'ora attuale risultano nel futuro (quante). */
    val futureDates: Int,
    /** Storico pieno: oltre il tetto non si scrive. */
    val full: Boolean,
) {

    /** Vero quando c'è una lettura in sospeso che aspetta una risposta. */
    val awaitingConfirmation: Boolean
        get() = notice == M3uNoveltyNotice.FIRST_READ_CONFIRMATION ||
            notice == M3uNoveltyNotice.REDUCTION_CONFIRMATION

    /** Vero quando il problema si risolve da solo leggendo / correggendo l'ora. */
    val recoverableWithoutConfirmation: Boolean
        get() = notice == M3uNoveltyNotice.CLOCK_BEHIND
}

/** Esito di un'azione del pannello di verifica. */
sealed interface M3uNoveltyAction {

    /** Fatto: lo storico è stato aggiornato (con N voci entrate in Novità). */
    data class Applied(val entering: Int) : M3uNoveltyAction

    /**
     * La lista è cambiata dopo la verifica: niente è stato scritto e la
     * conferma va rifatta sul contenuto nuovo.
     */
    data object Stale : M3uNoveltyAction

    /** Non c'è più niente da confermare (lettura già applicata altrove). */
    data object NothingPending : M3uNoveltyAction

    /** Storico pieno: la scelta è valida ma non entra. */
    data object Full : M3uNoveltyAction

    /** Non si può fare adesso (per esempio: nessuna lista in memoria). */
    data class Unavailable(val reason: String) : M3uNoveltyAction
}

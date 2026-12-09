package it.felixvision.tv.data.m3u

/**
 * Date dichiarate da una lista M3U, per l'ordinamento dei contenuti e per la
 * sezione Novità.
 *
 * **Non sono uno standard.** Il formato M3U esteso non prevede nessun
 * attributo di data: `tvg-id`, `tvg-name`, `tvg-logo` e `group-title` sono una
 * convenzione di fatto dei player, e `tvg-published`/`tvg-added` non esistono
 * in nessuna specifica. Qui sono il **formato concordato** con chi prepara le
 * liste di prova, e vanno letti come un'estensione:
 *
 * ```
 * #EXTINF:-1 tvg-id="film-1" tvg-published="1764547200" tvg-added="1764633600",Titolo
 * https://server.esempio/film.mp4
 * ```
 *
 * - `tvg-published`: data di pubblicazione sul sito, **epoch UTC in secondi**;
 * - `tvg-added`: data in cui la voce è entrata nella lista, **epoch UTC in
 *   secondi**.
 *
 * Entrambi sono facoltativi e stanno sulla stessa riga `#EXTINF` della voce.
 * Non si usano `#EXTVLCOPT`: quelle direttive servono al player (header HTTP) e
 * una data lì non verrebbe letta da nessun altro client.
 *
 * ## Valori non validi
 *
 * Il parser non inventa e non corregge date:
 *
 * - vuoto, non numerico, zero o negativo → la data **non c'è** (`null`);
 * - un numero con più di 11 cifre è letto come millisecondi e riportato a
 *   secondi (la svista più comune: `1764633600000`);
 * - una data oltre [MAX_FUTURE_SECONDS] nel futuro è **ignorata**, non
 *   arretrata: quasi sempre è un refuso, e tenerla sposterebbe la voce in cima
 *   all'ordinamento per sempre;
 * - un anno lontano (1970, 1999, 2030) **non** è un motivo per scartare la
 *   data: se il numero è plausibile come secondi viene usata così com'è.
 *
 * Formati testuali (`2026-12-01`, `01/12/2026`) **non** sono concordati e
 * restano quindi invalidi: il formato canonico è il numero di secondi.
 *
 * ## Quale data si usa
 *
 * Le due date non si mescolano mai in un `min`: servono a due cose diverse.
 *
 * - [categoryDateSeconds] ordina le voci dentro la loro categoria: prima la
 *   data di pubblicazione, poi quella dichiarata di inserimento, e solo per le
 *   voci comparse **dopo** la prima lettura della lista il primo avvistamento
 *   locale. Le voci già presenti alla prima lettura restano **senza data**: una
 *   data inventata le farebbe sembrare nuove.
 * - [firstInsertionSeconds] ordina la sezione Novità, che ragiona su "da
 *   quando la vediamo noi": la data di pubblicazione sul sito non c'entra.
 *
 * ## Limiti noti
 *
 * - Una voce senza `tvg-id` viene riconosciuta dall'indirizzo: se il server
 *   cambia host o token, la voce risulta nuova. Non si aggira associando le
 *   voci per `tvg-name` o per il solo percorso dell'indirizzo: sono
 *   associazioni ambigue e unirebbero contenuti diversi.
 * - Due voci con lo stesso `tvg-id` convivono con i suffissi `-2`, `-3`… che
 *   dipendono dall'ordine del file ([M3uLibrary.stableId]): dopo un riordino i
 *   suffissi possono scambiarsi. Le date seguono l'identificativo, quindi in
 *   quel caso possono cambiare di voce.
 */
object M3uDates {

    /** Attributo della data di pubblicazione sul sito. */
    const val ATTRIBUTE_PUBLISHED: String = "tvg-published"

    /** Attributo della data dichiarata di inserimento nella lista. */
    const val ATTRIBUTE_ADDED: String = "tvg-added"

    /**
     * Tolleranza verso il futuro: una data più avanti di 30 giorni è trattata
     * come non valida. Le uscite annunciate stanno dentro questo margine; i
     * refusi (anno 2099, millisecondi non convertiti) no.
     */
    const val MAX_FUTURE_SECONDS: Long = 30L * 24L * 60L * 60L

    /**
     * Soglia oltre la quale un numero è letto come millisecondi: 10 cifre sono
     * secondi fino al 2286, 13 cifre sono millisecondi.
     */
    private const val MILLISECONDS_THRESHOLD: Long = 100_000_000_000L

    /**
     * Secondi epoch di un attributo di data, `null` quando il valore non è una
     * data utilizzabile. Il testo deve essere un intero: `1764633600` vale
     * 1764633600, `1764633600000` vale 1764633600, tutto il resto è invalido.
     */
    fun parseEpochSeconds(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        // Il segno è ammesso solo per riconoscere e scartare i negativi: senza
        // il controllo `toLongOrNull` accetterebbe anche "+123".
        if (text.startsWith("+")) return null
        val value = text.toLongOrNull() ?: return null
        if (value <= 0L) return null
        return if (value >= MILLISECONDS_THRESHOLD) value / 1000L else value
    }

    /**
     * Data dichiarata di pubblicazione, `null` se manca o se è fuori dal
     * margine [MAX_FUTURE_SECONDS].
     */
    fun publishedSeconds(entry: M3uEntry, nowSeconds: Long): Long? =
        entry.publishedAt?.takeIf { it <= nowSeconds + MAX_FUTURE_SECONDS }

    /** Data dichiarata di inserimento in lista, con lo stesso filtro. */
    fun declaredAddedSeconds(entry: M3uEntry, nowSeconds: Long): Long? =
        entry.addedAt?.takeIf { it <= nowSeconds + MAX_FUTURE_SECONDS }

    /**
     * Data per l'ordinamento dentro la categoria: pubblicazione, altrimenti
     * inserimento dichiarato, altrimenti — solo se la voce è comparsa dopo la
     * prima lettura della lista — il primo avvistamento locale.
     *
     * [firstSightingSeconds] è la data del primo avvistamento **solo** per le
     * voci nuove; per quelle già presenti alla prima lettura il chiamante passa
     * `null`, così restano senza data invece di riceverne una finta.
     */
    fun categoryDateSeconds(
        entry: M3uEntry,
        firstSightingSeconds: Long?,
        nowSeconds: Long,
    ): Long? = publishedSeconds(entry, nowSeconds)
        ?: declaredAddedSeconds(entry, nowSeconds)
        ?: firstSightingSeconds

    /**
     * Data di primo inserimento per l'ordinamento della sezione Novità: quella
     * dichiarata dalla lista se c'è, altrimenti il primo avvistamento locale.
     * La pubblicazione sul sito non entra: un film del 1994 inserito ieri è una
     * novità, uno pubblicato ieri ma presente da mesi non lo è.
     */
    fun firstInsertionSeconds(
        entry: M3uEntry,
        firstSightingSeconds: Long?,
        nowSeconds: Long,
    ): Long? = declaredAddedSeconds(entry, nowSeconds) ?: firstSightingSeconds
}

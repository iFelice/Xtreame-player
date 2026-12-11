package it.felixvision.tv.data.m3u

/**
 * Quando un indice raggiungibile ma **rimpicciolito** è sospetto.
 *
 * Il caso vero: un proxy o un mirror serve una pagina d'errore con `200`, oppure
 * il file arriva a metà. Il contenuto può perfino sembrare un indice valido (con
 * una sola riga), quindi non basta guardare la forma del testo: serve un
 * confronto con l'elenco già conosciuto.
 *
 * ## Rapporto con la rimozione confermata (C3)
 *
 * Questa regola **non decide più niente**: non accetta un elenco più corto,
 * non conta le letture e non fa sparire sorgenti. Un elenco incompleto è, come
 * prima, un errore dichiarato; togliere una lista conosciuta richiede però una
 * conferma esplicita ([M3uRemovalRules]), che vale per il contenuto esaminato.
 * Qui resta solo la diagnosi: dire che una risposta è sospetta, così l'utente
 * sa che quello che vede non è per forza la verità dell'indice.
 *
 * Regola della diagnosi, volutamente stretta:
 * - **zero liste** al posto di **almeno una**: sospetto. Un indice vuoto per
 *   scelta è indistinguibile da un file troncato che ha perso tutto, e fra i due
 *   rischi si sceglie di non far sparire le sorgenti;
 * - **meno di un terzo** delle liste di prima, con almeno **tre** liste prima:
 *   sospetto (troncamento probabile). Sotto le tre il rapporto non è
 *   significativo: passare da 2 a 1 è una scelta plausibile;
 * - se la voce **non ha risposto**, non c'è niente da confrontare: la copia di
 *   prima resta per la regola di sempre;
 * - l'**assenza di liste** un giro dopo l'altra resta sospetta: un file vuoto
 *   non si distingue da un troncamento che ha perso tutto, e la differenza la
 *   fa solo la conferma dell'utente, con l'anteprima sotto gli occhi.
 *
 * [confirmed] e [CONFIRMING_READS] restano per compatibilità dei test e per chi
 * legge il codice, ma **non** sono più usati per decidere: due letture uguali
 * dimostrano che la risposta è ripetibile, non che sia completa.
 */
object M3uIndexIntegrity {

    /** Messaggio unico della riga d'errore di un indice sospetto. */
    const val SHRUNK_MESSAGE: String = "L'indice delle liste sembra incompleto"

    /** Sotto questo numero di liste il rapporto non è significativo. */
    const val MIN_SIGNIFICANT: Int = 3

    /**
     * Letture sospette consecutive necessarie per **accettare** un elenco più
     * corto. La prima lascia le cose come stanno, la seconda conferma.
     */
    const val CONFIRMING_READS: Int = 2

    /**
     * Vero quando l'elenco [current] è sospettosamente più piccolo di
     * [previous] pur essendo arrivata una risposta.
     */
    fun shrunk(
        previous: List<String>,
        current: List<String>,
        answered: Boolean,
    ): Boolean {
        if (!answered) return false
        if (previous.isEmpty()) return false
        if (current.isEmpty()) return true
        if (previous.size < MIN_SIGNIFICANT) return false
        return current.size * 3 < previous.size
    }

    /**
     * Se un elenco corto va **accettato**: solo alla lettura che conferma la
     * precedente ([CONFIRMING_READS]). Alla prima resta in dubbio.
     *
     * @param previousSuspiciousReads letture sospette già contate per la voce.
     */
    fun confirmed(previousSuspiciousReads: Int): Boolean =
        previousSuspiciousReads + 1 >= CONFIRMING_READS
}

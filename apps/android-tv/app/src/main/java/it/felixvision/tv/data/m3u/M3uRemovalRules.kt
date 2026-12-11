package it.felixvision.tv.data.m3u

/**
 * Liste **conosciute** che l'ultimo indice non contiene più: aspettano una
 * conferma esplicita prima di uscire dalle sorgenti.
 *
 * ## Perché non basta una soglia
 *
 * Una seconda lettura identica dimostra che la risposta è **ripetibile**, non che
 * sia **completa**: un proxy che tronca ogni volta, un mirror che serve una
 * pagina d'errore sempre uguale, un file caricato a metà e mai corretto danno
 * due letture uguali. Per questo l'unico modo per togliere una sorgente già
 * conosciuta è un OK dato da chi ha visto l'anteprima.
 *
 * ## Cosa riguarda questa conferma
 *
 * Riguarda **l'elenco delle liste** (quali indirizzi sono nell'indice), non le
 * voci dentro una lista: quella è un'altra conferma, lo storico delle date
 * ([M3uNoveltyStore]), e i due pannelli lo dicono a parole.
 *
 * ## Finché non si conferma
 *
 * Niente esce: le liste restano nel catalogo con la loro copia su disco. Le
 * aggiunte entrano subito, perché aggiungere non toglie niente a nessuno.
 *
 * ## Impronta
 *
 * È calcolata sugli indirizzi **completi** rimossi, ordinati: schema, porta e
 * parametri contano tutti (sono indirizzi diversi, quindi liste diverse), il solo
 * riordino delle righe dell'indice no. La conferma vale per quell'impronta: se
 * l'indice cambia — una lista torna, un'altra sparisce, o gli indirizzi sono
 * scritti in modo diverso — la proposta è **superata** e va rifatta.
 */
object M3uRemovalRules {

    /** Nome del file della proposta in sospeso, accanto alla copia dell'indice. */
    const val FILE_NAME: String = "m3u_removals_pending.json"

    /**
     * Nome del file delle liste la cui rimozione è stata **confermata**: da lì
     * in poi non sono più nel catalogo, ma la loro riga resta fra le sorgenti
     * (pagina "Liste M3U", sezione "Non più nell'indice") con copia, storico,
     * preferiti e scelte intatti.
     */
    const val CONFIRMED_FILE_NAME: String = "m3u_removed_lists.json"

    /** Modello serializzato: solo indirizzi e l'istante della proposta. */
    @kotlinx.serialization.Serializable
    data class Pending(
        /** Indirizzi completi delle liste sparite, in ordine di id (stabile). */
        val removed: List<String> = emptyList(),
        /** Quando è stata calcolata la proposta: serve a datare la riga del Log. */
        val proposedAtMillis: Long = 0L,
        /**
         * La risposta era **sospetta per dimensione** (indice molto più corto del
         * solito, o vuoto dopo aver avuto liste). Non cambia la regola — niente
         * esce senza conferma — ma la proposta lo dice: chi conferma deve sapere
         * che potrebbe guardare un file troncato.
         */
        val suspect: Boolean = false,
        /**
         * La proposta viene da una lettura **non pulita** (indice non
         * raggiungibile, contenuto malformato o troncato) ed è stata salvata in
         * un giro precedente: non c'è un'anteprima appena calcolata, quindi la
         * conferma non si può dare. Resta una segnalazione, non una domanda.
         *
         * L'impronta in questo caso è calcolata dagli elenchi **noti**: non
         * descrive un indice letto adesso, e non va usata per confermare.
         */
        val unverified: Boolean = false,
        /**
         * Impronta dell'elenco **completo** letto quando la proposta è nata
         * (presenti + rimosse). Se l'indice cambia, l'impronta non coincide più.
         */
        val fingerprint: String = "",
    ) {
        fun isEmpty(): Boolean = removed.isEmpty()
    }

    /**
     * Le liste che erano conosciute e nell'ultima lettura non ci sono più.
     *
     * @param known indirizzi già noti (registro o copie su disco).
     * @param current indirizzi dell'ultima lettura completa.
     */
    fun removed(known: Collection<String>, current: Collection<String>): List<String> {
        if (known.isEmpty()) return emptyList()
        val currentSet = current.mapTo(HashSet()) { clean(it) }
        return known
            .map { clean(it) }
            .filter { it.isNotEmpty() && it !in currentSet }
            .distinct()
            .sortedBy { it }
    }

    /**
     * Impronta dell'elenco completo: indirizzi esatti, ordinati, senza doppioni.
     * Il riordino delle righe non la cambia; un parametro sì.
     */
    fun fingerprint(all: Collection<String>): String =
        M3uNoveltyRules.fingerprint(
            all.map { clean(it) }.filter { it.isNotEmpty() }.distinct().sorted(),
        )

    /**
     * La conferma [fingerprint] si può applicare: serve una proposta **verificata**
     * (nata da una lettura pulita) con quella stessa impronta.
     */
    fun confirmable(pending: Pending?, fingerprint: String): Boolean =
        canConfirm(pending) && matches(pending, fingerprint)

    /**
     * La proposta va aggiornata perché l'indice non è più quello esaminato:
     * o non c'è nessuna proposta, o l'impronta è diversa.
     */
    fun isStale(pending: Pending?, currentFingerprint: String): Boolean =
        pending != null && !pending.isEmpty() && pending.fingerprint != currentFingerprint

    /**
     * La conferma [fingerprint] si applica **solo** alla proposta calcolata su
     * quello stesso contenuto. `false` = verifica da rifare, niente applicato.
     */
    fun matches(pending: Pending?, fingerprint: String): Boolean =
        pending != null && !pending.isEmpty() && pending.fingerprint == fingerprint

    /**
     * Testo della riga del Log: dice quante e **quali** liste, e cosa succede se
     * non si tocca. Non contiene indirizzi, solo nomi di file
     * ([it.felixvision.tv.data.sources.Sources.fileNameOf]).
     */
    fun logMessage(names: List<String>, suspect: Boolean = false): String {
        val coda = if (suspect) {
            ATTENZIONE + " — verifica richiesta, le liste restano attive"
        } else {
            "verifica richiesta, le liste restano attive"
        }
        if (names.isEmpty()) return "Liste rimosse dall'indice: $coda"
        val elenco = names.sorted().joinToString(", ")
        return "Liste rimosse dall'indice: $elenco — $coda"
    }

    /**
     * Testo della riga del Log quando la proposta **non è verificabile**: l'ultima
     * lettura non è pulita, quindi non c'è un contenuto su cui dare un OK.
     */
    fun unverifiedMessage(names: List<String>): String {
        val elenco = if (names.isEmpty()) "una lista" else names.sorted().joinToString(", ")
        return "Liste non più nell'indice: $elenco — " +
            "l'indice non è stato riletto correttamente, la verifica non è disponibile " +
            "adesso; le liste restano attive"
    }

    /** Vero se la proposta può essere confermata (c'è un contenuto esaminato). */
    fun canConfirm(pending: Pending?): Boolean =
        pending != null && !pending.isEmpty() && !pending.unverified && pending.fingerprint.isNotBlank()

    /**
     * Una lettura **non pulita** non smentisce una proposta già verificata: una
     * rete caduta non deve trasformare una domanda in una segnalazione. Resta
     * `unverified` solo se la proposta è nata così (o se il file non si sa
     * leggere).
     */
    fun keep(
        previous: Pending?,
        removed: List<String>,
        proposedAtMillis: Long,
        fingerprint: String,
        suspect: Boolean,
        verifiedNow: Boolean,
    ): Pending {
        // La proposta di prima è la stessa quando elenca le stesse liste.
        val sameAsBefore = previous != null && previous.removed == removed
        // Una lettura pulita adesso rende verificabile la proposta, anche se
        // quella di prima non lo era. Una lettura non pulita, invece, non
        // declassa una proposta che era già verificata e non è cambiata: una
        // rete caduta non è una smentita.
        val unverified = when {
            verifiedNow -> false
            sameAsBefore -> previous!!.unverified
            // Senza lettura pulita e con un contenuto diverso da quello di prima
            // la proposta è ricostruita dagli elenchi noti: non c'è un indice
            // letto adesso a cui legare un OK.
            else -> true
        }
        // Impronta e avviso "indice corto" restano quelli esaminati **solo** se
        // la proposta non è cambiata e non c'è stata una lettura pulita adesso:
        // con una lettura pulita l'impronta descrive il contenuto appena letto,
        // ed è l'unica che rende la conferma applicabile.
        val keepExamined = sameAsBefore && !verifiedNow
        return Pending(
            removed = removed,
            proposedAtMillis = if (sameAsBefore) previous!!.proposedAtMillis else proposedAtMillis,
            fingerprint = if (keepExamined) previous!!.fingerprint else fingerprint,
            suspect = if (keepExamined) previous!!.suspect else suspect,
            unverified = unverified,
        )
    }

    /**
     * Avviso per la proposta nata da una risposta sospetta: l'indice letto è
     * molto più corto di quello di prima (o è vuoto), e potrebbe essere arrivato
     * a metà. Non è una rimozione: è un motivo in più per leggere l'anteprima.
     */
    const val ATTENZIONE: String =
        "l'indice letto è molto più corto del solito, potrebbe essere incompleto"

    /** Nota da mostrare accanto alla proposta quando [Pending.suspect]. */
    fun cautionText(suspect: Boolean): String = if (suspect) ATTENZIONE else ""

    /**
     * Rimozioni **già confermate**: gli indirizzi usciti dal catalogo dopo un OK
     * esplicito.
     *
     * Serve a distinguere due situazioni che all'avvio si somigliano: una lista
     * che l'indice non contiene più per davvero (riga visibile come "Non più
     * nell'indice") e una lista che semplicemente non è ancora stata risolta in
     * questa sessione (il registro è in memoria e riparte vuoto). Senza questa
     * traccia la seconda sembrerebbe la prima.
     *
     * [removedAtMillis] data la conferma: la riga mostra da quando la lista è
     * fuori indice.
     */
    @kotlinx.serialization.Serializable
    data class Removed(
        /** Indirizzi completi delle liste confermate fuori indice. */
        val urls: List<String> = emptyList(),
        /** Quando è stata data la conferma. */
        val removedAtMillis: Long = 0L,
    ) {
        fun isEmpty(): Boolean = urls.isEmpty()
    }

    /**
     * Nuovo elenco delle confermate dopo aver aggiunto [urls]. Gli indirizzi
     * restano esatti e ordinati: il confronto a valle ([isConfirmedRemoved])
     * deve essere esatto.
     */
    fun addRemoved(existing: Collection<String>, urls: Collection<String>): List<String> =
        (existing + urls)
            .map { clean(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

    /**
     * Nuovo elenco delle confermate dopo che [urls] sono **tornate** nell'indice:
     * rientrano nel catalogo con lo stato abilitato o disabilitato che avevano
     * (la riga non si tocca, quindi una lista spenta resta spenta).
     */
    fun clearRemoved(existing: Collection<String>, urls: Collection<String>): List<String> {
        val back = urls.mapTo(HashSet()) { clean(it) }
        return existing.map { clean(it) }.filter { it.isNotEmpty() && it !in back }.distinct().sorted()
    }

    /** Vero se [url] è una lista la cui uscita dall'indice è già confermata. */
    fun isConfirmedRemoved(confirmed: Collection<String>, url: String): Boolean =
        clean(url) in confirmed.mapTo(HashSet()) { clean(it) }

    private fun clean(url: String): String = url.trim()
}

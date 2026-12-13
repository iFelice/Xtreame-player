package it.felixvision.tv.data.sources

import java.security.MessageDigest

import it.felixvision.tv.data.store.StoredCredentials

/**
 * Tipo di sorgente.
 *
 * - [XTREAM]: account Xtream (uno solo in uso, come prima);
 * - [M3U]: lista M3U con l'indirizzo definito alla compilazione;
 * - [ARCHIVE]: **archivio WebDAV** (sola lettura) configurato dalle
 *   Impostazioni della TV.
 *
 * L'archivio è una sorgente a sé: ha la sua etichetta, il suo interruttore
 * "Mostra" e i suoi dati cifrati, ma **non** entra nel catalogo aggregato
 * (Film, Serie, Live, Cerca, Preferiti, Riprendi, Novità). La sezione
 * "Archivio" del menu lo legge direttamente, e l'app per tablet — che compila
 * `data/` e `core/` — ignora questo tipo senza modifiche.
 */
enum class SourceType(val storageKey: String) {

    XTREAM("xtream"),

    M3U("m3u"),

    ARCHIVE("archive");

    companion object {
        /** Tipo salvato in [storageKey]; un valore sconosciuto vale `null`. */
        fun fromStorage(value: String?): SourceType? {
            val key = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.storageKey == key }
        }
    }
}

/**
 * Una sorgente del catalogo.
 *
 * @property id identificativo stabile, assegnato alla creazione e mai riusato.
 * @property label etichetta visibile: `S1`…`S3` per gli account Xtream, `M1`,
 *   `M2`, … per le liste M3U. È assegnata alla creazione e **mai riassegnata**:
 *   disabilitare o riabilitare una sorgente non cambia la sua etichetta.
 * @property enabled interruttore "Mostra" delle Impostazioni.
 * @property xtream credenziali dell'account Xtream (solo per [SourceType.XTREAM]).
 * @property m3uUrl indirizzo della lista M3U (solo per [SourceType.M3U]); arriva
 *   dalla compilazione ([it.felixvision.tv.data.sources.Sources.M3U_URL_ENV]) e
 *   non viene mai mostrato nell'interfaccia.
 * @property m3uName nome del file della lista, ricordato alla creazione: resta
 *   anche quando la lista esce dall'indice e il suo indirizzo non c'è più, così
 *   righe e Log continuano a chiamarla per nome (`lista.m3u`).
 * @property m3uRemoved la lista è **confermata fuori indice**: la riga resta
 *   (etichetta, indirizzo, interruttore, copia, storico) ma non è più nel
 *   catalogo. Uguale per tutte le sorgenti del tipo [SourceType.M3U] quando il
 *   marcatore è salvato; le liste mai viste in indice lo hanno `false`.
 */
data class Source(
    val id: String,
    val type: SourceType,
    val label: String,
    val enabled: Boolean = true,
    val xtream: StoredCredentials? = null,
    val m3uUrl: String? = null,
    val m3uName: String? = null,
    /** Vero solo per una lista la cui uscita dall'indice è stata confermata. */
    val m3uRemoved: Boolean = false,
    /**
     * Archivio WebDAV (solo per [SourceType.ARCHIVE]). Utente e password
     * restano nel blob cifrato dell'archivio: qui non si duplicano.
     */
    val archive: it.felixvision.tv.data.archive.Archive? = null,
) {
    /** Rappresentazione sicura: né credenziali né indirizzo della lista. */
    override fun toString(): String =
        "Source(id=$id, type=$type, label=$label, enabled=$enabled)"
}

/** Regole comuni all'elenco delle sorgenti. */
object Sources {

    /**
     * Massimo numero di **account Xtream**. Le liste M3U non hanno un tetto:
     * ognuna è una sorgente a sé e se ne possono configurare quante servono.
     */
    const val MAX_XTREAM_SOURCES = 3

    /** Etichette riservate agli account Xtream, nell'ordine di assegnazione. */
    val XTREAM_LABELS: List<String> = listOf("S1", "S2", "S3")

    /** Prefisso delle etichette delle liste M3U: "M1", "M2", … */
    const val M3U_LABEL_PREFIX = "M"

    /** Etichette interne degli archivi (al massimo tre). */
    val ARCHIVE_LABELS: List<String> = listOf("A1", "A2", "A3")

    /** Prefisso delle etichette degli archivi. */
    const val ARCHIVE_LABEL_PREFIX = "A"

    /** Separatore tra etichetta e nome nella categoria ("M1 · Film"). */
    const val LABEL_SEPARATOR = " · "

    /** Nome visibile del tipo di sorgente (mai l'indirizzo). */
    fun typeName(type: SourceType): String = when (type) {
        SourceType.XTREAM -> "Account Xtream"
        SourceType.M3U -> "Lista M3U"
        SourceType.ARCHIVE -> "Archivio"
    }

    /**
     * Nome visibile della sorgente nelle Impostazioni e nelle righe d'errore:
     * "Account Xtream" per l'account, il nome del file dell'indirizzo (senza
     * estensione) per le liste, con un numero quando due liste hanno lo stesso
     * nome. Le etichette `S#`/`M#` restano interne: non si mostrano più da
     * nessuna parte.
     */
    fun displayNames(sources: List<Source>): Map<String, String> {
        val lists = ordered(sources).filter { it.type == SourceType.M3U }
        val bases = lists.associate { source ->
            source.id to (source.m3uName ?: fileNameOf(source.m3uUrl))
        }
        val repeats = bases.values.groupingBy { it }.eachCount()
        val used = HashMap<String, Int>()
        val names = HashMap<String, String>(sources.size)
        for (source in sources) {
            names[source.id] = when (source.type) {
                SourceType.XTREAM -> typeName(SourceType.XTREAM)
                SourceType.ARCHIVE -> it.felixvision.tv.data.archive.Archives.displayName(
                    source.archive ?: it.felixvision.tv.data.archive.Archive(
                        id = source.id,
                        name = source.label,
                        url = "",
                        username = "",
                        password = "",
                        enabled = source.enabled,
                    ),
                )
                SourceType.M3U -> {
                    val base = bases[source.id] ?: typeName(SourceType.M3U)
                    if ((repeats[base] ?: 0) > 1) {
                        val number = (used[base] ?: 0) + 1
                        used[base] = number
                        "$base $number"
                    } else {
                        base
                    }
                }
            }
        }
        return names
    }

    /** Nome del file nell'indirizzo della lista, senza estensione né query. */
    fun fileNameOf(url: String?): String {
        val path = url.orEmpty().substringBefore('?').substringBefore('#').trimEnd('/')
        val file = path.substringAfterLast('/')
        val base = file.substringBeforeLast('.', file)
        return base.ifBlank { typeName(SourceType.M3U) }
    }

    /** Stato mostrato accanto all'interruttore. */
    fun statusLabel(source: Source): String =
        if (source.enabled) "Abilitata" else "Disabilitata"

    /**
     * Numero dell'etichetta: `S2` → 2, `M10` → 10, `A1` → 1. `null` per
     * un'etichetta che non segue lo schema.
     */
    fun labelNumber(label: String): Int? {
        val trimmed = label.trim()
        if (trimmed.length < 2) return null
        val prefix = trimmed.first().uppercaseChar()
        if (prefix != 'S' && prefix != 'M' && prefix != 'A') return null
        return trimmed.drop(1).toIntOrNull()?.takeIf { it > 0 }
    }

    /** Vero per un'etichetta di lista M3U (`M1`, `M2`, …). */
    fun isM3uLabel(label: String): Boolean {
        val trimmed = label.trim()
        return trimmed.firstOrNull()?.uppercaseChar() == 'M' && labelNumber(trimmed) != null
    }

    /** 0 per gli account Xtream, 1 per le liste M3U, 2 per le etichette ignote. */

    /**
     * Ordine delle etichette: prima gli account Xtream (S1, S2, S3), poi le
     * liste M3U in ordine numerico (`M2` prima di `M10`). Le etichette fuori
     * schema finiscono in coda.
     */
    val LABEL_COMPARATOR: Comparator<String> = compareBy<String> { rankOf(it) }
        .thenBy { labelNumber(it) ?: Int.MAX_VALUE }
        .thenBy { it }

    /** Sorgenti nell'ordine delle etichette, a parità per identificativo. */
    fun ordered(sources: List<Source>): List<Source> = sources.sortedWith { first, second ->
        val byLabel = LABEL_COMPARATOR.compare(first.label, second.label)
        if (byLabel != 0) byLabel else first.id.compareTo(second.id)
    }

    /** Solo le sorgenti abilitate, in ordine di etichetta. */
    fun enabled(sources: List<Source>): List<Source> = ordered(sources).filter { it.enabled }

    /**
     * Prima etichetta libera **per tipo**: `S1`…`S3` per gli account Xtream
     * (`null` quando sono tutte occupate), `M1`, `M2`, … per le liste, senza
     * limite.
     */
    fun nextLabel(type: SourceType, taken: Collection<String>): String? = when (type) {
        SourceType.XTREAM -> XTREAM_LABELS.firstOrNull { label -> taken.none { it == label } }
        SourceType.M3U -> {
            val used = taken.filter { isM3uLabel(it) }.mapNotNull { labelNumber(it) }.toSet()
            var number = 1
            while (number in used) number += 1
            "$M3U_LABEL_PREFIX$number"
        }
        // Gli archivi hanno etichette `A1`…`A3`, interne come le altre: non si
        // mostrano da nessuna parte (la riga porta il nome dell'archivio).
        SourceType.ARCHIVE -> ARCHIVE_LABELS.firstOrNull { label -> taken.none { it == label } }
    }

    /**
     * Etichetta per una lista **in coda**: `M<numero più alto + 1>`. La usano le
     * liste nuove e quelle che vengono accese o spente: così finiscono in fondo
     * al proprio gruppo (accese o spente) e [normalizeM3uPositions] ricompatta
     * i numeri.
     */
    fun appendM3uLabel(taken: Collection<String>): String {
        val highest = taken.filter { isM3uLabel(it) }.mapNotNull { labelNumber(it) }.maxOrNull() ?: 0
        return "$M3U_LABEL_PREFIX${highest + 1}"
    }

    /**
     * Ordine della pagina "Liste M3U": prima le liste accese, fra loro per
     * numero, poi quelle spente, fra loro per numero. È l'ordine che l'utente
     * vede e che cambia con "Sposta su" / "Sposta giù".
     */
    fun m3uPageOrder(sources: List<Source>): List<Source> =
        sources
            .filter { it.type == SourceType.M3U && !it.m3uRemoved }
            .sortedWith(
                compareBy<Source> { if (it.enabled) 0 else 1 }
                    .thenBy { labelNumber(it.label) ?: Int.MAX_VALUE }
                    .thenBy { it.id },
            )

    /**
     * Rinumera le liste M3U secondo [m3uPageOrder]: la posizione è il numero
     * dell'etichetta (1…n), le accese prima e le spente in coda, senza buchi.
     * Gli account Xtream non si toccano: `S1`/`S2`/`S3` non sono posizioni.
     */
    fun normalizeM3uPositions(sources: List<Source>): List<Source> {
        // Solo le liste visibili (con indirizzo) prendono una posizione: le
        // righe rimaste senza indirizzo sono nascoste e restano come sono,
        // pronte se la lista tornasse.
        val visible = sources.filter { it.m3uUrl != null && !it.m3uRemoved }
        val page = m3uPageOrder(visible)
        if (page.isEmpty()) return sources
        val labels = page.withIndex().associate { (index, source) ->
            source.id to "$M3U_LABEL_PREFIX${index + 1}"
        }
        return sources.map { source ->
            val label = labels[source.id] ?: return@map source
            if (source.label == label) source else source.copy(label = label)
        }
    }

    /**
     * Sposta una lista di una posizione **dentro il suo gruppo**: le accese fra
     * le accese, le spente fra le spente. I due gruppi non si mescolano (le
     * spente restano in coda), quindi ai bordi del gruppo l'elenco non cambia.
     */
    fun moveM3u(sources: List<Source>, sourceId: String, up: Boolean): List<Source> {
        val page = m3uPageOrder(sources)
        val index = page.indexOfFirst { it.id == sourceId }
        if (index < 0) return sources
        return moveM3uTo(sources, sourceId, if (up) index - 1 else index + 1)
    }

    /** Destinazione assoluta (da zero), sia per l'anteprima sia per il salvataggio. */
    fun moveM3uTo(sources: List<Source>, sourceId: String, target: Int): List<Source> {
        val page = m3uPageOrder(sources)
        val index = page.indexOfFirst { it.id == sourceId }
        if (index < 0 || index == target || target !in page.indices) return sources
        if (page[target].enabled != page[index].enabled) return sources
        val moved = page.toMutableList()
        val item = moved.removeAt(index)
        moved.add(target, item)
        val labels = moved.withIndex().associate { (position, source) ->
            source.id to "$M3U_LABEL_PREFIX${position + 1}"
        }
        return sources.map { source ->
            val label = labels[source.id] ?: return@map source
            if (source.label == label) source else source.copy(label = label)
        }
    }

    /** Vero se "Sposta su"/"Sposta giù" ha effetto, cioè se la lista ha una vicina nello stesso gruppo. */
    fun canMoveM3u(sources: List<Source>, sourceId: String, up: Boolean): Boolean {
        val page = m3uPageOrder(sources)
        val index = page.indexOfFirst { it.id == sourceId }
        if (index < 0) return false
        val target = if (up) index - 1 else index + 1
        if (target !in page.indices) return false
        return page[target].enabled == page[index].enabled
    }

    /**
     * Identificativo nuovo per un account Xtream: `src1`, `src2`, … senza
     * riusare quelli già presenti.
     */
    fun newId(existing: Collection<Source>): String {
        val used = existing.mapTo(HashSet()) { it.id }
        var index = existing.size + 1
        while ("src$index" in used) index += 1
        return "src$index"
    }

    /** L'account Xtream (uno solo in questa versione), in ordine di etichetta. */
    fun primaryXtream(sources: List<Source>): Source? =
        ordered(sources).firstOrNull { it.type == SourceType.XTREAM }

    /** Le liste M3U configurate, in ordine di etichetta (`M1`, `M2`, …). */
    fun m3uSources(sources: List<Source>): List<Source> =
        ordered(sources).filter { it.type == SourceType.M3U }

    /**
     * Identificativo **stabile** di una lista M3U, ricavato dal solo indirizzo:
     * riordinare o rinominare le liste nell'indice non cambia id, quindi
     * etichette, ordinamenti e archivi restano attaccati alla lista giusta.
     */
    fun m3uId(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.trim().toByteArray(Charsets.UTF_8))
        val hex = digest.take(5).joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return "m3u_$hex"
    }

    /**
     * Indirizzi M3U dalla variabile di compilazione `FVP_M3U_URL`: uno solo
     * oppure più di uno separati da virgola, punto e virgola o a capo. Ogni
     * indirizzo può essere una lista oppure un indice di liste. Vuoto vuol dire
     * "nessuna lista".
     */
    fun parseM3uUrls(value: String): List<String> =
        value.split(Regex("[,;\\s]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * 0 per gli account Xtream, 1 per le liste M3U, 2 per gli archivi, 3 per le
     * etichette ignote.
     */
    private fun rankOf(label: String): Int = when {
        labelNumber(label) == null -> 3
        isM3uLabel(label) -> 1
        isArchiveLabel(label) -> 2
        else -> 0
    }

    /** Vero per un'etichetta di archivio (`A1`, `A2`, `A3`). */
    fun isArchiveLabel(label: String): Boolean {
        val trimmed = label.trim()
        return trimmed.firstOrNull()?.uppercaseChar() == 'A' && labelNumber(trimmed) != null
    }
}

/**
 * Identificativi aggregati.
 *
 * Le voci di una sorgente che non è l'account Xtream portano il proprio
 * `sourceId` dentro l'identificativo (`m3u_1a2b3c4d5e:9f3c…`), così restano univoche anche
 * con più sorgenti e non dipendono da quali sorgenti sono abilitate. Le voci
 * dell'account Xtream restano identiche a prima: preferiti, avanzamento e
 * "Riprendi" già salvati continuano a valere senza migrazioni.
 */
object SourceIds {

    const val SEPARATOR = ":"

    /** Identificativo della voce [localId] nella sorgente [sourceId]. */
    fun scoped(sourceId: String, localId: String): String =
        if (sourceId.isEmpty() || localId.isEmpty()) localId else "$sourceId$SEPARATOR$localId"

    /** Vero quando l'identificativo porta il `sourceId` (voci non Xtream). */
    fun isScoped(id: String): Boolean = id.contains(SEPARATOR)

    /** Sorgente proprietaria dell'identificativo, `null` per le voci Xtream. */
    fun sourceOf(id: String): String? =
        id.takeIf { isScoped(it) }?.substringBefore(SEPARATOR)?.takeIf { it.isNotEmpty() }

    /** Identificativo interno alla sorgente (quello originale). */
    fun localOf(id: String): String =
        if (isScoped(id)) id.substringAfter(SEPARATOR) else id
}

/**
 * Partizione degli archivi per server+utente.
 *
 * L'account Xtream continua a usare la coppia server+utente dell'accesso (le
 * chiavi su disco restano identiche). Le sorgenti M3U non hanno utente: usano
 * un "server" convenzionale `m3u:<id>` e utente vuoto, quindi archivi separati
 * e nessuna collisione con le chiavi esistenti.
 */
data class SourceAccount(val server: String, val username: String) {

    companion object {

        const val M3U_PREFIX = "m3u:"

        /** Partizione della voce della [source] nella sessione corrente. */
        const val ARCHIVE_PREFIX = "archive:"

        fun of(source: Source, sessionServer: String, sessionUsername: String): SourceAccount =
            when (source.type) {
                SourceType.XTREAM -> SourceAccount(sessionServer, sessionUsername)
                SourceType.M3U -> forM3u(source.id)
                SourceType.ARCHIVE -> forArchive(source.id)
            }

        /** Partizione di una sorgente M3U. */
        fun forM3u(sourceId: String): SourceAccount = SourceAccount("$M3U_PREFIX$sourceId", "")

        /**
         * Partizione dell'archivio: l'avanzamento dei suoi video resta separato
         * da quello dell'account e delle liste, e non finisce in "Riprendi".
         */
        fun forArchive(sourceId: String): SourceAccount = SourceAccount("$ARCHIVE_PREFIX$sourceId", "")
    }
}

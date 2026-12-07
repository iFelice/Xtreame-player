package it.felixvision.tv.data.archive

import java.security.MessageDigest

/**
 * Tipo di voce di un archivio WebDAV.
 *
 * L'archivio è in **sola lettura** e mostra solo tre cose: cartelle, video e
 * foto. Documenti e ogni altro tipo restano fuori dall'elenco
 * ([ArchiveFiles.kindOf] restituisce `null`).
 */
enum class ArchiveKind { FOLDER, VIDEO, PHOTO }

/**
 * Una voce dell'elenco di una cartella dell'archivio.
 *
 * @property name nome visibile (ultimo segmento di percorso, già decodificato).
 * @property url indirizzo completo e codificato della voce, ricavato da `href`
 *   della risposta 207: può arrivare codificato o relativo, in entrambi i casi
 *   qui è assoluto.
 * @property sizeBytes `getcontentlength`, se il server lo dichiara.
 * @property lastModified `getlastmodified` così com'è nella risposta.
 * @property contentType `getcontenttype`, se il server lo dichiara.
 */
data class ArchiveEntry(
    val name: String,
    val url: String,
    val kind: ArchiveKind,
    val sizeBytes: Long? = null,
    val lastModified: String? = null,
    val contentType: String? = null,
) {
    val isFolder: Boolean get() = kind == ArchiveKind.FOLDER

    /** Rappresentazione sicura: nessuna credenziale, solo nome e tipo. */
    override fun toString(): String = "ArchiveEntry(name=$name, kind=$kind)"
}

/** Risposta 207 già interpretata. */
sealed interface DavResult {

    data class Success(
        /** Voci della cartella: solo cartelle, video e foto, già ordinate. */
        val entries: List<ArchiveEntry>,
        /** Vero se il server ha risposto 207 con un corpo leggibile. */
        val multistatus: Boolean = true,
    ) : DavResult

    data class Failure(val error: ArchiveError, val detail: String? = null) : DavResult {
        /** Messaggio per l'interfaccia: mai indirizzi, mai credenziali. */
        val message: String get() = error.message
    }
}

/** Motivi di errore dell'archivio, con il messaggio già pronto per lo schermo. */
enum class ArchiveError(val message: String) {
    UNAUTHORIZED("Credenziali non valide"),
    NOT_FOUND("Cartella non trovata"),
    TIMEOUT("Il server non ha risposto in tempo"),
    NO_NETWORK("Nessuna connessione di rete"),
    NOT_ALLOWED("Indirizzo non consentito"),
    SERVER_ERROR("Il server dell'archivio ha risposto con un errore"),
    INVALID_RESPONSE("Risposta del server non valida"),
    UNKNOWN("Archivio non raggiungibile"),
}

/** Esito del download di un file (foto) o dell'apertura di un flusso (video). */
sealed interface ArchiveFileResult {

    data class Success(val bytes: ByteArray) : ArchiveFileResult

    data class Failure(val error: ArchiveError) : ArchiveFileResult {
        val message: String get() = error.message
    }
}

/** Regole pure dell'archivio: estensioni ammesse, ordinamento, identificativi. */
object ArchiveFiles {

    /** Estensioni video mostrate nell'elenco (minuscole, senza punto). */
    val VIDEO_EXTENSIONS: Set<String> =
        setOf("mp4", "m4v", "mkv", "avi", "mov", "webm", "ts", "mpg")

    /** Estensioni foto mostrate nell'elenco (minuscole, senza punto). */
    val PHOTO_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    /** Estensione in minuscolo di un nome, senza punto; vuota se non c'è. */
    fun extensionOf(name: String): String {
        val cleaned = name.substringBefore('?').substringBefore('#').trim()
        val dot = cleaned.lastIndexOf('.')
        if (dot <= 0 || dot == cleaned.length - 1) return ""
        return cleaned.substring(dot + 1).lowercase()
    }

    /**
     * Tipo della voce, oppure `null` quando non va mostrata (documenti e ogni
     * altro tipo sono nascosti). Le cartelle sono sempre cartelle.
     */
    fun kindOf(name: String, isCollection: Boolean): ArchiveKind? {
        if (isCollection) return ArchiveKind.FOLDER
        val extension = extensionOf(name)
        return when (extension) {
            in VIDEO_EXTENSIONS -> ArchiveKind.VIDEO
            in PHOTO_EXTENSIONS -> ArchiveKind.PHOTO
            else -> null
        }
    }

    /**
     * Ordinamento dell'elenco: prima le cartelle, poi i file; all'interno di
     * ogni gruppo ordine alfabetico **naturale** e senza distinzione fra
     * maiuscole e minuscole ("clip 2" prima di "clip 10").
     */
    val ENTRY_ORDER: Comparator<ArchiveEntry> = Comparator { first, second ->
        val group = if (first.isFolder == second.isFolder) 0 else if (first.isFolder) -1 else 1
        if (group != 0) group else NaturalOrder.compare(first.name, second.name)
    }

    /** Applica [ENTRY_ORDER]. */
    fun sorted(entries: List<ArchiveEntry>): List<ArchiveEntry> = entries.sortedWith(ENTRY_ORDER)

    /**
     * Filtra una risposta del server: tiene cartelle, video e foto, scarta la
     * voce della cartella stessa (il server la ripete fra i figli) e ordina il
     * resto.
     */
    fun visibleEntries(entries: List<ArchiveEntry>, currentUrl: String): List<ArchiveEntry> {
        val normalizedCurrent = normalizeForCompare(currentUrl)
        return sorted(
            entries.filter { entry ->
                !sameAddress(entry.url, normalizedCurrent) && entry.url.isNotBlank() && entry.name.isNotBlank()
            },
        )
    }

    private fun sameAddress(first: String, second: String): Boolean {
        val a = normalizeForCompare(first)
        val b = normalizeForCompare(second)
        return a == b
    }

    private fun normalizeForCompare(url: String): String {
        val withoutFragment = url.substringBefore('#')
        val withoutQuery = withoutFragment.substringBefore('?')
        val decoded = runCatching { java.net.URLDecoder.decode(withoutQuery, "UTF-8") }
            .getOrDefault(withoutQuery)
        return decoded.trimEnd('/')
    }
}

/**
 * Confronto alfabetico **naturale** senza distinzione fra maiuscole e
 * minuscole: le sequenze di cifre si confrontano come numeri, il resto come
 * testo. Serve all'elenco dell'archivio, dove "Vacanze 2" deve venire prima di
 * "Vacanze 10".
 */
object NaturalOrder : Comparator<String> {

    override fun compare(first: String, second: String): Int {
        var i = 0
        var j = 0
        while (i < first.length && j < second.length) {
            val a = first[i]
            val b = second[j]
            if (a.isDigit() && b.isDigit()) {
                val startA = i
                val startB = j
                while (i < first.length && first[i].isDigit()) i++
                while (j < second.length && second[j].isDigit()) j++
                val numberA = first.substring(startA, i).trimStart('0')
                val numberB = second.substring(startB, j).trimStart('0')
                val byLength = numberA.length.compareTo(numberB.length)
                if (byLength != 0) return byLength
                val byDigits = numberA.compareTo(numberB)
                if (byDigits != 0) return byDigits
            } else {
                val lowerA = a.lowercaseChar()
                val lowerB = b.lowercaseChar()
                if (lowerA != lowerB) return lowerA.compareTo(lowerB)
                i++
                j++
            }
        }
        val remainingA = first.length - i
        val remainingB = second.length - j
        if (remainingA != 0 || remainingB != 0) return remainingA.compareTo(remainingB)
        // Stesso testo a meno delle maiuscole: pari merito. L'ordinamento è
        // stabile, quindi resta l'ordine in cui il server li ha elencati.
        return 0
    }
}

/**
 * Identificativi stabili dell'archivio.
 *
 * La chiave dell'avanzamento deriva da **archivio + percorso**: rinominare una
 * cartella dall'esterno cambia il percorso e quindi la ripresa, mentre
 * riordinare l'elenco non cambia nulla. Il prefisso `arc_` tiene queste voci
 * separate da film (`vod_`) ed episodi (`ep_`).
 */
object ArchiveIds {

    const val PROGRESS_PREFIX = "arc_"

    /** Prefisso delle etichette interne degli archivi (`A1`, `A2`, `A3`). */
    const val LABEL_PREFIX = "A"

    /** Chiave dell'avanzamento di [url] nell'archivio [sourceId]. */
    fun progressKey(sourceId: String, url: String): String =
        PROGRESS_PREFIX + digest("$sourceId|${canonical(url)}")

    /** Identificativo stabile della voce [url] nell'archivio [sourceId]. */
    fun contentId(sourceId: String, url: String): String = progressKey(sourceId, url)

    /**
     * Percorso canonico della voce: stesso indirizzo, stessa chiave, anche se
     * il server lo scrive una volta codificato e una volta no e con o senza
     * barra finale.
     */
    fun canonical(url: String): String {
        val withoutQuery = url.substringBefore('?').substringBefore('#')
        val decoded = runCatching { java.net.URLDecoder.decode(withoutQuery, "UTF-8") }
            .getOrDefault(withoutQuery)
        return decoded.trim()
    }

    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}

package it.felixvision.tv.ui.archive

import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind

/**
 * Percorso corrente nell'archivio: l'elenco dei livelli aperti, dalla radice
 * fino alla cartella in cui si sta navigando.
 *
 * È puro (nessun Android, nessuna rete): la UI chiede "cosa mostro" e "dove va
 * Indietro", i test verificano queste due risposte senza comporre schermate.
 *
 * @property levels indirizzi delle cartelle dalla radice alla corrente,
 *   **estremi compresi**; vuoto = radice dell'archivio.
 */
data class ArchivePath(
    val root: String,
    val levels: List<String> = emptyList(),
) {

    /** Indirizzo della cartella corrente (la radice se [levels] è vuota). */
    val currentUrl: String get() = levels.lastOrNull() ?: root

    /** Vero quando si è sulla radice: lì Indietro esce dall'archivio. */
    val atRoot: Boolean get() = levels.isEmpty()

    /** Apre la sottocartella [url]. */
    fun open(url: String): ArchivePath = copy(levels = levels + url)

    /** Risale di un livello; sulla radice non cambia niente. */
    fun up(): ArchivePath = if (atRoot) this else copy(levels = levels.dropLast(1))

    /**
     * Breadcrumb leggibile: il nome dell'archivio e poi i nomi delle cartelle
     * aperte. L'indirizzo non compare mai.
     */
    fun breadcrumb(archiveName: String): String = breadcrumbOf(archiveName, levels)

    /** Voci del breadcrumb, dalla radice alla cartella corrente. */
    fun crumbs(archiveName: String): List<String> =
        listOf(archiveName) + levels.map { url -> folderName(url) }

    companion object {

        fun root(rootUrl: String): ArchivePath = ArchivePath(root = rootUrl)

        /**
         * Nome di una cartella dal suo indirizzo: ultimo segmento di percorso
         * decodificato, oppure il nome dell'archivio sulla radice.
         */
        fun folderName(url: String): String {
            val path = url.substringBefore('?').substringBefore('#').trimEnd('/')
            val segment = path.substringAfterLast('/')
            if (segment.isEmpty()) return ""
            return runCatching { java.net.URLDecoder.decode(segment, "UTF-8") }
                .getOrDefault(segment)
        }

        /** Testo del breadcrumb: "NAS di casa › Film › 2019". */
        fun breadcrumbOf(archiveName: String, levels: List<String>): String =
            (listOf(archiveName) + levels.map { folderName(it).ifBlank { "…" } })
                .joinToString(SEPARATOR)

        const val SEPARATOR = " › "

        /** Riga informativa sotto il breadcrumb: "12 elementi". */
        fun countLabel(count: Int): String =
            if (count == 1) "1 elemento" else "$count elementi"

        /**
         * Etichetta della posizione nel visualizzatore: "3/27". Il conteggio è
         * quello delle **foto** della cartella, non di tutti i file.
         */
        fun positionLabel(index: Int, total: Int): String =
            if (total <= 0) "0/0" else "${index.coerceIn(0, total - 1) + 1}/$total"
    }
}

/** Regole pure dell'elenco dell'archivio. */
object ArchiveListing {

    /** Solo i video, per la coda del player: cartelle e foto restano fuori. */
    fun videos(entries: List<ArchiveEntry>): List<ArchiveEntry> =
        entries.filter { it.kind == ArchiveKind.VIDEO }

    /** Solo le foto, per il visualizzatore. */
    fun photos(entries: List<ArchiveEntry>): List<ArchiveEntry> =
        entries.filter { it.kind == ArchiveKind.PHOTO }

    /** Vero quando la voce apre qualcosa (cartella, video o foto). */
    fun isOpenable(entry: ArchiveEntry): Boolean =
        entry.kind == ArchiveKind.FOLDER || entry.kind == ArchiveKind.VIDEO || entry.kind == ArchiveKind.PHOTO

    /** Etichetta della riga di tipo, per l'icona e per il lettore di schermo. */
    fun kindLabel(kind: ArchiveKind): String = when (kind) {
        ArchiveKind.FOLDER -> "Cartella"
        ArchiveKind.VIDEO -> "Video"
        ArchiveKind.PHOTO -> "Foto"
    }
}

/**
 * Presentazione automatica delle foto: stato puro, pilotato da un orologio
 * esterno, così si prova con il tempo simulato.
 *
 * Regole: OK avvia o ferma; ogni [intervalSeconds] si passa alla foto dopo;
 * sull'ultima la presentazione **si ferma** (non ricomincia da capo).
 */
data class SlideshowState(
    val running: Boolean = false,
    val intervalSeconds: Int = DEFAULT_INTERVAL_SECONDS,
) {

    /** Avvia o ferma. */
    fun toggle(): SlideshowState = copy(running = !running)

    /** Ferma senza cambiare l'intervallo. */
    fun stopped(): SlideshowState = copy(running = false)

    /** Cambia intervallo; una scelta non ammessa torna al valore predefinito. */
    fun withInterval(seconds: Int): SlideshowState =
        copy(intervalSeconds = if (seconds in CHOICES) seconds else DEFAULT_INTERVAL_SECONDS)

    companion object {
        const val DEFAULT_INTERVAL_SECONDS = 5

        val CHOICES: List<Int> = listOf(3, 5, 10, 30)

        /** Millisecondi fra due foto. */
        fun intervalMillis(seconds: Int): Long = seconds.coerceAtLeast(1) * 1_000L
    }
}

/**
 * Passo della presentazione: restituisce l'indice da mostrare dopo, oppure
 * `null` quando la cartella è finita (e la presentazione va fermata).
 */
object SlideshowStep {

    fun next(index: Int, total: Int): Int? {
        if (total <= 0) return null
        val next = index + 1
        return if (next in 0 until total) next else null
    }
}

/**
 * Passo del visualizzatore con le frecce: avanti e indietro **non** girano in
 * tondo, si fermano ai bordi della cartella.
 */
object PhotoStep {

    fun next(index: Int, total: Int): Int {
        if (total <= 0) return 0
        return (index + 1).coerceIn(0, total - 1)
    }

    fun previous(index: Int, total: Int): Int {
        if (total <= 0) return 0
        return (index - 1).coerceIn(0, total - 1)
    }
}

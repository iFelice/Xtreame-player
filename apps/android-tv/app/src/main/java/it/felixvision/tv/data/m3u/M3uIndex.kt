package it.felixvision.tv.data.m3u

/** Motivo per cui un indice di liste non è utilizzabile. */
enum class M3uIndexFailure(val message: String) {
    TOO_LARGE("L'indice delle liste supera i 64 KB"),
    EMPTY("L'indice delle liste non contiene indirizzi"),
    INVALID_TEXT("L'indice delle liste non è un testo valido"),

    /**
     * Righe che non sono né commenti né indirizzi (una pagina d'errore HTML, il
     * corpo di un proxy, un file scaricato a metà). Non è "indice vuoto per
     * scelta": il contenuto è sbagliato, quindi si tiene l'ultima copia buona.
     */
    INVALID_CONTENT("L'indice delle liste contiene righe non valide"),

    /**
     * Alcuni indirizzi validi seguiti da una riga rotta: l'indice è arrivato
     * **troncato** e l'elenco che contiene è incompleto. Si usa comunque (le
     * liste che si vedono sono vere) ma l'errore resta, e non si svuota niente.
     */
    TRUNCATED("L'indice delle liste sembra incompleto");

    /**
     * Vero solo per [EMPTY]: l'indice è leggibile e senza indirizzi perché chi
     * lo pubblica lo ha scritto così. Guasti come [TRUNCATED] e
     * [INVALID_CONTENT] non svuotano niente.
     */
    val isDeliberatelyEmpty: Boolean get() = this == EMPTY

    /** Liste da tenere: nessuna per un indice vuoto per scelta, la copia per il resto. */
    fun replacement(previous: List<String>?): List<String> =
        if (isDeliberatelyEmpty) emptyList() else previous.orEmpty()
}

/** Esito dell'analisi di un indice di liste. */
sealed interface M3uIndexResult {

    /**
     * Indice leggibile. [complete] è falso quando una riga rotta fa pensare a un
     * file troncato: gli indirizzi letti valgono, ma l'elenco può essere
     * incompleto e non va trattato come "l'indice non ha liste".
     */
    data class Success(
        val urls: List<String>,
        val complete: Boolean = true,
        val warning: M3uIndexFailure? = null,
    ) : M3uIndexResult

    data class Failure(val reason: M3uIndexFailure) : M3uIndexResult
}

/**
 * Indice delle liste: un file di testo con **un indirizzo per riga**.
 *
 * ```
 * # una riga che inizia con # è un commento
 * http://server.esempio/playlist1.m3u8
 * http://server.esempio/playlist2.m3u8
 * ```
 *
 * Righe vuote e righe che iniziano con `#` sono ignorate, gli indirizzi
 * relativi scartati e i doppioni tolti. Il file non può superare
 * [MAX_INDEX_BYTES].
 *
 * Una riga che non è un indirizzo utilizzabile è un **guasto**, non un silenzio:
 * un file che ne ha solo di così è [M3uIndexFailure.INVALID_CONTENT] (una pagina
 * d'errore, il corpo di un proxy), uno che ne ha in mezzo ad alcuni validi è
 * [M3uIndexFailure.TRUNCATED] e il suo elenco può essere incompleto. Nessuno dei
 * due è un indice vuoto per scelta: quello è solo un file di commenti.
 *
 * Il riconoscimento è automatico: se il contenuto, tolto l'eventuale BOM,
 * inizia con `#EXTM3U` è una **lista** ([M3uParser]); altrimenti è un **indice**.
 */
object M3uIndex {

    /** Dimensione massima accettata per un indice: 64 KB. */
    const val MAX_INDEX_BYTES: Int = 64 * 1024

    private const val BOM = '\uFEFF'
    private const val PLAYLIST_HEADER = "#EXTM3U"

    /** Vero quando il testo è una lista M3U e non un indice. */
    fun looksLikePlaylist(text: String): Boolean =
        text.removePrefix(BOM.toString())
            .trimStart()
            .startsWith(PLAYLIST_HEADER, ignoreCase = true)

    /** Indirizzi elencati nell'indice, nell'ordine del file e senza doppioni. */
    fun parse(text: String): M3uIndexResult {
        val normalized = text
            .removePrefix(BOM.toString())
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        if (normalized.contains('\u0000')) {
            return M3uIndexResult.Failure(M3uIndexFailure.INVALID_TEXT)
        }
        if (normalized.toByteArray(Charsets.UTF_8).size > MAX_INDEX_BYTES) {
            return M3uIndexResult.Failure(M3uIndexFailure.TOO_LARGE)
        }
        val urls = LinkedHashSet<String>()
        var invalidLines = 0
        for (rawLine in normalized.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (!isAbsoluteHttpUrl(line)) {
                invalidLines += 1
                continue
            }
            urls += line
        }
        if (urls.isEmpty()) {
            // Un file di soli commenti e righe vuote è un indice vuoto per
            // scelta; uno con righe che non sono indirizzi (HTML, testo di un
            // proxy, file scaricato a metà) è un contenuto sbagliato.
            return if (invalidLines == 0) {
                M3uIndexResult.Failure(M3uIndexFailure.EMPTY)
            } else {
                M3uIndexResult.Failure(M3uIndexFailure.INVALID_CONTENT)
            }
        }
        return if (invalidLines == 0) {
            M3uIndexResult.Success(urls.toList())
        } else {
            M3uIndexResult.Success(
                urls = urls.toList(),
                complete = false,
                warning = M3uIndexFailure.TRUNCATED,
            )
        }
    }

    /**
     * Indirizzo http/https: serve solo a riconoscere una **riga rotta** (un
     * residuo di file scaricato a metà, una pagina d'errore), non a validare
     * l'indirizzo.
     *
     * Limite dichiarato: un URL troncato che resta sintatticamente valido —
     * `http://server.ese` è un ospite legittimo — non si riconosce dal testo.
     * Per quel caso c'è la guardia sul **numero** delle liste
     * ([M3uIndexIntegrity]): se l'elenco rimpicciolisce di colpo non si
     * sostituisce niente.
     */
    private fun isAbsoluteHttpUrl(value: String): Boolean {
        val lower = value.lowercase()
        if (value.any { it.isWhitespace() }) return false
        return lower.startsWith("http://") || lower.startsWith("https://")
    }
}

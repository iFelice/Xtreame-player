package it.felixvision.tv.data.m3u

import kotlinx.serialization.Serializable

/**
 * Una voce della lista M3U, come esce dal parser e come viene salvata nella
 * copia su disco.
 *
 * @property title testo dopo la virgola di `#EXTINF` (le virgole interne al
 *   titolo restano).
 * @property url indirizzo completo della voce: solo `http://` e `https://`,
 *   quelli relativi vengono scartati.
 * @property group `group-title` dell'`#EXTINF`, `null` quando manca.
 * @property tvgName `tvg-name` dell'`#EXTINF`, usato come titolo quando dopo la
 *   virgola non c'è niente; `null` quando manca.
 * @property tvgId `tvg-id` dell'`#EXTINF`, `null` quando manca.
 * @property logo `tvg-logo` dell'`#EXTINF`, `null` quando manca.
 * @property userAgent `#EXTVLCOPT:http-user-agent` della voce: molti server
 *   rispondono 403 senza l'User-Agent del browser, e le liste lo dichiarano
 *   proprio perché i player che li leggono (VLC, Kodi) lo mandino. Vale **solo
 *   per il video**.
 * @property referer `#EXTVLCOPT:http-referrer` (o `http-referer`) della voce:
 *   il Referer della pagina, richiesto da alcuni server per i film. Vale **solo
 *   per il video**.
 * @property logoUserAgent `#EXTVLCOPT:http-logo-user-agent` della voce:
 *   l'User-Agent per la **sola copertina** (`tvg-logo`). Separato di proposito
 *   da [userAgent]: i server di immagini filtrano per Referer e User-Agent in
 *   modo indipendente da quello che serve al video, e le voci M3U hanno
 *   direttive pensate per il player, non per le immagini.
 * @property logoReferer `#EXTVLCOPT:http-logo-referrer` (o
 *   `http-logo-referer`) della voce: il Referer per la sola copertina.
 * @property publishedAt `tvg-published` dell'`#EXTINF` in secondi epoch: la
 *   data di pubblicazione sul sito. È un'estensione concordata, non un
 *   attributo standard: `null` quando la lista non la dichiara. Vedi
 *   [M3uDates].
 * @property addedAt `tvg-added` dell'`#EXTINF` in secondi epoch: la data in cui
 *   la voce è entrata nella lista, sempre dichiarata dalla lista e sempre
 *   facoltativa.
 */
@Serializable
data class M3uEntry(
    val title: String = "",
    val url: String = "",
    val group: String? = null,
    val tvgName: String? = null,
    val tvgId: String? = null,
    val logo: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val logoUserAgent: String? = null,
    val logoReferer: String? = null,
    val publishedAt: Long? = null,
    val addedAt: Long? = null,
) {

    /**
     * Header HTTP che la lista chiede per **riprodurre** questa voce:
     * User-Agent e Referer da `#EXTVLCOPT`, con i nomi canonici. Vuoto quando
     * la voce non dichiara niente. Gli header delle copertine sono un'altra
     * cosa: vedi [logoHeaders] e
     * [it.felixvision.tv.data.images.ImageHeaders].
     */
    val requestHeaders: Map<String, String>
        get() = headersOf(userAgent, referer)

    /**
     * Header HTTP che la lista chiede per **scaricare la copertina** di questa
     * voce (`tvg-logo`), da `#EXTVLCOPT:http-logo-*`. Vuoto quando la voce non
     * ne dichiara: in quel caso la copertina si scarica come sempre. Non
     * eredita mai [userAgent] e [referer] del video.
     */
    val logoHeaders: Map<String, String>
        get() = headersOf(logoUserAgent, logoReferer)

    private fun headersOf(agent: String?, from: String?): Map<String, String> {
        if (agent == null && from == null) return emptyMap()
        val headers = LinkedHashMap<String, String>(2)
        agent?.let { headers["User-Agent"] = it }
        from?.let { headers["Referer"] = it }
        return headers
    }
}

/**
 * Indirizzo di riproduzione di una voce di lista, con gli header che la lista
 * chiede (`#EXTVLCOPT`). Viaggia insieme all'indirizzo fino al player, che li
 * mette sulla richiesta HTTP: senza, il server risponde 403 e la voce non parte
 * anche se l'indirizzo è giusto.
 */
data class M3uPlaybackTarget(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Copia su disco di una lista M3U, una per sorgente.
 *
 * L'indirizzo della lista non compare qui: si scarica dall'indirizzo di
 * compilazione. Le voci contengono gli indirizzi di riproduzione, quindi la
 * copia non va mai mostrata né registrata nei log.
 */
@Serializable
data class M3uPlaylist(
    val sourceId: String = "",
    val fetchedAtMillis: Long = 0L,
    val entries: List<M3uEntry> = emptyList(),
)

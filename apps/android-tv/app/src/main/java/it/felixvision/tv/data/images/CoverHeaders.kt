package it.felixvision.tv.data.images

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Header delle copertine M3U, sui soli indirizzi che li dichiarano.
 *
 * Perché serve: alcuni server di immagini rispondono 403 a una richiesta senza
 * `Referer` (e a volte senza l'`User-Agent` di un browser), anche quando
 * l'indirizzo della copertina è giusto e pubblico. Senza direttive la richiesta
 * parte con quello che mette OkHttp: `Host`, `Connection`, `Accept-Encoding` e
 * il suo `User-Agent` (`okhttp/<versione>`), mai il `Referer` e mai un
 * User-Agent da browser. La lista M3U può quindi dichiarare, voce per voce,
 * gli header della **sola copertina** (`#EXTVLCOPT:http-logo-referrer`,
 * `#EXTVLCOPT:http-logo-user-agent`), separati da quelli del video.
 *
 * Due interceptor, due compiti distinti:
 * - [CoverHeadersInterceptor] (interceptor applicativo, gira una volta per
 *   richiesta) cerca l'indirizzo in [ImageHeaders] e, se la lista dichiara
 *   qualcosa, aggiunge gli header e segna la richiesta con l'host a cui
 *   appartengono.
 * - [CoverRedirectInterceptor] (interceptor di rete, gira a **ogni** salto di
 *   redirect) toglie quegli header quando il salto porta su un altro host.
 *
 * Perché il confinamento non si può lasciare a OkHttp: seguendo un redirect
 * OkHttp ricostruisce la richiesta da quella originale e toglie da solo solo
 * `Authorization` (`RetryAndFollowUpInterceptor.buildRedirectRequest` rimuove
 * quell'unico header quando l'host cambia). Un `Referer` o un `User-Agent`
 * aggiunto da noi verrebbe quindi rimandato anche al nuovo host, che non
 * c'entra niente: sarebbe una fuga di contesto verso terzi. Il nostro
 * interceptor di rete invece vede ogni singolo salto (è dopo il gestore dei
 * redirect) e toglie gli header prima che partano.
 *
 * Le richieste senza header dichiarati non vengono toccate in nessun modo: chi
 * non usa le direttive `http-logo-*` ha esattamente il comportamento di prima.
 */
class CoverHeadersInterceptor(
    private val lookup: (String) -> Map<String, String> = ImageHeaders::headersFor,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val declared = lookup(request.url.toString())
        if (declared.isEmpty()) return chain.proceed(request)

        // Un header già presente sulla richiesta vince: se un giorno un
        // chiamante vorrà imporre il proprio Referer, la lista non lo
        // sovrascrive.
        val builder = request.newBuilder()
        val applied = ArrayList<String>(declared.size)
        for ((name, value) in declared) {
            if (request.header(name) != null) continue
            builder.header(name, value)
            applied += name
        }
        if (applied.isEmpty()) return chain.proceed(request)
        val scope = CoverHeaderScope(host = request.url.host, headerNames = applied)
        return chain.proceed(builder.tag(CoverHeaderScope::class.java, scope).build())
    }
}

/**
 * Toglie gli header della copertina quando un redirect porta la richiesta su un
 * altro host.
 *
 * Gli header valgono per l'host che li ha dichiarati: se
 * `cdn.esempio/cover.jpg` risponde `302` verso `altro.esempio/x.jpg`, la
 * richiesta a `altro.esempio` parte **senza** `Referer` e **senza**
 * `User-Agent` della lista. Tornando sull'host originale non vengono
 * rimessi: un salto su un altro host chiude la catena.
 */
class CoverRedirectInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val scope = request.tag(CoverHeaderScope::class.java) ?: return chain.proceed(request)
        if (scope.allows(request)) return chain.proceed(request)
        return chain.proceed(scope.strip(request))
    }
}

/**
 * Host a cui appartengono gli header di una copertina e nomi degli header
 * aggiunti. Viaggia come tag della [Request], quindi sopravvive ai redirect
 * (OkHttp ricostruisce la richiesta da quella originale, tag compresi).
 */
internal data class CoverHeaderScope(
    val host: String,
    val headerNames: List<String>,
) {

    /** Vero quando la richiesta resta sull'host che ha dichiarato gli header. */
    fun allows(request: Request): Boolean = request.url.host.equals(host, ignoreCase = true)

    /** La stessa richiesta senza gli header della lista. */
    fun strip(request: Request): Request {
        val builder = request.newBuilder()
        for (name in headerNames) builder.removeHeader(name)
        return builder.build()
    }
}

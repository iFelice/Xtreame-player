package it.felixvision.tv.data.archive

import android.util.Xml
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser

/**
 * Client WebDAV **in sola lettura**, scritto a mano su OkHttp: nessuna libreria
 * nuova. Usa soltanto `PROPFIND` (Depth: 1) e `GET` — anche con `Range` per la
 * ripresa dei video — e non esiste nel codice una richiesta che scriva sul
 * server: `PUT`, `DELETE`, `MKCOL`, `MOVE`, `COPY` e `PROPPATCH` non sono
 * rappresentabili ([DavMethod] è un insieme chiuso).
 *
 * ## Autenticazione
 *
 * Basic, e **solo per l'host dell'archivio** ([ArchiveAddresses.originOf]).
 * L'intestazione `Authorization` viene aggiunta a mano all'ultima richiesta:
 * OkHttp non la riapplica mai da sé sui redirect e sull'authenticator non si
 * mette niente, quindi una risposta 3xx verso un altro host non porta con sé
 * le credenziali. I redirect sono seguiti a mano ([MAX_REDIRECTS]) e oltre a
 * quello di troppo la richiesta si ferma.
 *
 * ## Sicurezza dei log
 *
 * Nessun indirizzo completo compare nei log: si passa da [logTarget], che
 * lascia solo schema e host oscurato (`https://…`) e non tocca mai utente,
 * password o percorso.
 */
class WebDavClient(
    http: OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    /**
     * Client dell'archivio: lo stesso pool di connessioni dell'app, ma con i
     * redirect decisi a mano (nessun ricopio automatico di intestazioni verso
     * altri host).
     */
    private val client: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Legge una cartella con `PROPFIND` e `Depth: 1` e restituisce solo
     * cartelle, video e foto, in ordine naturale. La cartella stessa, che il
     * server ripete fra i figli, non compare.
     */
    suspend fun list(
        folderUrl: String,
        credentials: ArchiveCredentials,
    ): DavResult = withContext(io) {
        val body = PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE)
        val request = requestBuilder(folderUrl)
            ?.header("Depth", "1")
            ?.method(DavMethod.PROPFIND.name, body)
            ?.build()
            ?: return@withContext DavResult.Failure(ArchiveError.NOT_ALLOWED)
        when (val result = execute(request, credentials, folderUrl)) {
            is RawResult.Failure -> DavResult.Failure(result.error)
            is RawResult.Success -> result.response.use { response ->
                val folder = response.request.url.toString() // indirizzo effettivo dopo i redirect
                val parsed = DavMultiStatusParser.parse(response.body.byteStream(), folder)
                    ?: return@use DavResult.Failure(ArchiveError.INVALID_RESPONSE)
                DavResult.Success(entries = ArchiveFiles.visibleEntries(parsed, folder))
            }
        }
    }

    /**
     * Prova la radice di un archivio: un `PROPFIND` con `Depth: 0`. Serve al
     * pulsante "Prova connessione" delle Impostazioni, che distingue
     * credenziali sbagliate, indirizzo inesistente, timeout e indirizzo non
     * consentito.
     */
    suspend fun probeRoot(
        rootUrl: String,
        credentials: ArchiveCredentials,
    ): DavProbeResult = withContext(io) {
        val body = PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE)
        val request = requestBuilder(rootUrl)
            ?.header("Depth", "0")
            ?.method(DavMethod.PROPFIND.name, body)
            ?.build()
            ?: return@withContext DavProbeResult.Failure(ArchiveError.NOT_ALLOWED)
        when (val result = execute(request, credentials, rootUrl)) {
            is RawResult.Failure -> DavProbeResult.Failure(result.error)
            is RawResult.Success -> result.response.use { response ->
                // Il corpo non ci serve: la risposta 207 (o 200) è già la prova
                // che indirizzo e credenziali vanno bene.
                DavProbeResult.Ok
            }
        }
    }

    /** GET con limite di dimensione per le foto. I video usano [openVideo]. */
    suspend fun download(
        url: String,
        credentials: ArchiveCredentials,
        rangeStart: Long? = null,
        maxBytes: Long = DEFAULT_MAX_BYTES,
    ): ArchiveFileResult = withContext(io) {
        val builder = requestBuilder(url)
            ?: return@withContext ArchiveFileResult.Failure(ArchiveError.NOT_ALLOWED)
        if (rangeStart != null && rangeStart > 0L) builder.header("Range", "bytes=$rangeStart-")
        val request = builder.get().build()
        when (val result = execute(request, credentials, url)) {
            is RawResult.Failure -> ArchiveFileResult.Failure(result.error)
            is RawResult.Success -> result.response.use { response ->
                val declared = response.body.contentLength()
                if (declared > maxBytes) return@use ArchiveFileResult.Failure(ArchiveError.SERVER_ERROR)
                val bytes = runCatching { readCapped(response.body.byteStream(), maxBytes) }
                    .getOrElse { return@use ArchiveFileResult.Failure(ArchiveError.UNKNOWN) }
                ArchiveFileResult.Success(bytes)
            }
        }
    }

    /**
     * GET in streaming, senza il limite delle foto. L'origine di fiducia viene
     * dalla configurazione, mai dall'href del file. Il chiamante chiude la risposta.
     */
    internal fun openVideo(
        archive: Archive,
        video: ArchiveEntry,
        offset: Long,
        onCall: (Call) -> Unit,
    ): Response {
        if (!archive.enabled || video.kind != ArchiveKind.VIDEO || offset < 0L) {
            throw ArchiveVideoException(ArchiveError.NOT_ALLOWED)
        }
        val request = requestBuilder(video.url)
            ?.header("Accept-Encoding", "identity")
            ?.apply { if (offset > 0L) header("Range", "bytes=$offset-") }
            ?.get()
            ?.build() ?: throw ArchiveVideoException(ArchiveError.NOT_ALLOWED)
        val result = execute(request, archive.credentials, archive.url) { call ->
            // Un film può durare ore: restano i timeout di connessione e di
            // singola lettura, non i 30 s complessivi di una richiesta WebDAV.
            call.timeout().clearTimeout()
            onCall(call)
        }
        return when (result) {
            is RawResult.Success -> result.response
            is RawResult.Failure -> throw ArchiveVideoException(result.error)
        }
    }

    /**
     * Lettura per la griglia. Stessa verifica dell'origine del player, ma senza
     * togliere il timeout, senza cache su disco e senza GET video a fine aperta.
     */
    internal fun openPreview(
        archive: Archive,
        entry: ArchiveEntry,
        offset: Long = 0L,
        onCall: (Call) -> Unit,
    ): Response {
        if (!archive.enabled || entry.isFolder || offset !in 0L..(Long.MAX_VALUE - PREVIEW_RANGE_BYTES)) {
            throw ArchiveVideoException(ArchiveError.NOT_ALLOWED)
        }
        val request = requestBuilder(entry.url)
            ?.header("Accept-Encoding", "identity")
            ?.header("Cache-Control", "no-store")
            ?.apply {
                if (entry.kind == ArchiveKind.VIDEO) {
                    header("Range", "bytes=$offset-${offset + PREVIEW_RANGE_BYTES - 1}")
                }
            }
            ?.get()
            ?.build() ?: throw ArchiveVideoException(ArchiveError.NOT_ALLOWED)
        return when (val result = execute(request, archive.credentials, archive.url, onCall)) {
            is RawResult.Success -> result.response
            is RawResult.Failure -> throw ArchiveVideoException(result.error)
        }
    }

    /**
     * Esegue la richiesta seguendo a mano i redirect. Restituisce la risposta
     * solo per 2xx; ogni altro codice diventa un [ArchiveError] con messaggio
     * già leggibile.
     *
     * [archiveUrl] è l'indirizzo dell'archivio: l'intestazione di
     * autenticazione viene messa solo se la richiesta finisce sullo stesso
     * host ([ArchiveAddresses.originOf]).
     */
    private fun execute(
        request: Request,
        credentials: ArchiveCredentials,
        archiveUrl: String,
        onCall: (Call) -> Unit = {},
    ): RawResult {
        val archiveOrigin = ArchiveAddresses.originOf(archiveUrl)
            ?: return RawResult.Failure(ArchiveError.NOT_ALLOWED)
        var current = request
        var hops = 0
        while (true) {
            val origin = ArchiveAddresses.originOf(current.url.toString())
                ?: return RawResult.Failure(ArchiveError.NOT_ALLOWED)
            // Le credenziali viaggiano solo verso l'host dell'archivio: un
            // redirect altrove le toglie (e viene comunque rifiutato).
            if (origin != archiveOrigin) return RawResult.Failure(ArchiveError.NOT_ALLOWED)
            val authorized = current.newBuilder()
                .header("Authorization", credentials.basicHeader())
                .build()
            val response = try {
                client.newCall(authorized).also(onCall).execute()
            } catch (timeout: InterruptedIOException) {
                return RawResult.Failure(ArchiveError.TIMEOUT)
            } catch (unknownHost: UnknownHostException) {
                return RawResult.Failure(ArchiveError.NO_NETWORK)
            } catch (socket: java.net.SocketException) {
                return RawResult.Failure(ArchiveError.NO_NETWORK)
            } catch (io: IOException) {
                return RawResult.Failure(ArchiveError.UNKNOWN)
            }
            if (response.isRedirect) {
                val location = response.header("Location")
                response.close()
                hops++
                if (hops > MAX_REDIRECTS || location.isNullOrBlank()) {
                    return RawResult.Failure(ArchiveError.UNKNOWN)
                }
                val nextUrl = current.url.resolve(location)
                    ?: return RawResult.Failure(ArchiveError.UNKNOWN)
                // Un redirect verso un host diverso non si segue affatto: non
                // c'è motivo di parlare con un altro server.
                if (ArchiveAddresses.originOf(nextUrl.toString()) != archiveOrigin) {
                    return RawResult.Failure(ArchiveError.NOT_ALLOWED)
                }
                current = current.newBuilder().url(nextUrl).build()
                continue
            }
            val code = response.code
            return when {
                code == 401 || code == 403 -> {
                    response.close()
                    RawResult.Failure(ArchiveError.UNAUTHORIZED)
                }
                code == 404 -> {
                    response.close()
                    RawResult.Failure(ArchiveError.NOT_FOUND)
                }
                code == 408 || code == 504 -> {
                    response.close()
                    RawResult.Failure(ArchiveError.TIMEOUT)
                }
                code in 200..299 -> RawResult.Success(response)
                else -> {
                    response.close()
                    RawResult.Failure(ArchiveError.SERVER_ERROR)
                }
            }
        }
    }

    /** Costruttore di richieste: `null` se l'indirizzo non è un URL HTTP valido. */
    private fun requestBuilder(url: String): Request.Builder? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        return Request.Builder().url(parsed)
    }

    private fun readCapped(stream: InputStream, maxBytes: Long): ByteArray {
        val buffer = ByteArray(16 * 1024)
        val output = java.io.ByteArrayOutputStream()
        var total = 0L
        stream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("File oltre il limite")
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private sealed interface RawResult {
        data class Success(val response: Response) : RawResult
        data class Failure(val error: ArchiveError) : RawResult
    }

    companion object {

        /** Metodi HTTP rappresentabili dal client: **solo** lettura. */
        enum class DavMethod { PROPFIND, GET }

        /** Nomi dei soli metodi rappresentabili, per i test. */
        val ALLOWED_METHODS: Set<String> = DavMethod.entries.mapTo(LinkedHashSet()) { it.name }

        /** Metodi vietati: esistono qui solo per i test, non si usano mai. */
        val FORBIDDEN_METHODS: Set<String> =
            setOf("PUT", "DELETE", "MKCOL", "MOVE", "COPY", "PROPPATCH", "LOCK", "UNLOCK")

        /** Redirect seguiti al massimo; oltre, la richiesta si ferma. */
        const val MAX_REDIRECTS = 3

        internal const val PREVIEW_RANGE_BYTES = 256L * 1024L

        /** Dimensione massima di un file scaricato (una foto): 40 MB. */
        const val DEFAULT_MAX_BYTES = 40L * 1024L * 1024L

        /** Corpo del PROPFIND: le proprietà che leggiamo. */
        val PROPFIND_BODY: String = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:resourcetype/>
                <d:getcontentlength/>
                <d:getlastmodified/>
                <d:getcontenttype/>
              </d:prop>
            </d:propfind>
        """.trimIndent()

        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()

        /** Nome host oscurato per i log: `https://…`. */
        fun logTarget(url: String?): String {
            val raw = url?.takeIf { it.isNotBlank() } ?: return ""
            val scheme = raw.substringBefore("://", "").lowercase()
            return if (scheme.isEmpty()) "…" else "$scheme://…"
        }

        /**
         * Client per l'archivio, con i tempi che servono a distinguere un
         * timeout da un errore di rete. Costruito sopra l'[OkHttpClient]
         * dell'app: nessuna nuova connessione né nuovo pool di thread.
         */
        fun withDefaults(http: OkHttpClient): WebDavClient {
            val tuned = http.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
            return WebDavClient(tuned)
        }

        const val CONNECT_TIMEOUT_SECONDS = 10L
        const val READ_TIMEOUT_SECONDS = 20L
        const val CALL_TIMEOUT_SECONDS = 30L
    }
}

/** Esito di "Prova connessione". */
sealed interface DavProbeResult {

    /** 207 (o 200) sulla radice: indirizzo e credenziali vanno bene. */
    data object Ok : DavProbeResult

    data class Failure(val error: ArchiveError) : DavProbeResult {
        val message: String get() = error.message
    }
}

/**
 * Credenziali dell'archivio come circolano nell'app.
 *
 * `toString` è sostituito: questa classe non può finire in un log con la
 * password, nemmeno per sbaglio.
 */
class ArchiveCredentials(
    val username: String,
    val password: String,
) {
    private val header: String by lazy { Credentials.basic(username, password, Charsets.UTF_8) }

    /** Valore di `Authorization: Basic …`, costruito una volta sola. */
    fun basicHeader(): String = header

    override fun toString(): String = "ArchiveCredentials(username=$username, password=***)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArchiveCredentials) return false
        return username == other.username && password == other.password
    }

    override fun hashCode(): Int = 31 * username.hashCode() + password.hashCode()

    companion object {
        /** Credenziali vuote: un archivio senza utente né password. */
        val EMPTY = ArchiveCredentials(username = "", password = "")
    }
}

/**
 * Interfaccia usata dall'interfaccia e dai test: due sole letture, nessuna
 * scrittura.
 */
interface DavReader {

    suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult

    suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult

    suspend fun download(
        url: String,
        credentials: ArchiveCredentials,
        rangeStart: Long? = null,
    ): ArchiveFileResult
}

/** [WebDavClient] vista come [DavReader]. */
class WebDavReader(private val client: WebDavClient) : DavReader {

    override suspend fun list(folderUrl: String, credentials: ArchiveCredentials): DavResult =
        client.list(folderUrl, credentials)

    override suspend fun probeRoot(rootUrl: String, credentials: ArchiveCredentials): DavProbeResult =
        client.probeRoot(rootUrl, credentials)

    override suspend fun download(
        url: String,
        credentials: ArchiveCredentials,
        rangeStart: Long?,
    ): ArchiveFileResult = client.download(url, credentials, rangeStart)
}

/**
 * Analizzatore delle risposte **207 Multi-Status** con `XmlPullParser` di
 * Android (nessuna libreria XML aggiunta).
 *
 * Gestisce:
 * - `href` **codificati** (`%20`, `%C3%A8`, …): vengono decodificati per il
 *   nome visibile e ricomposti come indirizzo assoluto;
 * - `href` **relativi** (`/dav/Film/`, `Film/`, `../Foto/`): risolti rispetto
 *   all'indirizzo della cartella richiesta;
 * - `resourcetype` con figlio `collection`: è una cartella;
 * - `getcontentlength` (anche con valore non numerico: resta `null`),
 *   `getlastmodified`, `getcontenttype`.
 */
object DavMultiStatusParser {

    /** Una riga grezza: nome e indirizzo, prima dei filtri dell'archivio. */
    data class Response(val href: String, val isCollection: Boolean, val size: Long?, val lastModified: String?, val contentType: String?)

    /**
     * Interpreta il corpo XML e restituisce le voci visibili dell'archivio
     * (cartelle, video, foto) risolte rispetto a [folderUrl], oppure `null` se
     * il corpo non è un multi-status leggibile.
     */
    fun parse(stream: InputStream, folderUrl: String): List<ArchiveEntry>? {
        val folder = folderUrl.toHttpUrlOrNull() ?: return null
        // La radice salvata è senza barra finale. Per gli href relativi è
        // una cartella: /dav/film + clip.mov deve dare /dav/film/clip.mov.
        val base = if (folder.encodedPath.endsWith('/')) folder else folder.newBuilder().addPathSegment("").build()
        val rows = runCatching { readResponses(stream) }.getOrNull() ?: return null
        val entries = ArrayList<ArchiveEntry>(rows.size)
        for (row in rows) {
            if (row.href.isBlank()) continue
            val resolved = base.resolve(row.href) ?: continue
            // Nemmeno una sottocartella può cambiare l'origine delle credenziali.
            if (resolved.scheme != base.scheme || resolved.host != base.host || resolved.port != base.port) continue
            val name = nameOf(resolved.encodedPath)
            val kind = ArchiveFiles.kindOf(name, row.isCollection) ?: continue
            entries += ArchiveEntry(
                name = name,
                url = resolved.toString(),
                kind = kind,
                sizeBytes = row.size,
                lastModified = row.lastModified,
                contentType = row.contentType,
            )
        }
        return entries
    }

    /** Righe grezze, nell'ordine del documento. */
    fun readResponses(stream: InputStream): List<Response> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(stream, null)
        // Una risposta di login o testo libero non è una cartella vuota.
        require(parser.nextTag() == XmlPullParser.START_TAG && tagName(parser.name) == "multistatus")
        val rows = ArrayList<Response>()
        var href: String? = null
        var isCollection = false
        var size: Long? = null
        var lastModified: String? = null
        var contentType: String? = null
        var insideCollection = 0
        var inResponse = false
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    // I nomi arrivano con il prefisso del namespace (`d:href`):
                    // qui conta l'ultima parte, così lo stesso codice legge
                    // risposte con prefissi diversi o senza prefisso.
                    when (tagName(parser.name)) {
                        "response" -> {
                            inResponse = true
                            href = null
                            isCollection = false
                            size = null
                            lastModified = null
                            contentType = null
                        }
                        "href" -> href = parser.nextText().trim()
                        "collection" -> {
                            isCollection = true
                            insideCollection++
                        }
                        "getcontentlength" -> size = parser.nextText().trim().toLongOrNull()
                        "getlastmodified" -> lastModified = parser.nextText().trim()
                        "getcontenttype" -> contentType = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (tagName(parser.name)) {
                        "response" -> {
                            if (inResponse && !href.isNullOrBlank()) {
                                rows += Response(
                                    href = href.orEmpty(),
                                    isCollection = isCollection,
                                    size = size,
                                    lastModified = lastModified,
                                    contentType = contentType,
                                )
                            }
                            inResponse = false
                        }
                        "collection" -> if (insideCollection > 0) insideCollection--
                    }
                }
            }
            event = parser.next()
        }
        return rows
    }

    /**
     * Nome del tag senza prefisso di namespace, in minuscolo: `d:href` → `href`.
     */
    internal fun tagName(qualified: String?): String =
        qualified.orEmpty().substringAfter(':').lowercase()

    /**
     * Nome visibile dell'ultimo segmento di percorso, già decodificato. Per la
     * radice (`/`) vale il solo host, così la riga della cartella stessa non
     * resta vuota.
     */
    fun nameOf(encodedPath: String): String {
        val trimmed = encodedPath.trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val segment = trimmed.substringAfterLast('/')
        return runCatching { java.net.URLDecoder.decode(segment, "UTF-8") }.getOrDefault(segment)
    }
}

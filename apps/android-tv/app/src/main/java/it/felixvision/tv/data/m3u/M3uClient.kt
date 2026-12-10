package it.felixvision.tv.data.m3u

import it.felixvision.tv.core.AppLog
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Motivo per cui il download della lista non è riuscito. */
enum class M3uFetchFailure(val defaultMessage: String) {

    NOT_FOUND("Lista non trovata (404)"),
    RATE_LIMITED("Troppe richieste alla lista (429)"),
    SERVER_ERROR("La lista ha risposto con un errore"),
    TIMEOUT("La lista non ha risposto in tempo"),
    UNREACHABLE("Lista non raggiungibile"),
    TOO_LARGE("La lista supera i 5 MB"),
    INVALID("Il file non è una lista M3U valida"),
    HLS("Il file è una playlist HLS, non una lista M3U"),
}

/** Esito del download e dell'analisi di una lista. */
sealed interface M3uFetchResult {

    data class Success(val entries: List<M3uEntry>) : M3uFetchResult

    /**
     * Errore con messaggio già pronto per l'interfaccia. Non contiene mai
     * l'indirizzo della lista né quello delle voci.
     */
    data class Failure(
        val reason: M3uFetchFailure,
        val detail: String? = null,
    ) : M3uFetchResult {
        val message: String get() = detail?.let { "${reason.defaultMessage} ($it)" } ?: reason.defaultMessage
    }
}

/** Esito del download del solo testo (lista o indice). */
sealed interface M3uTextResult {

    data class Success(val text: String) : M3uTextResult

    data class Failure(val error: M3uFetchResult.Failure) : M3uTextResult
}

/**
 * Scarica e analizza una lista M3U.
 *
 * - il download e l'analisi avvengono fuori dal thread principale
 *   ([Dispatchers.IO]);
 * - il corpo viene letto al massimo fino a [M3uParser.MAX_PLAYLIST_BYTES]: oltre
 *   quella soglia la lista viene scartata, anche quando il server non dichiara
 *   `Content-Length`;
 * - 404, 429, timeout e file non valido tornano come [M3uFetchResult.Failure],
 *   senza eccezioni al chiamante e senza numeri di indirizzo nei messaggi.
 */
class M3uClient(
    private val http: OkHttpClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    suspend fun fetch(url: String): M3uFetchResult = when (val text = fetchText(url)) {
        is M3uTextResult.Success -> when (val parsed = M3uParser.parse(text.text)) {
            is M3uParseResult.Success -> M3uFetchResult.Success(parsed.entries)
            is M3uParseResult.Failure -> M3uFetchResult.Failure(
                reason = when (parsed.reason) {
                    M3uFailure.HLS_PLAYLIST -> M3uFetchFailure.HLS
                    M3uFailure.TOO_LARGE -> M3uFetchFailure.TOO_LARGE
                    M3uFailure.NOT_A_LIST,
                    M3uFailure.INVALID_TEXT,
                    -> M3uFetchFailure.INVALID
                },
            )
        }
        is M3uTextResult.Failure -> text.error
    }

    /**
     * Scarica il testo grezzo: una lista M3U oppure un indice di liste. Serve a
     * distinguere i due casi dal contenuto (`#EXTM3U`), non dall'estensione.
     */
    suspend fun fetchText(url: String): M3uTextResult = withContext(io) {
        val httpUrl = url.trim().takeIf { it.isNotEmpty() }?.toHttpUrlOrNull()
            ?: return@withContext M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.INVALID))
        if (httpUrl.scheme != "http" && httpUrl.scheme != "https") {
            return@withContext M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.INVALID))
        }
        val request = Request.Builder()
            .url(httpUrl)
            .get()
            .header("Accept", "application/x-mpegurl, audio/mpegurl, text/plain, */*")
            .build()
        try {
            attempt(request)
        } catch (timeout: InterruptedIOException) {
            AppLog.warn("Indice M3U: lettura scaduta (${timeout.javaClass.simpleName})")
            M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.TIMEOUT))
        } catch (error: IOException) {
            // Il messaggio dell'eccezione distingue i casi che l'utente vede uguali:
            // "Connection refused" (nessuno ascolta su 127.0.0.1:8099, quindi
            // l'inoltro manca), "unexpected end of stream" (la risposta si è
            // chiusa a metà), "failed to connect to /127.0.0.1" (nessuna rotta).
            // Senza questa riga una rilettura fallita non lasciava traccia.
            AppLog.warn(
                "Indice M3U: lettura fallita (${error.javaClass.simpleName}: ${error.message})",
            )
            M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.UNREACHABLE))
        }
    }

    /**
     * Una richiesta, con **un solo** secondo tentativo quando la connessione
     * arriva dal pool già chiusa dall'altra parte.
     *
     * `retryOnConnectionFailure(false)` è voluto (un errore del server deve
     * arrivare subito all'interfaccia), ma una connessione keep-alive che
     * l'altra parte ha chiuso — l'inoltro `adb reverse` che si riapre, il server
     * mock riavviato, un proxy che chiude dopo poco — produce "connection reset"
     * o "unexpected end of stream" **prima** che la richiesta arrivi al server.
     * Dal lato del server non si vede nessun GET e l'app direbbe "lista non
     * raggiungibile" pur essendo tutto raggiungibile.
     *
     * Non si ritenta su "connection refused" (nessuno ascolta: ritentare non
     * cambierebbe niente) né sugli errori del server.
     */
    private fun attempt(request: Request): M3uTextResult {
        var lastError: IOException? = null
        for (tentativo in 1..2) {
            try {
                http.newCall(request).execute().use { response -> return map(response) }
            } catch (error: IOException) {
                lastError = error
                if (tentativo == 1 && isStaleConnection(error)) {
                    AppLog.warn(
                        "Indice M3U: connessione già chiusa (${error.javaClass.simpleName}: " +
                            "${error.message}), un secondo tentativo",
                    )
                    continue
                }
                throw error
            }
        }
        throw lastError ?: IOException("nessuna risposta")
    }

    /** Esito di una risposta HTTP, senza eccezioni per i codici d'errore. */
    private fun map(response: okhttp3.Response): M3uTextResult = when {
        response.code == 404 -> M3uTextResult.Failure(
            M3uFetchResult.Failure(M3uFetchFailure.NOT_FOUND),
        )
        response.code == 429 -> M3uTextResult.Failure(
            M3uFetchResult.Failure(M3uFetchFailure.RATE_LIMITED),
        )
        !response.isSuccessful -> M3uTextResult.Failure(
            M3uFetchResult.Failure(M3uFetchFailure.SERVER_ERROR, detail = response.code.toString()),
        )
        else -> {
            val body = response.body
            if (body.contentLength() > M3uParser.MAX_PLAYLIST_BYTES) {
                M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.TOO_LARGE))
            } else {
                val bytes = readLimited(body.byteStream())
                if (bytes == null) {
                    M3uTextResult.Failure(M3uFetchResult.Failure(M3uFetchFailure.TOO_LARGE))
                } else {
                    M3uTextResult.Success(M3uParser.decode(bytes))
                }
            }
        }
    }

    /**
     * La connessione è stata chiusa dall'altra parte (o era già chiusa) prima di
     * una risposta: è il caso in cui vale la pena riaprirla. "Connection refused"
     * no: lì non ascolta nessuno, e dirlo subito è più utile.
     */
    private fun isStaleConnection(error: IOException): Boolean {
        if (error is java.net.SocketException || error is java.io.EOFException) return true
        val text = error.message.orEmpty().lowercase()
        return STALE_CONNECTION_MARKERS.any { text.contains(it) }
    }

    /** Legge al massimo un byte oltre il limite, per accorgersi del superamento. */
    private fun readLimited(stream: InputStream): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > M3uParser.MAX_PLAYLIST_BYTES) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private companion object {
        const val READ_BUFFER_BYTES = 16 * 1024

        /** Sottostringhe con cui OkHttp descrive una connessione tenuta viva e chiusa. */
        val STALE_CONNECTION_MARKERS = listOf(
            "unexpected end of stream",
            "connection reset",
            "broken pipe",
            "connection shut down",
            "stream was reset",
        )
    }
}

package it.felixvision.tv.data.images

import it.felixvision.tv.data.m3u.M3uEntry
import it.felixvision.tv.data.m3u.M3uLibrary
import it.felixvision.tv.data.m3u.M3uParseResult
import it.felixvision.tv.data.m3u.M3uParser
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Header delle copertine sulla richiesta vera: dal testo della lista fino
 * all'`HTTP` che parte, con [MockWebServer] al posto del server.
 *
 * Copre i quattro casi che contano:
 * - un indirizzo con `#EXTVLCOPT:http-logo-*` riceve `Referer` e `User-Agent`;
 * - un indirizzo senza direttive (le liste che funzionano già) non riceve
 *   **nessun** header in più: niente `Referer`, e resta l'`User-Agent` di
 *   OkHttp (`okhttp/<versione>`), non quello di un browser;
 * - le direttive del video (`http-referrer`) non finiscono sulla copertina;
 * - un redirect verso un **altro host** non porta con sé gli header, mentre un
 *   redirect sullo stesso host li conserva.
 *
 * Nessun indirizzo reale: l'unico host vero è `127.0.0.1` di MockWebServer. Il
 * redirect "verso un altro host" usa un nome che non esiste (`cdn.altro.esempio`)
 * risolto su `127.0.0.1` da un [Dns] finto: per OkHttp è un host diverso, per la
 * rete locale è lo stesso server.
 */
class CoverHeadersRequestTest {

    private lateinit var server: MockWebServer

    private val referer = "https://www.sito.esempio/"
    private val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0"

    @Before
    fun setUp() {
        ImageHeaders.clear()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        ImageHeaders.clear()
    }

    /**
     * Il client vero dell'app (interceptor compresi), con il solo DNS cambiato:
     * ogni nome risolve su `127.0.0.1`, così anche un redirect verso un altro
     * host arriva a MockWebServer senza uscire dalla macchina.
     */
    private fun client(): OkHttpClient = FvpImageLoader.createImageHttpClient()
        .newBuilder()
        .dns(Dns { listOf(InetAddress.getByName("127.0.0.1")) })
        .build()

    private fun coverUrl(path: String = "/cover.jpg"): String =
        "http://${server.hostName}:${server.port}$path"

    private fun imageResponse(): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "image/jpeg")
        .setBody("immagine")

    private fun fetch(url: String) = client().newCall(Request.Builder().url(url).build()).execute()

    /** La prossima richiesta arrivata al server: un test non resta appeso. */
    private fun nextRequest() = server.takeRequest(2, TimeUnit.SECONDS)
        ?: error("nessuna richiesta arrivata al server")

    @Test
    fun `la copertina dichiarata riceve referer e user-agent`() {
        val url = coverUrl()
        ImageHeaders.register("s1", mapOf(url to mapOf("Referer" to referer, "User-Agent" to userAgent)))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val request = nextRequest()
        assertEquals(referer, request.getHeader("Referer"))
        assertEquals(userAgent, request.getHeader("User-Agent"))
    }

    @Test
    fun `una copertina senza direttive resta senza header`() {
        // È il caso delle liste che funzionano oggi (hdporn92): il registro è
        // vuoto per questo indirizzo, quindi la richiesta è identica a prima.
        val url = coverUrl()
        ImageHeaders.register("s1", mapOf(coverUrl("/altra.jpg") to mapOf("Referer" to referer)))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val request = nextRequest()
        assertNull(request.getHeader("Referer"))
        // OkHttp manda il suo `User-Agent: okhttp/5.5.0`, non quello di un
        // browser: è questo (con il Referer mancante) che fa rispondere 403 ai
        // server che filtrano. La richiesta resta identica a prima.
        assertNotEquals(userAgent, request.getHeader("User-Agent"))
    }

    @Test
    fun `le direttive del video non arrivano alla copertina`() {
        // Lista vera, con soli header di riproduzione, e nessuna direttiva per
        // il logo: la copertina deve partire pulita.
        val url = coverUrl()
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="$url",Video uno
            #EXTVLCOPT:http-referrer=$referer
            #EXTVLCOPT:http-user-agent=PlayerTV/1.0
            http://video.esempio/uno.mp4
        """.trimIndent()
        val entries = (M3uParser.parse(playlist) as M3uParseResult.Success).entries
        ImageHeaders.register("s1", M3uLibrary.logoHeaders(entries))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val request = nextRequest()
        assertNull(request.getHeader("Referer"))
        assertNotEquals(userAgent, request.getHeader("User-Agent"))
    }

    @Test
    fun `dalla direttiva della lista fino alla richiesta`() {
        // Il percorso completo: testo M3U → parser → M3uLibrary → registro →
        // client delle immagini.
        val url = coverUrl()
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-logo="$url",Video uno
            #EXTVLCOPT:http-logo-referrer=$referer
            #EXTVLCOPT:http-logo-user-agent=$userAgent
            http://video.esempio/uno.mp4
        """.trimIndent()
        val entries = (M3uParser.parse(playlist) as M3uParseResult.Success).entries
        ImageHeaders.register("s1", M3uLibrary.logoHeaders(entries))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val request = nextRequest()
        assertEquals(referer, request.getHeader("Referer"))
        assertEquals(userAgent, request.getHeader("User-Agent"))
    }

    @Test
    fun `un redirect sullo stesso host conserva gli header`() {
        val url = coverUrl("/cover.jpg")
        ImageHeaders.register("s1", mapOf(url to mapOf("Referer" to referer, "User-Agent" to userAgent)))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/spostata.jpg"))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        assertEquals(referer, nextRequest().getHeader("Referer"))
        val second = nextRequest()
        assertEquals("/spostata.jpg", second.path)
        assertEquals(referer, second.getHeader("Referer"))
        assertEquals(userAgent, second.getHeader("User-Agent"))
    }

    @Test
    fun `un redirect verso un altro host non porta gli header`() {
        val url = coverUrl("/cover.jpg")
        ImageHeaders.register("s1", mapOf(url to mapOf("Referer" to referer, "User-Agent" to userAgent)))
        // Stesso server, host diverso: per OkHttp è un altro host, ed è quello
        // che conta. Il Referer e l'User-Agent della lista non devono uscire.
        val elsewhere = "http://cdn.altro.esempio:${server.port}/remota.jpg"
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val first = nextRequest()
        assertEquals(referer, first.getHeader("Referer"))
        val second = nextRequest()
        assertEquals(elsewhere, second.requestUrl.toString())
        assertNull(second.getHeader("Referer"))
        assertNotEquals(userAgent, second.getHeader("User-Agent"))
    }

    @Test
    fun `un redirect di un'immagine senza header resta senza header`() {
        // Regressione opposta: chi non dichiara niente non deve essere toccato
        // nemmeno quando il server lo sposta su un altro host.
        val url = coverUrl("/cover.jpg")
        val elsewhere = "http://cdn.altro.esempio:${server.port}/remota.jpg"
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", elsewhere))
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        nextRequest()
        val second = nextRequest()
        assertNull(second.getHeader("Referer"))
        assertNotEquals(userAgent, second.getHeader("User-Agent"))
    }

    @Test
    fun `un header gia presente non viene sovrascritto`() {
        val url = coverUrl()
        ImageHeaders.register("s1", mapOf(url to mapOf("Referer" to referer)))
        server.enqueue(imageResponse())

        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://mio.esempio/")
            .build()
        client().newCall(request).execute().use { it.body.string() }

        assertEquals("https://mio.esempio/", nextRequest().getHeader("Referer"))
    }

    @Test
    fun `il registro vuoto lascia il client come prima`() {
        // Nessuna lista con direttive: nessuna modifica alle richieste.
        assertTrue(ImageHeaders.isEmpty())
        val url = coverUrl()
        server.enqueue(imageResponse())

        fetch(url).use { it.body.string() }

        val request = nextRequest()
        assertNull(request.getHeader("Referer"))
        assertNotEquals(userAgent, request.getHeader("User-Agent"))
    }

    @Test
    fun `le voci senza logo non registrano niente`() {
        val entries = listOf(
            M3uEntry(url = "http://video.esempio/uno.mp4", logoUserAgent = "PlayerTV/1.0"),
            M3uEntry(url = "http://video.esempio/due.mp4", logo = "   ", logoReferer = referer),
        )

        assertTrue(M3uLibrary.logoHeaders(entries).isEmpty())
    }
}

package it.felixvision.tv.data.sources

import it.felixvision.tv.data.images.ImageHeaders
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.m3u.M3uIndexCache
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Propagazione degli header delle copertine: una lista scaricata da
 * [M3uSourceService] deve ritrovarli nel registro condiviso, senza che nessuna
 * schermata debba passarglieli.
 *
 * La lista arriva da [MockWebServer] (nessun indirizzo reale) e la copia su
 * disco va in una cartella temporanea.
 */
class M3uCoverHeadersTest {

    private lateinit var server: MockWebServer
    private lateinit var directory: java.io.File
    private lateinit var scope: CoroutineScope

    private val referer = "https://www.sito.esempio/"

    @Before
    fun setUp() {
        ImageHeaders.clear()
        server = MockWebServer()
        server.start()
        directory = Files.createTempDirectory("m3u-cover-headers").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
        directory.deleteRecursively()
        ImageHeaders.clear()
    }

    private fun listUrl() = "http://${server.hostName}:${server.port}/lista.m3u8"

    private fun coverUrl() = "http://${server.hostName}:${server.port}/cover.jpg"

    private fun service(): M3uSourceService = M3uSourceService(
        client = M3uClient(OkHttpClient()),
        cache = M3uCache(cacheDir = directory),
        indexCache = M3uIndexCache(cacheDir = directory),
        registry = M3uUrlRegistry(emptyList()),
        scope = scope,
        io = Dispatchers.Unconfined,
    )

    private fun source() = Source(
        id = Sources.m3uId(listUrl()),
        type = SourceType.M3U,
        label = "M1",
        m3uUrl = listUrl(),
    )

    private fun playlist(withCoverHeaders: Boolean): String {
        val directives = if (withCoverHeaders) {
            """
            #EXTVLCOPT:http-logo-referrer=$referer
            #EXTVLCOPT:http-referrer=http://video.esempio/pagina/
            """.trimIndent()
        } else {
            "#EXTVLCOPT:http-referrer=http://video.esempio/pagina/"
        }
        return """
            #EXTM3U
            #EXTINF:-1 tvg-logo="${coverUrl()}",Video uno
            $directives
            http://video.esempio/uno.mp4
        """.trimIndent()
    }

    @Test
    fun `una lista scaricata registra gli header delle copertine`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(playlist(withCoverHeaders = true)))
        val source = source()

        val playlist = runBlocking { service().playlist(source) }

        assertTrue("lista non scaricata", playlist != null)
        // Solo il Referer del logo: quello del video resta al video.
        assertEquals(
            mapOf("Referer" to referer),
            ImageHeaders.headersFor(coverUrl()),
        )
    }

    @Test
    fun `una lista senza direttive non registra niente`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(playlist(withCoverHeaders = false)))

        runBlocking { service().playlist(source()) }

        assertTrue(ImageHeaders.isEmpty())
        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverUrl()))
    }

    @Test
    fun `l'aggiornamento della lista toglie gli header vecchi`() {
        // Prima versione con le direttive…
        server.enqueue(MockResponse().setResponseCode(200).setBody(playlist(withCoverHeaders = true)))
        val service = service()
        val source = source()
        runBlocking { service.playlist(source) }
        assertEquals(mapOf("Referer" to referer), ImageHeaders.headersFor(coverUrl()))

        // …poi la lista cambia e non le dichiara più.
        server.enqueue(MockResponse().setResponseCode(200).setBody(playlist(withCoverHeaders = false)))
        runBlocking { service.playlist(source, forceRefresh = true) }

        assertTrue(ImageHeaders.isEmpty())
    }
}

package it.felixvision.tv.data.archive

import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Client WebDAV: risposta 207 con `href` codificati e relativi, cartelle e file,
 * ordinamento naturale, estensioni ammesse, 401 e 404, e **solo** i metodi di
 * lettura.
 *
 * Il server è finto ([MockWebServer]): nessun archivio vero, nessun indirizzo
 * reale. Gli indirizzi usati qui sono `https://dav.esempio.test` nei dati e il
 * server locale del test per il traffico: nessuna credenziale vera.
 *
 * Gira su Robolectric perché il lettore XML è quello di Android
 * ([android.util.Xml]): nelle prove senza dispositivo restituisce il vero
 * parser invece dello stub vuoto, così il 207 si legge davvero.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WebDavClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: WebDavClient

    private val credentials = ArchiveCredentials(username = "demo", password = "demo-password")

    /** Radice dell'archivio sul server finto. */
    private fun rootUrl(): String = server.url("/dav/").toString()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = WebDavClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun multiStatus(body: String) = MockResponse()
        .setResponseCode(207)
        .setHeader("Content-Type", "application/xml; charset=utf-8")
        .setBody(body)

    private fun davResponse(hrefs: List<String>, folder: String) = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<d:multistatus xmlns:d=\"DAV:\">")
        hrefs.forEach { href ->
            append("<d:response><d:href>").append(href).append("</d:href>")
            if (href == folder) {
                append("<d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>")
            } else if (href.endsWith("/")) {
                append("<d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>")
            } else {
                append("<d:propstat><d:prop><d:resourcetype/><d:getcontentlength>1024</d:getcontentlength>")
                append("<d:getlastmodified>Mon, 01 Jun 2026 10:00:00 GMT</d:getlastmodified>")
                append("<d:getcontenttype>video/mp4</d:getcontenttype></d:prop></d:propstat>")
            }
            append("</d:response>")
        }
        append("</d:multistatus>")
    }

    @Test
    fun `la cartella si legge con PROPFIND Depth 1 e solo metodi di lettura`() = runTest {
        server.enqueue(
            multiStatus(
                davResponse(
                    hrefs = listOf("/dav/", "/dav/Sub/", "/dav/clip%201.mp4"),
                    folder = "/dav/",
                ),
            ),
        )

        val result = client.list(rootUrl(), credentials)

        assertTrue(result is DavResult.Success)
        val entries = (result as DavResult.Success).entries
        // La cartella stessa non compare: solo la sottocartella e il video.
        assertEquals(listOf("Sub", "clip 1.mp4"), entries.map { it.name })

        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("1", request.getHeader("Depth"))
        assertNotNull(request.getHeader("Authorization"))
        // Nessun metodo che scriva esiste nel client.
        assertTrue(
            WebDavClient.FORBIDDEN_METHODS.none { method ->
                request.method.equals(method, ignoreCase = true)
            },
        )
    }

    @Test
    fun `href relativi e codificati diventano nomi e indirizzi assoluti`() = runTest {
        server.enqueue(
            multiStatus(
                davResponse(
                    hrefs = listOf(
                        "/dav/",
                        "/dav/Foto%20estate/",
                        // Percent-encoding UTF-8 di "vacanzeè.mp4".
                        "vacanze%C3%A8.mp4",
                    ),
                    folder = "/dav/",
                ),
            ),
        )

        val entries = (client.list(rootUrl(), credentials) as DavResult.Success).entries

        assertEquals(listOf("Foto estate", "vacanzeè.mp4"), entries.map { it.name })
        assertEquals(ArchiveKind.FOLDER, entries[0].kind)
        assertEquals(ArchiveKind.VIDEO, entries[1].kind)
        // Gli href relativi sono risolti rispetto alla cartella richiesta.
        assertTrue(entries[0].url.startsWith(rootUrl()))
        assertTrue(entries[1].url.startsWith(rootUrl()))
    }

    @Test
    fun `gli href dei video restano nella cartella anche senza barra finale o dopo un redirect`() = runTest {
        val response = davResponse(
            hrefs = listOf("/dav/film/", "Clip%201.mov", "https://altro.esempio.test/Video/"),
            folder = "/dav/film/",
        )
        val folder = rootUrl() + "film"
        server.enqueue(multiStatus(response))
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/dav/film/"))
        server.enqueue(multiStatus(response))

        for (url in listOf(folder, rootUrl())) {
            val entries = (client.list(url, credentials) as DavResult.Success).entries
            assertEquals("$folder/Clip%201.mov", entries.single().url)
        }
    }

    @Test
    fun `ordine naturale cartelle prima e file con numeri`() = runTest {
        server.enqueue(
            multiStatus(
                davResponse(
                    hrefs = listOf(
                        "/dav/",
                        "/dav/clip 10.mp4",
                        "/dav/clip 2.mp4",
                        "/dav/Zeta.mp4",
                        "/dav/archivio/",
                        "/dav/Alfa/",
                    ),
                    folder = "/dav/",
                ),
            ),
        )

        val entries = (client.list(rootUrl(), credentials) as DavResult.Success).entries

        assertEquals(
            listOf("Alfa", "archivio", "clip 2.mp4", "clip 10.mp4", "Zeta.mp4"),
            entries.map { it.name },
        )
    }

    @Test
    fun `solo cartelle video e foto ammessi`() = runTest {
        server.enqueue(
            multiStatus(
                davResponse(
                    hrefs = listOf(
                        "/dav/",
                        "/dav/Relazione.pdf",
                        "/dav/Note.txt",
                        "/dav/film.mkv",
                        "/dav/scatto.JPG",
                    ),
                    folder = "/dav/",
                ),
            ),
        )

        val entries = (client.list(rootUrl(), credentials) as DavResult.Success).entries

        assertEquals(listOf("film.mkv", "scatto.JPG"), entries.map { it.name })
        assertEquals(ArchiveKind.VIDEO, entries[0].kind)
        // L'estensione si guarda senza distinzione fra maiuscole.
        assertEquals(ArchiveKind.PHOTO, entries[1].kind)
    }

    @Test
    fun `401 diventa credenziali non valide`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = client.list(rootUrl(), credentials)

        assertEquals(DavResult.Failure(ArchiveError.UNAUTHORIZED), result)
        assertEquals("Credenziali non valide", (result as DavResult.Failure).message)
    }

    @Test
    fun `404 diventa cartella non trovata`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))

        val result = client.list(rootUrl(), credentials)

        assertEquals(ArchiveError.NOT_FOUND, (result as DavResult.Failure).error)
    }

    @Test
    fun `un corpo non leggibile non fa crash`() = runTest {
        server.enqueue(multiStatus("non è affatto XML"))

        val result = client.list(rootUrl(), credentials)

        assertEquals(ArchiveError.INVALID_RESPONSE, (result as DavResult.Failure).error)
    }

    @Test
    fun `prova connessione sulla radice con Depth 0`() = runTest {
        server.enqueue(multiStatus(davResponse(hrefs = listOf("/dav/"), folder = "/dav/")))

        val result = client.probeRoot(rootUrl(), credentials)

        assertEquals(DavProbeResult.Ok, result)
        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("0", request.getHeader("Depth"))
    }

    @Test
    fun `prova connessione con credenziali sbagliate`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        val result = client.probeRoot(rootUrl(), credentials)

        assertEquals(ArchiveError.UNAUTHORIZED, (result as DavProbeResult.Failure).error)
    }

    @Test
    fun `il download chiede il Range quando serve riprendere`() = runTest {
        server.enqueue(MockResponse().setResponseCode(206).setBody("frame"))

        val result = client.download(rootUrl() + "film.mp4", credentials, rangeStart = 4096L)

        assertTrue(result is ArchiveFileResult.Success)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("bytes=4096-", request.getHeader("Range"))
    }

    @Test
    fun `il download senza Range non manda l'intestazione`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("frame"))

        client.download(rootUrl() + "foto.jpg", credentials)

        assertNull(server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `un redirect verso un altro host non porta le credenziali`() = runTest {
        // Il server risponde 302 verso un host diverso: la richiesta si ferma e
        // l'autenticazione non viene mai mandata fuori.
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "https://altro.esempio.test/dav/"),
        )

        val result = client.list(rootUrl(), credentials)

        assertEquals(ArchiveError.NOT_ALLOWED, (result as DavResult.Failure).error)
        // Una sola richiesta: il secondo host non viene nemmeno contattato.
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `nessun indirizzo completo nei log dell'archivio`() {
        assertEquals("https://…", WebDavClient.logTarget("https://dav.esempio.test/cartella/file.mp4"))
        assertEquals("http://…", WebDavClient.logTarget("http://192.168.1.50/dav/"))
        assertEquals("…", WebDavClient.logTarget("non un url"))
        assertEquals("", WebDavClient.logTarget(null))
    }

    @Test
    fun `i metodi che scrivono non sono rappresentabili`() {
        // L'insieme dei metodi del client è chiuso e contiene solo letture.
        assertEquals(setOf("PROPFIND", "GET"), WebDavClient.ALLOWED_METHODS)
        WebDavClient.FORBIDDEN_METHODS.forEach { forbidden ->
            assertTrue("Il client non deve conoscere $forbidden", forbidden !in WebDavClient.ALLOWED_METHODS)
        }
    }

    @Test
    fun `il parser legge una risposta 207 da solo`() {
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/Vacanze%202026/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/mare.mov</d:href>
                <d:propstat><d:prop>
                  <d:resourcetype/>
                  <d:getcontentlength>2048</d:getcontentlength>
                  <d:getlastmodified>Mon, 01 Jun 2026 10:00:00 GMT</d:getlastmodified>
                  <d:getcontenttype>video/quicktime</d:getcontenttype>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val rows = DavMultiStatusParser.readResponses(ByteArrayInputStream(body.toByteArray()))

        assertEquals(3, rows.size)
        assertTrue(rows[0].isCollection)
        assertEquals("/dav/Vacanze%202026/", rows[1].href)
        assertEquals(2048L, rows[2].size)
        assertEquals("video/quicktime", rows[2].contentType)
        assertTrue(rows[2].lastModified != null)
    }

    @Test
    fun `il nome visibile viene decodificato`() {
        assertEquals("Vacanze 2026", DavMultiStatusParser.nameOf("/dav/Vacanze%202026/"))
        assertEquals("", DavMultiStatusParser.nameOf("/"))
    }
}

package it.felixvision.tv.data.archive

import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Verifica i byte consegnati al descrittore di VLC, senza caricare le librerie native. */
class ArchiveVideoStreamTest {
    private val server = MockWebServer()
    private val client = WebDavClient.withDefaults(OkHttpClient())
    private lateinit var archive: Archive

    @Before
    fun setUp() {
        server.start()
        archive = Archive("a1", "NAS", server.url("/dav/").toString(), "demo", "test-password")
    }

    @After
    fun tearDown() = server.shutdown()

    private fun video(extension: String = "mov", size: Long? = null) = ArchiveEntry(
        name = "Clip 1.$extension",
        url = server.url("/dav/Clip%201.$extension").toString(),
        kind = ArchiveKind.VIDEO,
        sizeBytes = size,
    )

    private fun stream(entry: ArchiveEntry = video()) = ArchiveVideoStream(client, archive, entry)

    private fun ArchiveVideoStream.read(offset: Long, count: Int): String {
        val bytes = ByteArray(count)
        return String(bytes, 0, readAt(offset, count, bytes), Charsets.UTF_8)
    }

    private fun partial(range: String, body: String) = MockResponse()
        .setResponseCode(206).setHeader("Content-Range", "bytes $range").setBody(body)

    @Test
    fun `MOV MP4 AVI e MKV usano GET autenticati in streaming senza il timeout totale delle foto`() {
        for (extension in listOf("MOV", "mp4", "avi", "mkv")) {
            val entry = video(extension)
            assertEquals(ArchiveKind.VIDEO, ArchiveFiles.kindOf(entry.name, isCollection = false))
            server.enqueue(MockResponse().setBody("0123456789"))
            client.openVideo(archive, entry, 0L) { call ->
                assertEquals(0L, call.timeout().timeoutNanos())
            }.use { assertEquals(10L, it.body.contentLength()) }
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/dav/Clip%201.$extension", request.path)
            assertEquals(archive.credentials.basicHeader(), request.getHeader("Authorization"))
            assertEquals("identity", request.getHeader("Accept-Encoding"))
            assertNull(request.getHeader("Range"))
        }
    }

    @Test
    fun `un nome con parentesi quadre non cambia origine e la chiusura impedisce nuovi GET`() {
        server.enqueue(MockResponse().setBody("0123"))
        val entry = video().copy(url = server.url("/dav/Clip%20[2026].mov").toString())
        val input = stream(entry)
        input.use {
            assertEquals(4L, it.open())
            assertEquals("01", it.read(0L, 2))
        }
        assertTrue(runCatching { input.read(1L, 1) }.exceptionOrNull() is IOException)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `letture contigue senza riaprire e seek in entrambe le direzioni con Range`() {
        server.enqueue(MockResponse().setBody("0123456789"))
        server.enqueue(partial("8-9/10", "89"))
        server.enqueue(partial("1-3/10", "123"))
        server.enqueue(partial("4-9/10", "456789"))
        stream().use { input ->
            assertEquals(10L, input.open())
            assertEquals("01", input.read(0L, 2))
            assertEquals("23", input.read(2L, 2))
            assertEquals(1, server.requestCount)
            assertEquals("89", input.read(8L, 8))
            assertEquals("", input.read(10L, 1))
            assertEquals("12345", input.read(1L, 5))
            assertEquals("6789", input.read(6L, 4))
        }
        assertEquals(4, server.requestCount)
        assertNull(server.takeRequest().getHeader("Range"))
        for (offset in listOf(8, 1, 4)) {
            val request = server.takeRequest()
            assertEquals("bytes=$offset-", request.getHeader("Range"))
            assertEquals(archive.credentials.basicHeader(), request.getHeader("Authorization"))
        }
    }

    @Test
    fun `oltre 4 GiB usa la dimensione WebDAV se il GET non ha Content-Length`() {
        val offset = 4_294_967_296L
        server.enqueue(MockResponse().setChunkedBody("inizio", 3))
        server.enqueue(partial("$offset-${offset + 3}/${offset + 4}", "fine"))
        stream(video("mkv", size = offset + 4)).use { input ->
            assertEquals(offset + 4, input.open())
            assertEquals("fine", input.read(offset, 4))
        }
        server.takeRequest()
        assertEquals("bytes=$offset-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `redirect locale conserva il Range e un server che lo ignora non sposta i byte`() {
        server.enqueue(MockResponse().setBody("012345"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/file"))
        server.enqueue(MockResponse().setBody("012345"))
        stream().use { input ->
            input.open()
            assertEquals("345", input.read(3L, 5))
        }
        server.takeRequest()
        server.takeRequest()
        val redirected = server.takeRequest()
        assertEquals("/file", redirected.path)
        assertEquals("bytes=3-", redirected.getHeader("Range"))
        assertEquals(archive.credentials.basicHeader(), redirected.getHeader("Authorization"))
    }

    @Test
    fun `href esterno e redirect su porta diversa sono bloccati prima di inviare credenziali`() {
        val other = MockWebServer()
        other.start()
        try {
            val foreign = other.url("/film.avi").toString()
            other.enqueue(MockResponse().setBody("altro"))
            val first = runCatching { stream(video().copy(url = foreign)).use { it.open() } }.exceptionOrNull()
            assertEquals(ArchiveError.NOT_ALLOWED, (first as ArchiveVideoException).error)
            server.enqueue(MockResponse().setBody("012345"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", foreign))
            stream().use { input ->
                input.open()
                val error = runCatching { input.read(3L, 2) }.exceptionOrNull()
                assertEquals(ArchiveError.NOT_ALLOWED, (error as ArchiveVideoException).error)
            }
            assertEquals(0, other.requestCount)
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `autenticazione fallita e Range incoerente danno errori senza dati privati`() {
        server.enqueue(MockResponse().setResponseCode(401))
        val error = runCatching { stream().use { it.open() } }.exceptionOrNull()
        assertEquals(ArchiveError.UNAUTHORIZED, (error as ArchiveVideoException).error)
        assertFalse(error.toString().contains(archive.password))
        assertFalse(error.toString().contains("Clip"))
        server.enqueue(MockResponse().setBody("012345"))
        server.enqueue(partial("0-2/6", "012"))
        stream().use { input ->
            input.open()
            val badRange = runCatching { input.read(3L, 3) }.exceptionOrNull()
            assertEquals(ArchiveError.INVALID_RESPONSE, (badRange as ArchiveVideoException).error)
        }
    }

    @Test
    fun `un corpo parziale diverso dal Content-Range non raggiunge il decoder`() {
        server.enqueue(MockResponse().setBody("012345"))
        server.enqueue(partial("2-3/6", "2345"))
        stream().use { input ->
            input.open()
            val error = runCatching { input.read(2L, 4) }.exceptionOrNull()
            assertEquals(ArchiveError.INVALID_RESPONSE, (error as ArchiveVideoException).error)
        }
    }

    @Test
    fun `anteprima con Range limitato credenziali del NAS e offset nel buffer del decoder`() {
        server.enqueue(partial("0-3/10", "0123"))
        server.enqueue(partial("8-9/10", "89"))
        ArchiveVideoStream(client, archive, video(), preview = true).use { input ->
            assertEquals(10L, input.open())
            val bytes = "____".toByteArray()
            assertEquals(2, input.readAt(0L, 2, bytes, targetOffset = 1))
            assertEquals("_01_", String(bytes))
            assertEquals("89", input.read(8L, 2))
        }
        for (offset in listOf(0L, 8L)) {
            val request = server.takeRequest()
            assertEquals("bytes=$offset-${offset + 262143}", request.getHeader("Range"))
            assertEquals("no-store", request.getHeader("Cache-Control"))
            assertEquals(archive.credentials.basicHeader(), request.getHeader("Authorization"))
        }
    }

    @Test
    fun `anteprima senza Range non scorre il file e un href esterno non riceve credenziali`() {
        server.enqueue(MockResponse().setBody("012345"))
        server.enqueue(MockResponse().setBody("012345"))
        ArchiveVideoStream(client, archive, video(), preview = true).use { input ->
            input.open()
            assertEquals("0", input.read(0L, 1))
            val error = runCatching { input.read(4L, 1) }.exceptionOrNull()
            assertEquals(ArchiveError.INVALID_RESPONSE, (error as ArchiveVideoException).error)
        }
        val foreign = video().copy(kind = ArchiveKind.PHOTO, url = "https://altro.esempio.test/foto.jpg")
        val rejected = runCatching { client.openPreview(archive, foreign) {} }.exceptionOrNull()
        assertEquals(ArchiveError.NOT_ALLOWED, (rejected as ArchiveVideoException).error)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `nessun GET per archivi spenti o voci non video`() {
        val disabled = ArchiveVideoStream(client, archive.copy(enabled = false), video())
        val photo = stream(video().copy(kind = ArchiveKind.PHOTO))
        for (input in listOf(disabled, photo)) {
            val error = runCatching { input.use { it.open() } }.exceptionOrNull()
            assertEquals(ArchiveError.NOT_ALLOWED, (error as ArchiveVideoException).error)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `uscendo dal player si interrompe anche il GET bloccato in apertura`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val executor = Executors.newSingleThreadExecutor()
        val input = stream()
        try {
            val result = executor.submit<Boolean> {
                runCatching { input.use { it.open() } }.exceptionOrNull() is IOException
            }
            checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            input.cancel()
            assertTrue(result.get(5, TimeUnit.SECONDS))
        } finally {
            input.cancel()
            executor.shutdownNow()
        }
    }

    @Test
    fun `senza dimensione si legge fino a EOF e dopo la cancellazione nessun altro GET`() {
        server.enqueue(MockResponse().setChunkedBody("filmato", 2))
        stream().use { input ->
            assertEquals(-1L, input.open())
            assertEquals("filmato", input.read(0L, 16))
            assertEquals("", input.read(7L, 8))
            input.cancel()
            assertTrue(runCatching { input.read(1L, 1) }.exceptionOrNull() is IOException)
        }
        assertEquals(1, server.requestCount)
    }
}

package it.felixvision.tv.data.m3u

import it.felixvision.tv.core.HttpClientFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Lettura del testo di un indice con una connessione che l'altra parte ha già
 * chiuso.
 *
 * È il caso che sull'emulatore non lasciava tracce: il pool tiene viva la
 * connessione, l'inoltro `adb reverse` (o il server mock riavviato) la chiude
 * senza avvisare, e la richiesta muore **prima** di arrivare al server. Dal lato
 * del server non si vede nessun GET, dal lato dell'app si leggeva "lista non
 * raggiungibile".
 */
class M3uClientRetryTest {

    private lateinit var server: MockWebServer
    private lateinit var client: M3uClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = M3uClient(HttpClientFactory.create())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun url(): String = server.url("/indice.txt").toString()

    /** Indice minimo ma valido: due righe `#EXTM3U` + un indirizzo. */
    private val body = """
        #EXTM3U
        http://server.esempio/lista1.m3u
    """.trimIndent()

    @Test
    fun `una connessione già chiusa viene riaperta una volta`() = runBlocking {
        // Prima risposta: la connessione si chiude appena aperta, come fa un
        // inoltro che si è appena rialzato. La seconda è quella buona.
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))

        val result = client.fetchText(url())

        assertTrue("la lettura riesce al secondo tentativo: $result", result is M3uTextResult.Success)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `un errore del server non viene ritentato`() = runBlocking {
        // 500 è una risposta: ritentare non cambierebbe niente e raddoppierebbe
        // l'attesa. Deve arrivare subito all'utente.
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))

        val result = client.fetchText(url())

        assertTrue(result is M3uTextResult.Failure)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `una risposta lenta ma completa non viene ritentata`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(body)
                .setBodyDelay(120, TimeUnit.MILLISECONDS),
        )

        val result = client.fetchText(url())

        assertTrue(result is M3uTextResult.Success)
        assertEquals("nessuna richiesta in più", 1, server.requestCount)
    }
}

package it.felixvision.tv.data.sources

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.m3u.M3uDateIndex
import it.felixvision.tv.data.m3u.M3uDirectListStore
import it.felixvision.tv.data.m3u.M3uIndexCache
import it.felixvision.tv.data.m3u.M3uNoveltyStore
import it.felixvision.tv.data.m3u.M3uParseResult
import it.felixvision.tv.data.m3u.M3uParser
import it.felixvision.tv.data.m3u.M3uRemovalStore
import it.felixvision.tv.data.m3u.M3uPlaylist
import it.felixvision.tv.data.store.CredentialCipher
import it.felixvision.tv.data.store.SecurePreferences
import it.felixvision.tv.data.store.StoredCredentials
import java.io.File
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Avvio a freddo con la copia su disco: la sorgente esiste **subito**, senza
 * aspettare la rete e senza "Aggiorna catalogo".
 *
 * Riproduce il caso osservato sull'emulatore: lista M3U caricata, server spento,
 * app chiusa e riaperta → "Liste M3U" spariva da Film. La causa non era la copia
 * della lista (che c'era), ma il registro degli indirizzi: vive in memoria,
 * riparte vuoto e, se la copia dell'indice è ancora valida, nessuno lo
 * popolava.
 *
 * Qui la catena è quella vera: [M3uUrlRegistry] → copia dell'indice su disco →
 * [EncryptedSourceStore] → [SourceRepository], con [M3uSourceService] a
 * caricare la lista. Nessun server reale: [MockWebServer].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class M3uColdStartSourcesTest {

    private lateinit var server: MockWebServer
    private lateinit var directory: File
    private lateinit var scope: CoroutineScope

    private class InMemoryPreferences : SecurePreferences {
        val values = mutableMapOf<String, String>()
        override suspend fun read(key: String): String? = values[key]
        override suspend fun write(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    private class FakeCipher : CredentialCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            ByteArray(plaintext.size) { index -> (plaintext[index].toInt() xor 0x2B).toByte() }
        override fun decrypt(blob: ByteArray): ByteArray =
            ByteArray(blob.size) { index -> (blob[index].toInt() xor 0x2B).toByte() }
    }

    private val credentials = StoredCredentials(
        server = "http://server.esempio:8080",
        username = "demo",
        password = "demo-password",
        serverCode = "001",
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = File(
            ApplicationProvider.getApplicationContext<Context>().filesDir,
            "coldstart-${System.nanoTime()}",
        ).apply { mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
        directory.deleteRecursively()
    }

    private fun listUrl() = "http://${server.hostName}:${server.port}/lista.m3u8"
    private fun indexPath() = "http://${server.hostName}:${server.port}/indice.txt"

    private fun list(vararg items: String): String = buildString {
        appendLine("#EXTM3U")
        items.forEach { appendLine(it) }
    }

    private fun source(url: String = listUrl()) = Source(
        id = Sources.m3uId(url),
        type = SourceType.M3U,
        label = "M1",
        m3uUrl = url,
    )

    /** Il servizio come lo costruisce l'app: registro, copie su disco, storico. */
    private fun service(registry: M3uUrlRegistry) = M3uSourceService(
        client = M3uClient(OkHttpClient()),
        cache = M3uCache(cacheDir = directory),
        indexCache = M3uIndexCache(cacheDir = directory),
        registry = registry,
        directListStore = M3uDirectListStore(cacheDir = directory),
        removalStore = M3uRemovalStore(dir = directory),
        noveltyStore = M3uNoveltyStore(dir = directory),
        scope = scope,
        io = Dispatchers.Unconfined,
    )

    /** L'elenco delle sorgenti come lo vede l'app: registro → store → repository. */
    private fun repository(registry: M3uUrlRegistry, preferences: InMemoryPreferences) =
        SourceRepository(
            EncryptedSourceStore(
                preferences = preferences,
                cipher = FakeCipher(),
                m3uUrls = { registry.playlists() },
            ),
        )

    /**
     * Stato lasciato da un avvio precedente in cui la lista era stata caricata:
     * copia della lista appena scaricata (quindi valida), copia dell'indice con
     * la voce → sé stessa, storico con la baseline e una novità.
     */
    private fun seedPreviousSession(url: String) = runBlocking {
        val entries = (M3uParser.parse(
            list(
                ITEM_UNO, SRC_UNO,
                ITEM_DUE, SRC_DUE,
                ITEM_TRE, SRC_TRE,
                ITEM_NUOVO, SRC_NUOVO,
            ),
        ) as M3uParseResult.Success).entries
        M3uCache(cacheDir = directory).save(
            M3uPlaylist(
                sourceId = Sources.m3uId(url),
                fetchedAtMillis = System.currentTimeMillis(),
                entries = entries,
            ),
        )
        val store = M3uNoveltyStore(dir = directory)
        val baseline = (M3uParser.parse(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
            as M3uParseResult.Success).entries
        store.applyRead(
            Sources.m3uId(url),
            M3uDateIndex.localIds(baseline).map { SourceIds.scoped(Sources.m3uId(url), it) },
        )
        store.applyRead(
            Sources.m3uId(url),
            M3uDateIndex.localIds(entries).map { SourceIds.scoped(Sources.m3uId(url), it) },
        )
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = System.currentTimeMillis(),
                entries = mapOf(url to listOf(url)),
            ),
        )
    }

    @Test
    fun `col server spento la lista diretta e la sua copia ci sono subito`() = runBlocking {
        val url = listUrl()
        seedPreviousSession(url)
        val preferences = InMemoryPreferences()
        // Prima esecuzione di questa versione: l'elenco delle liste dirette non
        // c'è ancora e va ricostruito dalle copie su disco.
        val registry = M3uUrlRegistry(listOf(url))
        val service = service(registry)

        service.prepare()

        assertEquals("la copia dell'indice è valida: nessuna richiesta", 0, server.requestCount)
        assertEquals(listOf(url), registry.playlists())
        // La sorgente esiste davvero, con la sua etichetta e il suo interruttore.
        val visible = repository(registry, preferences).sources().filter { it.type == SourceType.M3U }
        assertEquals(1, visible.size)
        assertEquals("M1", visible.single().label)
        assertTrue(visible.single().enabled)
        assertEquals(url, visible.single().m3uUrl)

        // E la copia della lista è disponibile, senza rete.
        val playlist = service.playlist(source(url))
        assertNotNull("la copia su disco deve valere", playlist)
        assertEquals(0, server.requestCount)
        val catalog = service.catalogFor(source(url))
        assertNotNull(catalog)
        assertEquals(4, catalog!!.vodStreams.size)
    }

    @Test
    fun `col server spento NOVITA e ordinamento si ricostruiscono senza riscrivere lo storico`() = runBlocking {
        val url = listUrl()
        seedPreviousSession(url)
        val registry = M3uUrlRegistry(listOf(url))
        val service = service(registry)
        val historyFile = M3uNoveltyStore(dir = directory).fileFor(Sources.m3uId(url))
        val before = historyFile.readText()
        val modifiedBefore = historyFile.lastModified()

        service.prepare()
        service.playlist(source(url))
        service.playlist(source(url))

        val index = service.datesFor(source(url))
        assertNotNull("le date tornano dallo storico", index)
        val catalog = service.catalogFor(source(url))!!
        val nuovo = catalog.vodStreams.single { index!!.isNovelty(it.streamId) }
        assertEquals("Nuovo", nuovo.name)
        assertNotNull("ordinamento per data disponibile", index!!.categoryDateSeconds(nuovo.streamId))
        // Le voci della baseline restano senza data: nessuna baseline nuova.
        assertTrue(catalog.vodStreams.filter { it.name != "Nuovo" }.all { it.added == null })
        assertEquals("lo storico non viene riscritto", before, historyFile.readText())
        assertEquals("nessuna scrittura dello storico", modifiedBefore, historyFile.lastModified())
    }

    @Test
    fun `col server acceso e la copia valida non parte nessuna richiesta`() = runBlocking {
        val url = listUrl()
        seedPreviousSession(url)
        // Una risposta è pronta: se il servizio la consumasse, `requestCount`
        // sarebbe 1 e il test fallirebbe.
        server.enqueue(MockResponse().setResponseCode(200).setBody(list(ITEM_UNO, SRC_UNO)))
        val registry = M3uUrlRegistry(listOf(url))
        val service = service(registry)

        service.prepare()
        service.playlist(source(url))

        assertEquals(0, server.requestCount)
        assertEquals(listOf(url), registry.playlists())
    }

    @Test
    fun `un indice non risolto non crea sorgenti neanche con la rete giu`() = runBlocking {
        val index = indexPath()
        server.enqueue(MockResponse().setResponseCode(500))
        val preferences = InMemoryPreferences()
        val registry = M3uUrlRegistry(listOf(index))

        service(registry).prepare()

        assertEquals("un tentativo, come previsto", 1, server.requestCount)
        assertTrue("nessuna lista: l'indice non è una lista", registry.playlists().isEmpty())
        val sources = repository(registry, preferences).sources()
        assertTrue("nessuna riga M3U inventata", sources.none { it.type == SourceType.M3U })
        // E nessun file di riconoscimento: l'indice non è una lista diretta.
        assertFalse(M3uDirectListStore(cacheDir = directory).file().exists())
    }

    @Test
    fun `un indice vuoto per scelta non riappare come sorgente inventata`() = runBlocking {
        val index = indexPath()
        val url = listUrl()
        // Nessuna lista prima: un indice che risponde vuoto non deve creare
        // righe finte, e la riga M1 di una lista non più nell'indice resta solo
        // su disco.
        val preferences = InMemoryPreferences()
        val previousRegistry = M3uUrlRegistry(listOf(url))
        previousRegistry.markDirect(listOf(url))
        repository(previousRegistry, preferences).sources()
        server.enqueue(MockResponse().setResponseCode(200).setBody("# nessuna lista\n"))
        val registry = M3uUrlRegistry(listOf(index))

        service(registry).prepare(forceRefresh = true)

        assertTrue("l'indice risponde e non ha liste", registry.playlists().isEmpty())
        val after = repository(registry, preferences)
        assertTrue("nessuna riga M3U visibile", after.sources().none { it.type == SourceType.M3U })
        // La riga resta su disco: il Log può dire perché è sparita.
        assertEquals(1, after.storedM3uSources().size)
    }

    /**
     * Le risposte che *non* devono svuotare niente: pagina d'errore, file
     * troncato, indice che rimpicciolisce di colpo. Sono il difetto segnalato in
     * revisione: con la sola C1 avrebbero fatto sparire le sorgenti.
     */
    @Test
    fun `una pagina di errore servita come indice non svuota le liste di prima`() = runBlocking {
        val index = indexPath()
        val url = listUrl()
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(index to listOf(url)),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("<!DOCTYPE html><html><body>Accesso negato</body></html>"),
        )
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)

        assertEquals("la lista di ieri resta", listOf(url), registry.playlists())
        assertNotNull("e l'errore lo dice", service.indexError.value)
    }

    @Test
    fun `un indice troncato non fa sparire le liste di ieri`() = runBlocking {
        val index = indexPath()
        val url = listUrl()
        val other = "http://server.esempio:8080/altra.m3u8"
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(index to listOf(url, other)),
            ),
        )
        // Arriva la prima riga, poi il file si interrompe a metà di un URL.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("# elenco\nhttp://server.esempio:8080/nuova.m3u8\nsegue"),
        )
        val registry = M3uUrlRegistry(listOf(index))

        service(registry).prepare(forceRefresh = true)

        // La lista nuova entra, quelle di ieri restano: nessuna sorgente
        // sparisce per un file arrivato a metà.
        assertEquals(
            listOf(url, other, "http://server.esempio:8080/nuova.m3u8").sorted(),
            registry.playlists().sorted(),
        )
    }

    @Test
    fun `un indice che rimpicciolisce di colpo non elimina le liste`() = runBlocking {
        val index = indexPath()
        val liste = (1..6).map { "http://server.esempio:8080/lista$it.m3u8" }
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(index to liste),
            ),
        )
        // Un solo indirizzo al posto di sei: più probabile un troncamento o un
        // proxy che una scelta.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("http://server.esempio:8080/lista1.m3u8\n"),
        )
        val registry = M3uUrlRegistry(listOf(index))

        service(registry).prepare(forceRefresh = true)

        assertEquals(liste, registry.playlists())
    }

    @Test
    fun `un indice svuotato per scelta non svuota niente senza una conferma (C3)`() = runBlocking {
        val index = indexPath()
        val url = listUrl()
        val other = "http://server.esempio:8080/altra.m3u8"
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(index to listOf(url, other)),
            ),
        )
        // L'indice viene svuotato del tutto: è il caso più sospetto (0 liste al
        // posto di 2) e serve una seconda lettura concorde per crederci.
        server.enqueue(MockResponse().setResponseCode(200).setBody("# svuotato\n"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("# svuotato\n"))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        assertEquals("prima lettura vuota: le liste di ieri restano", 2, registry.playlists().size)
        assertEquals(
            "e la rimozione è proposta, non applicata",
            setOf(url, other),
            service.pendingRemoval.value!!.removed.toSet(),
        )

        // Una seconda lettura identica non è una conferma: dimostra che la
        // risposta si ripete, non che sia completa.
        service.prepare(forceRefresh = true)
        assertEquals("dopo due letture uguali le liste restano", 2, registry.playlists().size)
        assertNotNull("la proposta è ancora lì", service.pendingRemoval.value)

        // Solo l'OK esplicito sull'anteprima le toglie dal catalogo, e solo dopo
        // una rilettura che confermi l'indice vuoto.
        server.enqueue(MockResponse().setResponseCode(200).setBody("# svuotato\n"))
        val action = service.confirmRemoval(service.pendingRemoval.value!!.fingerprint)
        assertTrue(action is RemovalAction.Applied)
        assertTrue("confermato: l'elenco vuoto è la verità", registry.playlists().isEmpty())
        assertEquals("e le due liste restano fra le righe, fuori indice", 2, service.removedListUrls().size)
    }

    @Test
    fun `una lista spenta resta spenta anche col registro ripreso dalla copia`() = runBlocking {
        val url = listUrl()
        seedPreviousSession(url)
        val preferences = InMemoryPreferences()
        val firstRegistry = M3uUrlRegistry(listOf(url))
        firstRegistry.markDirect(listOf(url))
        val first = repository(firstRegistry, preferences)
        val m1 = first.sources().first { it.type == SourceType.M3U }
        first.setEnabled(m1.id, false)

        // Riavvio col server spento: il registro riparte vuoto e riprende la
        // lista dalla copia. L'interruttore però vive nella riga salvata.
        val registry = M3uUrlRegistry(listOf(url))
        service(registry).prepare()
        val after = repository(registry, preferences)

        assertEquals(1, after.sources().count { it.type == SourceType.M3U })
        assertTrue("il registro l'ha ripresa dalla copia", registry.playlists().contains(url))
        assertFalse("non si riaccende da sola", after.sources().first { it.type == SourceType.M3U }.enabled)
        assertTrue("e non entra nel catalogo", after.enabledSources().none { it.type == SourceType.M3U })
    }

    @Test
    fun `con una lista diretta e un indice irraggiungibile compare solo la lista`() = runBlocking {
        val url = listUrl()
        seedPreviousSession(url)
        val index = indexPath()
        val preferences = InMemoryPreferences()
        // Nessuna copia dell'indice per `index`: quella voce non ha mai
        // risposto, quindi non deve produrre una riga.
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(url to listOf(url)),
            ),
        )
        // Due voci, due richieste: nessuna deve restare in attesa di risposta.
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(MockResponse().setResponseCode(500))
        val registry = M3uUrlRegistry(listOf(url, index))

        service(registry).prepare(forceRefresh = true)

        assertEquals(2, server.requestCount)
        assertEquals(listOf(url), registry.playlists())
        assertEquals(
            listOf(url),
            repository(registry, preferences).sources()
                .filter { it.type == SourceType.M3U }
                .map { it.m3uUrl },
        )
    }

    @Test
    fun `Xtream resta com e prima, con registro vuoto o pieno`() = runBlocking {
        val preferences = InMemoryPreferences()
        val url = listUrl()
        val registry = M3uUrlRegistry(listOf(url))
        val store = EncryptedSourceStore(
            preferences = preferences,
            cipher = FakeCipher(),
            m3uUrls = { registry.playlists() },
        )
        XtreamCredentialStore(store).save(credentials)

        val empty = store.load().filter { it.type == SourceType.XTREAM }
        registry.markDirect(listOf(url))
        val withList = store.load().filter { it.type == SourceType.XTREAM }

        assertEquals(1, empty.size)
        assertEquals(empty, withList)
        assertEquals("S1", empty.single().label)
        assertEquals(EncryptedSourceStore.LEGACY_XTREAM_ID, empty.single().id)
        assertNull(empty.single().m3uUrl)
    }

    private companion object {
        const val ITEM_UNO = "#EXTINF:-1 tvg-id=\"uno\",Uno"
        const val SRC_UNO = "http://server.esempio/uno.mp4"
        const val ITEM_DUE = "#EXTINF:-1 tvg-id=\"due\",Due"
        const val SRC_DUE = "http://server.esempio/due.mp4"
        const val ITEM_TRE = "#EXTINF:-1 tvg-id=\"tre\",Tre"
        const val SRC_TRE = "http://server.esempio/tre.mp4"
        const val ITEM_NUOVO = "#EXTINF:-1 tvg-id=\"nuovo\",Nuovo"
        const val SRC_NUOVO = "http://server.esempio/nuovo.mp4"
    }
}

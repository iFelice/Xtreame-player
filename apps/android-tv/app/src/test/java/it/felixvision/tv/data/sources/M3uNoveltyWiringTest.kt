package it.felixvision.tv.data.sources

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.m3u.M3uIndexCache
import it.felixvision.tv.core.Clock
import it.felixvision.tv.data.m3u.M3uDateIndex
import it.felixvision.tv.data.m3u.M3uNoveltyAction
import it.felixvision.tv.data.m3u.M3uParseResult
import it.felixvision.tv.data.m3u.M3uParser
import it.felixvision.tv.data.m3u.M3uNoveltyStore
import it.felixvision.tv.data.m3u.M3uPlaylist
import it.felixvision.tv.data.m3u.M3uNoveltyNotice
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Collegamento fra lista scaricata, storico e catalogo: la prima lettura crea la
 * baseline, un refresh con una voce in più la rende novità, un indirizzo media
 * cambiato non viene associato e senza storico il comportamento è quello di
 * prima.
 *
 * La lista arriva da [MockWebServer] e lo storico è un file vero: nessun server
 * WebDAV/Xtream, nessun indirizzo reale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class M3uNoveltyWiringTest {

    private lateinit var server: MockWebServer
    private lateinit var directory: File
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = File(
            ApplicationProvider.getApplicationContext<Context>().filesDir,
            "wiring-${System.nanoTime()}",
        ).apply { mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
        directory.deleteRecursively()
    }

    private fun service(): M3uSourceService = M3uSourceService(
        client = M3uClient(OkHttpClient()),
        cache = M3uCache(cacheDir = directory),
        indexCache = M3uIndexCache(cacheDir = directory),
        registry = M3uUrlRegistry(emptyList()),
        noveltyStore = M3uNoveltyStore(dir = directory),
        scope = scope,
        io = Dispatchers.Unconfined,
    )

    private fun listUrl() = "http://${server.hostName}:${server.port}/lista.m3u8"

    private fun source() = Source(
        id = Sources.m3uId(listUrl()),
        type = SourceType.M3U,
        label = "M1",
        m3uUrl = listUrl(),
    )

    private fun enqueue(body: String) {
        server.enqueue(MockResponse().setResponseCode(200).setBody(body))
    }

    private fun list(vararg items: String): String = buildString {
        appendLine("#EXTM3U")
        items.forEach { appendLine(it) }
    }

    @Test
    fun `la prima lettura crea la baseline e il catalogo resta senza date inventate`() = runBlocking {
        val service = service()
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\" group-title=\"Film\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\" group-title=\"Film\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\" group-title=\"Film\",Tre",
                "http://server.esempio/tre.mp4",
            ),
        )

        service.playlist(source())

        val index = service.datesFor(source())
        assertNotNull(index)
        val catalog = service.catalogFor(source())
        assertNotNull(catalog)
        // Baseline senza date dichiarate: nessuna data, nessuna novità.
        assertTrue(catalog!!.vodStreams.all { it.added == null })
        assertTrue(catalog.vodStreams.none { index!!.isNovelty(it.streamId) })
    }

    @Test
    fun `un refresh con una voce in piu la rende novita`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
            ),
        )
        service.playlist(source)
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
                "#EXTINF:-1 tvg-id=\"nuovo\",Nuovo",
                "http://server.esempio/nuovo.mp4",
            ),
        )

        // La registrazione avviene dentro la lettura riuscita: nessuna seconda
        // chiamata, altrimenti la voce nuova risulterebbe già in storico.
        service.playlist(source, forceRefresh = true)

        val index = service.datesFor(source)!!
        val catalog = service.catalogFor(source)!!
        val nuovo = catalog.vodStreams.single { index.isNovelty(it.streamId) }
        assertEquals("Nuovo", nuovo.name)
        // La voce nuova senza date dichiarate usa il primo avvistamento locale.
        assertNotNull(nuovo.added)
    }

    @Test
    fun `un film pubblicato anni fa ma inserito oggi e una novita`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
            ),
        )
        service.playlist(source)
        // La lista dichiara la pubblicazione del 1994 e l'inserimento di oggi.
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
                "#EXTINF:-1 tvg-id=\"vecchio\" tvg-published=\"757382400\" tvg-added=\"${nowSeconds()}\",Vecchio film",
                "http://server.esempio/vecchio.mp4",
            ),
        )

        service.playlist(source, forceRefresh = true)

        val index = service.datesFor(source)!!
        val catalog = service.catalogFor(source)!!
        val film = catalog.vodStreams.single { it.name == "Vecchio film" }
        assertTrue("deve essere una novità", index.isNovelty(film.streamId))
        // In categoria ordina la pubblicazione: 1994, non oggi.
        assertEquals("757382400", film.added)
    }

    @Test
    fun `il refresh con lo stesso indirizzo media non cambia gli identificativi`() = runBlocking {
        val service = service()
        val source = source()
        val body = list(
            "#EXTINF:-1 tvg-id=\"uno\",Uno",
            "http://server.esempio/uno.mp4",
            "#EXTINF:-1 tvg-id=\"due\",Due",
            "http://server.esempio/due.mp4",
            "#EXTINF:-1 tvg-id=\"tre\",Tre",
            "http://server.esempio/tre.mp4",
        )
        enqueue(body)
        service.playlist(source)
        val before = service.catalogFor(source)!!.vodStreams.map { it.streamId }
        enqueue(body)

        service.playlist(source, forceRefresh = true)

        assertEquals(before, service.catalogFor(source)!!.vodStreams.map { it.streamId })
    }

    @Test
    fun `un indirizzo media cambiato senza tvg-id non viene associato alla voce vecchia`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(
            list(
                "#EXTINF:-1,Uno senza id",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1,Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1,Tre",
                "http://server.esempio/tre.mp4",
            ),
        )
        service.playlist(source)
        val prima = service.catalogFor(source)!!.vodStreams.map { it.streamId }.toSet()
        enqueue(
            list(
                "#EXTINF:-1,Uno senza id",
                "http://server.esempio/uno-nuovo.mp4",
                "#EXTINF:-1,Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1,Tre",
                "http://server.esempio/tre.mp4",
            ),
        )

        service.playlist(source, forceRefresh = true)

        val dopo = service.catalogFor(source)!!.vodStreams.map { it.streamId }.toSet()
        // Un identificativo vecchio è sparito e uno nuovo è entrato: nessuna
        // associazione basata sul titolo.
        assertEquals(3, prima.size)
        assertEquals(3, dopo.size)
        assertEquals(2, (prima intersect dopo).size)
    }

    @Test
    fun `senza storico il catalogo non ha date di primo avvistamento`() = runBlocking {
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            scope = scope,
            io = Dispatchers.Unconfined,
        )
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
            ),
        )

        service.playlist(source())

        assertNull(service.datesFor(source()))
        assertTrue(service.catalogFor(source())!!.vodStreams.all { it.added == null })
    }

    @Test
    fun `una prima lettura corta non crea la baseline e viene segnalata`() = runBlocking {
        val service = service()
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
            ),
        )

        service.playlist(source())

        val store = M3uNoveltyStore(dir = directory)
        assertEquals(M3uNoveltyNotice.FIRST_READ_CONFIRMATION, store.notice(source().id))
        val catalog = service.catalogFor(source())!!
        assertTrue(catalog.vodStreams.none { service.datesFor(source())!!.isNovelty(it.streamId) })
    }

    @Test
    fun `dopo un errore di rete la lista buona non cambia`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(
            list(
                "#EXTINF:-1 tvg-id=\"uno\",Uno",
                "http://server.esempio/uno.mp4",
                "#EXTINF:-1 tvg-id=\"due\",Due",
                "http://server.esempio/due.mp4",
                "#EXTINF:-1 tvg-id=\"tre\",Tre",
                "http://server.esempio/tre.mp4",
            ),
        )
        service.playlist(source)
        val before = service.catalogFor(source)!!.vodStreams.map { it.streamId }
        server.enqueue(MockResponse().setResponseCode(500))

        // Il servizio tiene la copia buona: nessuna voce nuova, nessuna data nuova.
        service.playlist(source, forceRefresh = true)

        assertEquals(before, service.catalogFor(source)!!.vodStreams.map { it.streamId })
        assertFalse(service.catalogFor(source)!!.vodStreams.any { service.datesFor(source)!!.isNovelty(it.streamId) })
    }

    @Test
    fun `una prima lettura corta chiede la conferma e non scrive lo storico`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE))

        service.playlist(source)

        val review = service.noveltyReview(source)!!
        assertEquals(M3uNoveltyNotice.FIRST_READ_CONFIRMATION, review.notice)
        assertEquals("la baseline non crea novità", 0, review.entering)
        // La proposta è in sospeso: nessuna voce è entrata nella storia.
        val state = M3uNoveltyStore(dir = directory).load(source.id)
        assertTrue("nessuna baseline senza conferma", state!!.entries.isEmpty())
        assertTrue(state.awaitingFirstRead)
    }

    @Test
    fun `confermare la prima lettura corta crea la base e nessuna novita`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE))
        service.playlist(source)
        val review = service.noveltyReview(source)!!

        val action = service.confirmNovelty(source, review.fingerprint)

        assertEquals(M3uNoveltyAction.Applied(0), action)
        assertNull("niente da chiedere dopo la conferma", service.noveltyReview(source))
        // Nessuna voce diventa una novità: la lista è la nuova base di riferimento.
        assertTrue(service.catalogFor(source)!!.vodStreams.none { service.datesFor(source)!!.isNovelty(it.streamId) })
    }

    @Test
    fun `una conferma su un contenuto cambiato non si applica e chiede una nuova verifica`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE))
        service.playlist(source)
        val fingerprint = service.noveltyReview(source)!!.fingerprint
        // La lista cambia mentre il pannello è aperto.
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        service.playlist(source, forceRefresh = true)

        val action = service.confirmNovelty(source, fingerprint)

        assertEquals(M3uNoveltyAction.Stale, action)
        // La verifica nuova riguarda il contenuto nuovo: tre voci.
        assertEquals(3, service.noveltyReview(source)!!.total)
    }

    @Test
    fun `la riduzione sospetta offre la conferma e dice quante voci entrano`() = runBlocking {
        val service = service()
        val source = source()
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE, ITEM_QUATTRO, SRC_QUATTRO))
        service.playlist(source)
        // La lista si riduce a una voce mai vista: riduzione voluta o lettura a metà.
        enqueue(list(ITEM_NUOVO, SRC_NUOVO))

        service.playlist(source, forceRefresh = true)

        val review = service.noveltyReview(source)!!
        assertEquals(M3uNoveltyNotice.REDUCTION_CONFIRMATION, review.notice)
        assertEquals(4, review.known)
        assertEquals(1, review.entering)
        assertEquals("le altre restano nello storico, non spariscono", 4, review.missing)
    }

    @Test
    fun `riallineare l orologio registra le voci nuove e lascia le date future com erano`() = runBlocking {
        val service = service()
        val source = source()
        // Storico già creato quando l'orologio della TV era avanti: il primo
        // avvistamento delle voci è una data che non è ancora arrivata.
        val future = System.currentTimeMillis() + 3_600_000L
        val ahead = M3uNoveltyStore(dir = directory, clock = Clock { future })
        // Gli identificativi sono quelli veri della lista: hash del `tvg-id`, non
        // il titolo. Si ricavano dal parser, come farebbe la lettura.
        val baseline = M3uParser.parse(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        val entries = (baseline as M3uParseResult.Success).entries
        val ids = M3uDateIndex.localIds(entries).map { SourceIds.scoped(source.id, it) }
        ahead.applyRead(source.id, ids)
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE, ITEM_QUATTRO, SRC_QUATTRO))

        service.playlist(source)

        val blocked = service.noveltyReview(source)!!
        assertEquals(M3uNoveltyNotice.CLOCK_BEHIND, blocked.notice)
        assertEquals("solo la voce nuova può entrare", 1, blocked.unseen)
        assertEquals(3, blocked.futureDates)

        // L'azione lavora sul contenuto già esaminato, senza riscaricare la lista.
        val action = service.alignNoveltyClock(source)

        assertEquals(M3uNoveltyAction.Applied(1), action)
        val after = service.noveltyReview(source)!!
        // Sbloccato, ma le date scritte male restano lì: solo un avviso.
        assertEquals(M3uNoveltyNotice.FUTURE_DATES, after.notice)
        assertEquals(3, after.futureDates)
        assertFalse("niente da confermare", after.awaitingConfirmation)
        val stored = M3uNoveltyStore(dir = directory).load(source.id)!!
        assertEquals("le voci nuove entrano adesso", 1, stored.entries.count { !it.baseline })
        assertTrue(
            "le date scritte con l'orologio avanti restano nel futuro, non vengono arretrate",
            stored.entries.filter { it.baseline }.all { it.firstSeenAtMillis > System.currentTimeMillis() },
        )
    }

    // ------------------------------------------------- avvio dalla copia su disco
    //
    // Dopo un riavvio la lista arriva dalla copia (nessuna rete), ma Novità e
    // ordinamento devono tornare subito: l'indice delle date si ricostruisce
    // dallo storico già salvato, senza scrivere e senza creare una baseline.

    private fun playlistOf(vararg items: String) = M3uPlaylist(
        sourceId = source().id,
        fetchedAtMillis = System.currentTimeMillis(),
        entries = (M3uParser.parse(list(*items)) as M3uParseResult.Success).entries,
    )

    /**
     * Stato di un riavvio vero: **storico** già scritto (baseline + una voce
     * comparsa dopo) e **copia della lista** su disco, appena scaricata, con la
     * stessa lista. Nessuna rete: se il servizio provasse a scaricare, il test
     * resterebbe in attesa della risposta che non c'è.
     */
    private fun storeWithNovelty(): M3uNoveltyStore {
        val store = M3uNoveltyStore(dir = directory)
        val baseline = M3uParser.parse(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        val ids = M3uDateIndex.localIds((baseline as M3uParseResult.Success).entries)
            .map { SourceIds.scoped(source().id, it) }
        runBlocking { store.applyRead(source().id, ids) }
        val withNovelty =
            M3uParser.parse(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE, ITEM_NUOVO, SRC_NUOVO))
        val ids2 = M3uDateIndex.localIds((withNovelty as M3uParseResult.Success).entries)
            .map { SourceIds.scoped(source().id, it) }
        runBlocking { store.applyRead(source().id, ids2) }
        runBlocking {
            M3uCache(cacheDir = directory).save(
                M3uPlaylist(
                    sourceId = source().id,
                    fetchedAtMillis = System.currentTimeMillis(),
                    entries = withNovelty.entries,
                ),
            )
        }
        return store
    }

    @Test
    fun `all avvio la copia su disco non scarica ma ricostruisce le date dallo storico`() = runBlocking {
        val store = storeWithNovelty()
        // La copia su disco è appena stata scaricata: nessuna richiesta. Se il
        // servizio provasse comunque a scaricare, la risposta mancherebbe e il
        // test fallirebbe per timeout invece di passare in silenzio.
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = store,
            scope = scope,
            io = Dispatchers.Unconfined,
        )

        val playlist = service.playlist(source())

        assertNotNull("la lista deve arrivare dalla copia", playlist)
        assertEquals(
            "la copia su disco non fa partire nessuna richiesta",
            0,
            server.requestCount,
        )
        val index = service.datesFor(source())
        assertNotNull("l'indice delle date si ricostruisce dalla copia", index)
        val catalog = service.catalogFor(source())!!
        val nuovo = catalog.vodStreams.single { index!!.isNovelty(it.streamId) }
        assertEquals("Nuovo", nuovo.name)
        // Le voci della baseline restano senza data: nessuna data inventata.
        assertTrue(
            catalog.vodStreams.filter { it.name != "Nuovo" }.all { it.added == null },
        )
        // Ordinamento disponibile subito, senza "Aggiorna catalogo".
        assertNotNull(index!!.categoryDateSeconds(nuovo.streamId))
    }

    @Test
    fun `all avvio lo storico non viene riscritto`() = runBlocking {
        val store = storeWithNovelty()
        val file = store.fileFor(source().id)
        val before = file.readText()
        val modifiedBefore = file.lastModified()
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = store,
            scope = scope,
            io = Dispatchers.Unconfined,
        )

        service.playlist(source())
        service.playlist(source())

        assertEquals("storico identico", before, file.readText())
        assertEquals("nessuna scrittura", modifiedBefore, file.lastModified())
    }

    @Test
    fun `all avvio senza storico le voci restano senza data e senza novita`() = runBlocking {
        // Solo la copia della lista: nessuno storico per questa lista.
        M3uCache(cacheDir = directory).save(playlistOf(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = M3uNoveltyStore(dir = directory),
            scope = scope,
            io = Dispatchers.Unconfined,
        )

        service.playlist(source())

        assertEquals("la copia vale, nessuna richiesta", 0, server.requestCount)
        assertNull("niente indice senza storico", service.datesFor(source()))
        val catalog = service.catalogFor(source())!!
        assertEquals(3, catalog.vodStreams.size)
        assertTrue(catalog.vodStreams.all { it.added == null })
        assertFalse(
            "nessuna baseline creata dalla sola copia",
            M3uNoveltyStore(dir = directory).fileFor(source().id).exists(),
        )
    }

    @Test
    fun `all avvio con storico illeggibile nessuna data e la copia resta da parte`() = runBlocking {
        val store = M3uNoveltyStore(dir = directory)
        val file = store.fileFor(source().id)
        // File troncato a metà: il parsing fallisce e lo store mette da parte la
        // copia rotta (una versione futura, invece, viene solo ignorata).
        file.writeText("""{"version": 1, "sourceId": "${source().id}", "entries": [""")
        M3uCache(cacheDir = directory).save(playlistOf(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = store,
            scope = scope,
            io = Dispatchers.Unconfined,
        )

        service.playlist(source())

        assertEquals("la copia vale, nessuna richiesta", 0, server.requestCount)
        assertNull("indice assente: niente da leggere", service.datesFor(source()))
        assertTrue(service.catalogFor(source())!!.vodStreams.all { it.added == null })
        // Il file illeggibile non si sovrascrive: resta accanto a quello nuovo.
        // (Se il servizio lo avesse riscritto, questa copia non esisterebbe.)
        assertNotNull("la copia rotta resta da parte", store.corruptedCopy(source().id))
        assertFalse("nessuna baseline ricreata in silenzio", file.exists())
    }

    @Test
    fun `all avvio con una conferma in sospeso l indice non sblocca lo storico`() = runBlocking {
        // Prima lettura corta: storico in attesa di conferma, nessuna baseline.
        val store = M3uNoveltyStore(dir = directory)
        val short = M3uParser.parse(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE))
        val ids = M3uDateIndex.localIds((short as M3uParseResult.Success).entries)
            .map { SourceIds.scoped(source().id, it) }
        runBlocking { store.applyRead(source().id, ids) }
        val before = store.fileFor(source().id).readText()
        M3uCache(cacheDir = directory).save(playlistOf(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE))
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = store,
            scope = scope,
            io = Dispatchers.Unconfined,
        )

        service.playlist(source())

        assertEquals("la copia vale, nessuna richiesta", 0, server.requestCount)
        // La conferma è ancora lì, e lo storico non è stato toccato.
        val review = service.noveltyReview(source())!!
        assertEquals(M3uNoveltyNotice.FIRST_READ_CONFIRMATION, review.notice)
        assertTrue(review.awaitingConfirmation)
        assertEquals(before, store.fileFor(source().id).readText())
        // Nessuna voce diventa novità finché la conferma è in sospeso.
        val index = service.datesFor(source())
        if (index != null) {
            assertTrue(service.catalogFor(source())!!.vodStreams.none { index.isNovelty(it.streamId) })
        }
    }

    @Test
    fun `la ricostruzione dallo storico non sostituisce un indice gia pubblicato da una lettura`() = runBlocking {
        val service = M3uSourceService(
            client = M3uClient(OkHttpClient()),
            cache = M3uCache(cacheDir = directory),
            indexCache = M3uIndexCache(cacheDir = directory),
            registry = M3uUrlRegistry(emptyList()),
            noveltyStore = M3uNoveltyStore(dir = directory),
            scope = scope,
            io = Dispatchers.Unconfined,
        )
        enqueue(list(ITEM_UNO, SRC_UNO, ITEM_DUE, SRC_DUE, ITEM_TRE, SRC_TRE))
        service.playlist(source())
        val afterRead = service.datesFor(source())
        assertNotNull(afterRead)

        service.ensureDates(source(), playlistOf(ITEM_UNO, SRC_UNO))

        assertSame("la lettura vera vince sulla ricostruzione", afterRead, service.datesFor(source()))
    }

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000L

    private companion object {
        const val ITEM_UNO = "#EXTINF:-1 tvg-id=\"uno\",Uno"
        const val SRC_UNO = "http://server.esempio/uno.mp4"
        const val ITEM_DUE = "#EXTINF:-1 tvg-id=\"due\",Due"
        const val SRC_DUE = "http://server.esempio/due.mp4"
        const val ITEM_TRE = "#EXTINF:-1 tvg-id=\"tre\",Tre"
        const val SRC_TRE = "http://server.esempio/tre.mp4"
        const val ITEM_QUATTRO = "#EXTINF:-1 tvg-id=\"quattro\",Quattro"
        const val SRC_QUATTRO = "http://server.esempio/quattro.mp4"
        const val ITEM_NUOVO = "#EXTINF:-1 tvg-id=\"nuovo\",Nuovo"
        const val SRC_NUOVO = "http://server.esempio/nuovo.mp4"
    }
}

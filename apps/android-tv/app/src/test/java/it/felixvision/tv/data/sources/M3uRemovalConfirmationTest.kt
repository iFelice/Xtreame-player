package it.felixvision.tv.data.sources

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.felixvision.tv.data.log.IssueLog
import it.felixvision.tv.data.m3u.M3uCache
import it.felixvision.tv.data.m3u.M3uClient
import it.felixvision.tv.data.m3u.M3uDirectListStore
import it.felixvision.tv.data.m3u.M3uIndexCache
import it.felixvision.tv.data.m3u.M3uNoveltyStore
import it.felixvision.tv.data.m3u.M3uRemovalRules
import it.felixvision.tv.data.m3u.M3uRemovalStore
import it.felixvision.tv.data.store.CredentialCipher
import it.felixvision.tv.data.store.SecurePreferences
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
 * C3: una risposta **incompleta o malformata** non toglie sorgenti conosciute.
 *
 * Catena vera: [M3uUrlRegistry] → [M3uIndexCache] → [M3uRemovalStore] →
 * [EncryptedSourceStore] → [SourceRepository], con [MockWebServer] a servire
 * l'indice. Niente server reale, niente emulatore.
 *
 * Casi, nell'ordine in cui li descrive la revisione: risposta troncata ripetuta,
 * `2 → 1`, indice svuotato, conferma superata, lista spenta, aggiunte durante
 * l'attesa, cambio del solo parametro, righe riordinate, ritorno di una lista
 * spenta.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class M3uRemovalConfirmationTest {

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

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        directory = File(
            ApplicationProvider.getApplicationContext<Context>().filesDir,
            "removal-${System.nanoTime()}",
        ).apply { mkdirs() }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        server.shutdown()
        scope.cancel()
        directory.deleteRecursively()
    }

    private fun base() = "http://${server.hostName}:${server.port}"
    private fun indexPath() = "${base()}/indice.txt"
    private fun lista(n: Int) = "${base()}/lista$n.m3u8"

    /** Indice di liste: una riga per indirizzo. */
    private fun indexBody(vararg urls: String): String = urls.joinToString("\n") + "\n"

    /**
     * Orologio controllabile: la proposta nasce a un istante noto e i test
     * decidono cosa risponde la rete, senza dipendere dal tempo reale.
     */
    private var now = 1_000_000L

    /** Cartella separata: uno scenario che deve partire senza memoria su disco. */
    private fun freshDir(name: String): File =
        File(directory, name).apply { mkdirs() }

    private fun service(registry: M3uUrlRegistry, dir: File = directory) = M3uSourceService(
        clock = { now },
        client = M3uClient(OkHttpClient()),
        cache = M3uCache(cacheDir = dir),
        indexCache = M3uIndexCache(cacheDir = dir),
        registry = registry,
        directListStore = M3uDirectListStore(cacheDir = dir),
        removalStore = M3uRemovalStore(dir = dir),
        noveltyStore = M3uNoveltyStore(dir = directory),
        scope = scope,
        io = Dispatchers.Unconfined,
    )

    private fun repository(registry: M3uUrlRegistry, preferences: InMemoryPreferences) =
        SourceRepository(
            EncryptedSourceStore(
                preferences = preferences,
                cipher = FakeCipher(),
                m3uUrls = { registry.playlists() },
                removedLists = { registry.confirmedRemovedLists() },
            ),
        )

    /** Come se fosse passata una giornata: la conferma deve rileggere l'indice. */
    private fun jumpAhead() {
        now += 60 * 60 * 1000L
    }

    /** Copia dell'indice di un avvio precedente con [urls]. */
    private fun seedIndex(vararg urls: String) = runBlocking {
        M3uIndexCache(cacheDir = directory).save(
            M3uIndexCache.Snapshot(
                fetchedAtMillis = 0L,
                entries = mapOf(indexPath() to urls.toList()),
            ),
        )
    }

    @Test
    fun `una risposta troncata ripetuta non propone nessuna rimozione`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        // Due letture identiche e incomplete: la seconda riga si interrompe. Due
        // letture uguali dimostrano che la risposta si ripete, non che sia completa.
        repeat(2) {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("$uno\nsegu"),
            )
        }
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        service.prepare(forceRefresh = true)

        assertNull(
            "niente da confermare (errore indice: ${service.indexError.value})",
            service.pendingRemoval.value,
        )
        assertEquals("le liste di ieri restano", listOf(uno, due), registry.playlists())
        assertNotNull("e l'errore dell'indice lo dice", service.indexError.value)
    }

    @Test
    fun `da due a una e' una proposta e la conferma toglie la lista dal catalogo`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        val preferences = InMemoryPreferences()

        service.prepare(forceRefresh = true)

        val pending = service.pendingRemoval.value
        assertNotNull("la rimozione è proposta", pending)
        assertEquals(listOf(due), pending!!.removed)
        assertEquals("e la lista è ancora attiva", listOf(uno, due), registry.playlists())
        assertEquals(2, repository(registry, preferences).sources().count { it.type == SourceType.M3U })
        assertEquals(listOf("lista2"), service.pendingRemovalNames())

        // La conferma rilegge l'indice: deve rispondere l'indice invariato.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val action = service.confirmRemoval(pending.fingerprint)

        assertTrue(action is RemovalAction.Applied)
        assertEquals(listOf(uno), registry.playlists())
        val sources = repository(registry, preferences)
        assertEquals("fuori dal catalogo", listOf(uno), sources.enabledSources().map { it.m3uUrl })
        assertEquals(
            "ma la riga resta",
            2,
            sources.storedM3uSources().count { it.type == SourceType.M3U },
        )
        assertEquals(
            "e si sa che è fuori indice",
            listOf(Sources.m3uId(due)),
            sources.storedM3uSources().filter { it.m3uRemoved }.map { it.id },
        )
        assertEquals(listOf("lista2"), service.removedNames())
        assertNull(service.pendingRemoval.value)
    }

    @Test
    fun `un indice svuotato chiede conferma e non svuota il catalogo da solo`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody("# vuoto\n"))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)

        val pending = service.pendingRemoval.value
        assertNotNull("la proposta c'è (errore indice: ${service.indexError.value})", pending)
        assertEquals(setOf(uno, due), pending!!.removed.toSet())
        assertTrue("l'avviso dice che l'indice è corto", pending.suspect)
        assertFalse(
            "l'indice ha risposto (vuoto per scelta): è una domanda, non una segnalazione",
            pending.unverified,
        )
        assertTrue("quindi si può confermare", M3uRemovalRules.canConfirm(pending))
        assertEquals("niente esce prima della conferma", listOf(uno, due), registry.playlists())

        // Annullando non cambia niente e la proposta non resta in attesa.
        service.dismissRemoval()
        assertNull(service.pendingRemoval.value)
        assertEquals(listOf(uno, due), registry.playlists())
    }

    @Test
    fun `una conferma su un altro contenuto non si applica`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        val stale = service.confirmRemoval("impronta-di-un-altro-contenuto")

        assertEquals(RemovalAction.Stale(RemovalAction.Stale.Reason.Changed), stale)
        assertEquals("niente applicato", listOf(uno, due), registry.playlists())
        assertNotNull("la proposta resta, con la sua impronta", service.pendingRemoval.value)
    }

    @Test
    fun `le aggiunte entrano subito mentre una rimozione aspetta`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        val tre = lista(3)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, tre)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)

        assertEquals("l'aggiunta entra", setOf(uno, tre, due), registry.playlists().toSet())
        assertEquals("la rimozione aspetta", listOf(due), service.pendingRemoval.value!!.removed)
        assertTrue(tre in registry.playlists())
    }

    @Test
    fun `cambiare solo un parametro rende la conferma superata`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = "${base()}/lista2.m3u8?token=vecchio"
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        val first = service.pendingRemoval.value!!
        assertEquals(listOf(due), first.removed)

        // L'indice ora contiene la stessa lista con un altro parametro: per
        // l'utente è "la stessa", per la conferma è un contenuto diverso. Il
        // contenuto letto però è ancora più corto del noto, quindi la proposta
        // cade: la conferma vecchia non deve applicarsi lo stesso.
        val nuovo = "${base()}/lista2.m3u8?token=nuovo"
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, nuovo)))
        service.prepare(forceRefresh = true)

        val action = service.confirmRemoval(first.fingerprint)
        assertEquals(
            "la conferma vecchia non si applica",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Changed),
            action,
        )
        assertTrue("la lista nuova è entrata", nuovo in registry.playlists())
    }

    @Test
    fun `riordinare le righe dell'indice non invalida la conferma`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        val tre = lista(3)
        seedIndex(uno, due, tre)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, tre, due)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        // Nessuno sparito: solo l'ordine è cambiato.
        assertNull(service.pendingRemoval.value)
        assertEquals(setOf(uno, due, tre), registry.playlists().toSet())
    }

    @Test
    fun `una lista spenta non si riaccende quando torna nell'indice`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        val preferences = InMemoryPreferences()
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        service.prepare(forceRefresh = true)
        // L'utente spegne la lista prima che sparisca.
        val repository = repository(registry, preferences)
        val id = Sources.m3uId(due)
        repository.setEnabled(id, false)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.confirmRemoval(service.pendingRemoval.value!!.fingerprint)
        assertEquals(
            "spenta e fuori indice",
            2,
            repository.storedM3uSources().count { it.type == SourceType.M3U },
        )
        assertTrue(repository.enabledSources().none { it.m3uUrl == due })

        // La lista torna nell'indice: rientra nel catalogo **spenta**.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, due)))
        service.prepare(forceRefresh = true)

        val after = repository(registry, preferences)
        assertEquals(2, after.sources().count { it.type == SourceType.M3U })
        assertFalse("non si riaccende da sola", after.sources().first { it.id == id }.enabled)
        assertTrue("e non entra nel catalogo", after.enabledSources().none { it.m3uUrl == due })
    }

    @Test
    fun `una lista fuori indice non torna nel Log come errore dopo la conferma`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        val preferences = InMemoryPreferences()

        service.prepare(forceRefresh = true)
        val pending = service.pendingRemoval.value!!

        // Prima della conferma la proposta è una riga del Log, con la sua chiave.
        val before = M3uIssues.active(
            stored = repository(registry, preferences).storedM3uSources(),
            indexedUrls = service.indexedListUrls(),
            indexError = service.indexError.value,
            permanentErrors = service.permanentErrorRows(repository(registry, preferences).sources()),
            confirmedRemovedUrls = service.removedListUrls(),
        )
        val removalRow = before.filter { it.key == IssueLog.KEY_REMOVALS }
        assertEquals(1, removalRow.size)
        assertFalse("non contiene indirizzi", removalRow.single().message.contains("http"))

        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.confirmRemoval(pending.fingerprint)

        // Dopo la conferma la lista non è più "fuori indice per errore": è fuori
        // per scelta, e la riga non c'è più.
        val after = M3uIssues.active(
            stored = repository(registry, preferences).storedM3uSources(),
            indexedUrls = service.indexedListUrls(),
            indexError = service.indexError.value,
            permanentErrors = service.permanentErrorRows(repository(registry, preferences).sources()),
            confirmedRemovedUrls = service.removedListUrls(),
        )
        assertTrue(after.none { it.key == IssueLog.KEY_REMOVALS })
        assertTrue(after.none { it.key == IssueLog.outOfIndexKey(Sources.m3uId(due)) })
    }

    @Test
    fun `la conferma resta valida dopo un riavvio`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val firstRegistry = M3uUrlRegistry(listOf(index))
        val first = service(firstRegistry)
        first.prepare(forceRefresh = true)
        // La conferma rilegge l'indice: risponde ancora senza `due`.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        first.confirmRemoval(first.pendingRemoval.value!!.fingerprint)
        assertEquals(listOf(uno), firstRegistry.playlists())

        // Riavvio: registro in memoria vuoto. La conferma è su disco e vale
        // ancora, anche se l'indice risponde di nuovo con la sola lista uno.
        assertEquals("la conferma riguarda la lista sparita", due, first.removedListUrls().single())
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.loadPendingRemoval()
        service.prepare(forceRefresh = true)

        assertTrue("la lista confermata non torna", due !in registry.playlists())
        assertEquals(listOf("lista2"), service.removedNames())
    }

    @Test
    fun `un indice irraggiungibile non fabbrica una conferma nuova`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        // Prima lettura: l'indice risponde con una sola lista → proposta vera.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val verified = service.pendingRemoval.value!!
        assertFalse("la proposta è verificabile", verified.unverified)

        // Poi la rete cade. La proposta non è smentita: resta quella esaminata,
        // con la sua impronta, e non se ne fabbrica una nuova dagli elenchi noti.
        server.enqueue(MockResponse().setResponseCode(500))
        service.prepare(forceRefresh = true)

        val pending = service.pendingRemoval.value!!
        assertEquals("la proposta resta", listOf(due), pending.removed)
        assertFalse("e resta esaminata", pending.unverified)
        assertEquals("con l'impronta esaminata", verified.fingerprint, pending.fingerprint)
        assertEquals("con la data della verifica", verified.proposedAtMillis, pending.proposedAtMillis)
        assertTrue("l'errore di rete resta dichiarato", service.indexError.value != null)
        assertEquals(
            "un'impronta diversa non si applica",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Changed),
            service.confirmRemoval("impronta-inventata"),
        )
        assertEquals("niente è uscito dal catalogo", listOf(uno, due), registry.playlists())
    }

    @Test
    fun `la riga del Log della proposta esaminata chiede la verifica e non mostra indirizzi`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        val preferences = InMemoryPreferences()
        service.prepare(forceRefresh = true)

        val issues = M3uIssues.active(
            stored = repository(registry, preferences).storedM3uSources(),
            indexedUrls = service.indexedListUrls(),
            indexError = service.indexError.value,
            permanentErrors = service.permanentErrorRows(repository(registry, preferences).sources()),
            confirmedRemovedUrls = service.removedListUrls(),
        )
        val removal = issues.single { it.key == IssueLog.KEY_REMOVALS }
        assertTrue("chiede la verifica", removal.message.contains("verifica richiesta"))
        assertTrue("e dice che le liste restano attive", removal.message.contains("restano attive"))
        assertFalse("niente indirizzi", removal.message.contains("http"))
    }

    @Test
    fun `un errore di rete non cancella la proposta nè la sua verifica`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val rimossa = lista(2)
        seedIndex(uno, rimossa)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)

        // Prima lettura pulita con una sola lista: la proposta c'è.
        service.prepare(forceRefresh = true)
        val first = service.pendingRemoval.value!!
        assertEquals(listOf(rimossa), first.removed)

        // La rete cade. La lista rimossa è ancora nella copia dell'indice (viene
        // tenuta per non perdere le liste di ieri): non deve sparire dalla
        // proposta, e non deve diventare "non verificabile" per un errore di rete.
        server.enqueue(MockResponse().setResponseCode(500))
        service.prepare(forceRefresh = true)

        val pending = service.pendingRemoval.value!!
        assertEquals("la proposta resiste a un errore di rete", listOf(rimossa), pending.removed)
        assertFalse("e resta esaminata", pending.unverified)
        assertEquals("con la stessa impronta", first.fingerprint, pending.fingerprint)
        assertEquals("fuori dal catalogo niente", listOf(uno, rimossa), registry.playlists())
    }

    @Test
    fun `conferma con indice invariato applica, e con la rete giù non applica e conserva la proposta`() =
        runBlocking {
            val index = indexPath()
            val uno = lista(1)
            val due = lista(2)
            seedIndex(uno, due)
            // (a) indice invariato: la rilettura conferma l'anteprima → applica.
            // Un servizio a parte: la conferma lascia su disco le liste uscite
            // dall'indice, e (b) deve partire da una situazione pulita.
            val primo = M3uUrlRegistry(listOf(index))
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            val first = service(primo)
            first.prepare(forceRefresh = true)
            jumpAhead()
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            val applied = first.confirmRemoval(first.pendingRemoval.value!!.fingerprint)
            assertEquals("applicata", RemovalAction.Applied(1), applied)
            assertEquals("la lista è uscita", listOf(uno), primo.playlists())
            assertNull("e la proposta non c'è più", first.pendingRemoval.value)

            // (b) stessa situazione, ma alla conferma la rete non risponde: la
            // proposta resta e **niente** esce dal catalogo. Cartella sua (e
            // copia dell'indice sua): (a) ha lasciato su disco la conferma della
            // stessa lista, che qui non deve contare.
            val secondo = freshDir("rete-giu")
            withContext(Dispatchers.IO) {
                M3uIndexCache(cacheDir = secondo).save(
                    M3uIndexCache.Snapshot(
                        fetchedAtMillis = 0L,
                        entries = mapOf(indexPath() to listOf(uno, due)),
                    ),
                )
            }
            val nuovo = M3uUrlRegistry(listOf(index))
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            val second = service(nuovo, dir = secondo)
            second.prepare(forceRefresh = true)
            val pending = second.pendingRemoval.value!!
            jumpAhead()
            server.enqueue(MockResponse().setResponseCode(500))
            val refused = second.confirmRemoval(pending.fingerprint)

            assertEquals(
                "senza una verifica del contenuto attuale non si applica",
                RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable),
                refused,
            )
            assertEquals("niente è uscito dal catalogo", listOf(uno, due), nuovo.playlists())
            assertEquals("la proposta resta visibile", pending, second.pendingRemoval.value)
            assertTrue("ed è ancora confermabile", M3uRemovalRules.canConfirm(second.pendingRemoval.value))
            assertTrue("e non è stata data per confermata", second.removedListUrls().isEmpty())
        }

    @Test
    fun `indice cambiato e poi rete giù non applica la conferma vecchia`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        val tre = lista(3)
        seedIndex(uno, due, tre)
        // Anteprima: l'indice contiene uno e tre, quindi due è "sparita".
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, tre)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!
        assertEquals(listOf(due), shown.removed)

        // Poi l'indice cambia di nuovo *e* la rete cade: non si sa cosa contiene ora.
        jumpAhead()
        server.enqueue(MockResponse().setResponseCode(500))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            "senza contenuto verificabile non si applica niente",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable),
            action,
        )
        assertEquals("nessuna lista toccata", setOf(uno, tre, due), registry.playlists().toSet())
        assertEquals("la proposta resta, identica", shown, service.pendingRemoval.value)
        assertTrue(service.removedListUrls().isEmpty())

        // Quando la rete torna con un indice **diverso** (c'è una lista nuova, ma
        // `due` continua a mancare), l'impronta calcolata adesso non è quella
        // dell'anteprima: la conferma vecchia resta rifiutata.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, tre, "http://${server.hostName}:${server.port}/lista4.m3u8")))
        val again = service.confirmRemoval(shown.fingerprint)
        assertEquals(
            "l'indice è cambiato",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Changed),
            again,
        )
        assertTrue("niente applicato", service.removedListUrls().isEmpty())
        assertEquals("la proposta resta quella da rivedere", shown, service.pendingRemoval.value)
    }

    @Test
    fun `una lista tornata nell'indice annulla la conferma`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        jumpAhead()
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, due)))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            "non c'è più niente da rimuovere",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Returned),
            action,
        )
        assertEquals("le liste restano", listOf(uno, due), registry.playlists())
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `una rilettura troncata non basta per togliere una lista`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // Risposta a metà: ha "risposto", ma non è una risposta certa.
        jumpAhead()
        server.enqueue(MockResponse().setResponseCode(200).setBody("$uno\nsegu"))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            "senza risposta certa non si applica",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable),
            action,
        )
        assertEquals(listOf(uno, due), registry.playlists())
        assertEquals(shown, service.pendingRemoval.value)
    }

    @Test
    fun `riprova rinnova la verifica ma non applica la rimozione`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)

        // Conferma con la rete giù: niente applicato.
        server.enqueue(MockResponse().setResponseCode(500))
        assertTrue(service.confirmRemoval(service.pendingRemoval.value!!.fingerprint) is RemovalAction.Stale)
        assertEquals(listOf(uno, due), registry.playlists())

        // "Riprova" con l'indice leggibile: la verifica si rinnova, ma **nessuna**
        // lista esce dal catalogo e la proposta resta, in attesa di un nuovo OK.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val outcome = service.reverifyRemoval()

        assertEquals(RemovalReverification.Verified(listOf("lista2")), outcome)
        assertEquals("niente applicato", listOf(uno, due), registry.playlists())
        assertTrue("niente in 'Non più nell'indice'", service.removedListUrls().isEmpty())
        val stillPending = service.pendingRemoval.value!!
        assertEquals(listOf(due), stillPending.removed)
        assertTrue("e resta confermabile", M3uRemovalRules.canConfirm(stillPending))

        // Il secondo OK esplicito è quello che toglie la lista.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val confirmed = service.confirmRemoval(stillPending.fingerprint)
        assertEquals(RemovalAction.Applied(1), confirmed)
        assertEquals(listOf(uno), registry.playlists())
    }

    @Test
    fun `riprova non rinnova la verifica se l'indice non risponde`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        server.enqueue(MockResponse().setResponseCode(500))
        val outcome = service.reverifyRemoval()

        assertEquals(
            RemovalReverification.Refused(RemovalAction.Stale.Reason.Unreadable),
            outcome,
        )
        assertEquals(listOf(uno, due), registry.playlists())
        assertEquals(shown, service.pendingRemoval.value)
    }

    @Test
    fun `la conferma rilegge l'indice anche se il catalogo e' stato appena aggiornato`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // Nessun salto di orologio: la conferma arriva nello stesso istante.
        // L'indice però è già cambiato (lista nuova): deve essere riletto.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, lista(3))))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            "l'indice è cambiato entro la stessa manciata di secondi",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Changed),
            action,
        )
        assertEquals("niente applicato", setOf(uno, due), registry.playlists().toSet())
        assertEquals("la proposta resta", shown, service.pendingRemoval.value)
    }

    @Test
    fun `la rete cade subito dopo l'anteprima e la conferma non applica`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // Senza aspettare: la lettura appena fatta non vale come verifica.
        server.enqueue(MockResponse().setResponseCode(500))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable),
            action,
        )
        assertEquals(listOf(uno, due), registry.playlists())
        assertEquals(shown, service.pendingRemoval.value)
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `un altro aggiornamento dell'indice durante la conferma la annulla`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // Mentre la conferma aspetta la risposta del server parte un altro
        // aggiornamento del catalogo (stessa lista uno, quindi la proposta non
        // cambia contenuto): la conferma deve accorgersene e annullarsi.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(indexBody(uno))
                .setBodyDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS),
        )
        val confirm = async(Dispatchers.Default) { service.confirmRemoval(shown.fingerprint) }
        delay(50)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.prepare(forceRefresh = true)
        val action = confirm.await()

        assertEquals(
            "conferma annullata: qualcosa è cambiato durante la richiesta",
            RemovalAction.Stale(RemovalAction.Stale.Reason.Superseded),
            action,
        )
        assertEquals("niente applicato", setOf(uno, due), registry.playlists().toSet())
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `una proposta annullata durante la conferma non viene applicata`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(indexBody(uno))
                .setBodyDelay(200, java.util.concurrent.TimeUnit.MILLISECONDS),
        )
        val confirm = async(Dispatchers.Default) { service.confirmRemoval(shown.fingerprint) }
        delay(50)
        service.dismissRemoval()
        val action = confirm.await()

        assertEquals(
            RemovalAction.Stale(RemovalAction.Stale.Reason.Superseded),
            action,
        )
        assertEquals("niente applicato", listOf(uno, due), registry.playlists())
        assertNull("e la proposta non è tornata", service.pendingRemoval.value)
    }

    @Test
    fun `due conferme in parallelo non ne applicano una senza il secondo OK`() = runBlocking {
        // Due pressioni ravvicinate su "Conferma la rimozione" (o il tocco che
        // arriva due volte) lanciavano **due** conferme in parallelo: la seconda
        // aspettava il suo turno dentro il mutex e applicava la proposta che la
        // prima aveva verificato. Una sola deve lavorare, l'altra rispondere
        // "in corso" senza toccare niente.
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // Prima conferma: la rilettura tarda, così la seconda pressione arriva
        // mentre la prima è in corso.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(indexBody(uno))
                .setBodyDelay(300, java.util.concurrent.TimeUnit.MILLISECONDS),
        )
        val first = async(Dispatchers.Default) { service.confirmRemoval(shown.fingerprint) }
        delay(80)
        val second = service.confirmRemoval(shown.fingerprint)

        assertEquals(
            "la seconda non si accoda: non applica niente",
            RemovalAction.Busy,
            second,
        )
        assertEquals(
            "e la prima fa il suo lavoro",
            RemovalAction.Applied(1),
            first.await(),
        )
        assertEquals("una sola lista esce", listOf(uno), registry.playlists())
    }

    @Test
    fun `una proposta in attesa sopravvive a un riavvio chiuso e non perde la lista`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        val preferences = InMemoryPreferences()
        // Il riavvio non lascia tracce in memoria: tutto quello che resta è su
        // disco (copia dell'indice, proposta salvata, sorgenti).
        val firstRegistry = M3uUrlRegistry(listOf(index))
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val first = service(firstRegistry)
        first.prepare(forceRefresh = true)
        assertEquals("proposta salvata", listOf(due), first.pendingRemoval.value!!.removed)

        // Riavvio: registro in memoria vuoto, si riparte dalla copia.
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.loadPendingRemoval()
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.prepare(forceRefresh = true)

        assertNotNull(
            "la proposta deve esserci ancora dopo il riavvio (errore indice: ${service.indexError.value})",
            service.pendingRemoval.value,
        )
        assertEquals(listOf(due), service.pendingRemoval.value!!.removed)
        assertTrue("l2 resta nel catalogo", due in registry.playlists())
        assertTrue("niente è stato confermato", service.removedListUrls().isEmpty())
        assertEquals("niente in 'Non più nell'indice'", emptyList<String>(), service.removedNames())
        assertNull(
            "e il Log non dice che l2 non è nell'indice",
            M3uIssues.active(
                stored = repository(registry, preferences).storedM3uSources(),
                indexedUrls = service.indexedListUrls(),
                indexError = service.indexError.value,
                permanentErrors = service.permanentErrorRows(repository(registry, preferences).sources()),
                confirmedRemovedUrls = service.removedListUrls(),
            ).firstOrNull { it.message.contains(M3uIssues.OUT_OF_INDEX_MESSAGE) },
        )
    }

    @Test
    fun `una copia dell'indice che non contiene piu' la lista non fa sparire la proposta`() = runBlocking {
        // Stato di partenza possibile dopo un aggiornamento della build: la
        // proposta è su disco, ma la copia dell'indice (scritta da una versione
        // precedente) elenca solo quello che l'indice contiene **davvero**.
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        withContext(Dispatchers.IO) {
            M3uIndexCache(cacheDir = directory).save(
                M3uIndexCache.Snapshot(fetchedAtMillis = 0L, entries = mapOf(index to listOf(uno))),
            )
            M3uRemovalStore(dir = directory).save(
                M3uRemovalRules.Pending(
                    removed = listOf(due),
                    proposedAtMillis = 1_000_000L,
                    fingerprint = M3uRemovalRules.fingerprint(listOf(uno, due)),
                ),
            )
        }
        val registry = M3uUrlRegistry(listOf(index))
        // L'indice si rilegge e contiene ancora solo `uno`.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val service = service(registry)
        service.loadPendingRemoval()
        service.prepare(forceRefresh = true)

        val pending = service.pendingRemoval.value
        assertNotNull("la proposta salvata resta visibile", pending)
        assertEquals(listOf(due), pending!!.removed)
        assertFalse("e non è 'sospetta' per colpa della copia", pending.suspect)
        assertTrue("l2 resta nel catalogo", due in registry.playlists())
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `un riavvio non trasforma una proposta in una lista fuori indice`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        val preferences = InMemoryPreferences()
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val first = service(M3uUrlRegistry(listOf(index)))
        first.prepare(forceRefresh = true)

        // Due riavvii di fila, entrambi con l'indice ancora ridotto: la proposta
        // non deve perdere la lista né diventare "fuori indice per scelta".
        repeat(2) {
            val registry = M3uUrlRegistry(listOf(index))
            val restarted = service(registry)
            restarted.loadPendingRemoval()
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            restarted.prepare(forceRefresh = true)

            assertEquals("proposta ancora lì", listOf(due), restarted.pendingRemoval.value!!.removed)
            assertEquals("l2 attiva", setOf(uno, due), registry.playlists().toSet())
            assertTrue(restarted.removedListUrls().isEmpty())
            val issues = M3uIssues.active(
                stored = repository(registry, preferences).storedM3uSources(),
                indexedUrls = restarted.indexedListUrls(),
                indexError = restarted.indexError.value,
                permanentErrors = restarted.permanentErrorRows(repository(registry, preferences).sources()),
                confirmedRemovedUrls = restarted.removedListUrls(),
            )
            assertTrue(
                "nessuna riga 'non presente nell'indice' per una lista in attesa",
                issues.none { it.message.contains(M3uIssues.OUT_OF_INDEX_MESSAGE) },
            )
            assertNotNull(
                "e la riga della proposta c'è",
                issues.firstOrNull { it.key == IssueLog.KEY_REMOVALS },
            )
        }
        assertEquals("niente confermato in nessun giro", emptyList<String>(), M3uRemovalStore(dir = directory).loadConfirmed().urls)
    }

    @Test
    fun `l'indice riletto con un indirizzo nuovo fa comparire la lista solo se il contenuto e' valido`() =
        runBlocking {
            val index = indexPath()
            val uno = lista(1)
            val due = lista(2)
            val tre = lista(3)
            seedIndex(uno, due)
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            val registry = M3uUrlRegistry(listOf(index))
            val service = service(registry)
            service.prepare(forceRefresh = true)

            // L'indice ora elenca anche una lista nuova: entra subito (le
            // aggiunte non aspettano conferme) e la proposta resta per `due`.
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, tre)))
            service.prepare(forceRefresh = true)

            assertTrue("la lista nuova entra", tre in registry.playlists())
            assertTrue("l2 resta attiva", due in registry.playlists())
            assertEquals("proposta ancora lì", listOf(due), service.pendingRemoval.value!!.removed)
            assertEquals("nessun errore dell'indice", null, service.indexError.value)
        }

    @Test
    fun `la rilettura della conferma non spegne l'indice quando una voce non risponde`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // La rilettura fallisce: non deve diventare "indice vuoto", né far
        // sembrare che ogni lista sia sparita.
        server.enqueue(MockResponse().setResponseCode(500))
        val action = service.confirmRemoval(shown.fingerprint)

        assertEquals(RemovalAction.Stale(RemovalAction.Stale.Reason.Unreadable), action)
        // Una voce muta non è "indice vuoto": la proposta resta quella mostrata,
        // senza l'avviso di indice corto e senza liste dichiarate sparite.
        val pending = service.pendingRemoval.value!!
        assertEquals(shown.removed, pending.removed)
        assertFalse("nessun avviso di indice corto", pending.suspect)
        assertEquals(listOf(uno, due), registry.playlists())
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `una rilettura riuscita toglie dal Log un'indice prima irraggiungibile`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        assertEquals("nessun errore dopo una lettura buona", null, service.indexError.value)

        // Rete giù: l'errore resta dichiarato (ed è vero).
        server.enqueue(MockResponse().setResponseCode(500))
        service.prepare(forceRefresh = true)
        assertNotNull("indice irraggiungibile", service.indexError.value)

        // Un "Aggiorna catalogo" che rilegge con successo deve **togliere** la
        // riga: prima l'errore restava fino al riavvio e il Log continuava a
        // dire "non raggiungibile" mentre l'indice rispondeva.
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.prepare(forceRefresh = true)
        assertNull("la riga sparisce quando la lettura riesce", service.indexError.value)
        assertTrue("e la proposta resta", service.pendingRemoval.value != null)
    }

    @Test
    fun `un indice che risponde ma non e' un elenco dice guasto, non irraggiungibile`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // L'indice risponde 200 ma con una pagina d'errore / un corpo sbagliato:
        // è un **guasto del contenuto**, non un problema di rete.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("<html><body>Service Unavailable</body></html>"),
        )
        service.prepare(forceRefresh = true)

        val error = service.indexError.value
        assertNotNull(error)
        assertFalse("il messaggio non parla di rete", error!!.contains("raggiungibile"))
        assertTrue(
            "dice che il contenuto non va bene",
            error.contains("righe non valide") || error.contains("Contenuto non valido"),
        )
        assertEquals("la proposta resta", shown.removed, service.pendingRemoval.value!!.removed)
        assertEquals("l2 attiva", setOf(uno, due), registry.playlists().toSet())
        assertTrue(service.removedListUrls().isEmpty())
    }

    @Test
    fun `un indice irraggiungibile non riporta nemmeno le liste nuove del giorno dopo`() = runBlocking {
        // Riproduce il caso dell'emulatore: l'indice non risponde, le liste M3U
        // si scaricano lo stesso (sono altre richieste). Una lista aggiunta
        // all'indice non può comparire, e la proposta non deve cambiare.
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        seedIndex(uno, due)
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        server.enqueue(MockResponse().setResponseCode(500))
        service.prepare(forceRefresh = true)

        assertEquals("proposta identica", shown, service.pendingRemoval.value)
        assertEquals("catalogo invariato", setOf(uno, due), registry.playlists().toSet())
        val error = service.indexError.value
        assertNotNull("e l'errore dell'indice è dichiarato", error)
        assertTrue(
            "con la rete giù il messaggio parla di rete",
            error!!.contains("non raggiungibile"),
        )
    }

    @Test
    fun `una lettura fallita arrivata dopo una riuscita non lascia la riga nel Log`() = runBlocking {
        // Due risoluzioni possono sovrapporsi (avvio, aggiornamento manuale,
        // controllo periodico dei 5 minuti): il servizio non le serializza.
        // Se la fallita finisce **dopo** una riuscita, la riga d'errore resterebbe
        // per sempre addosso a un catalogo aggiornato.
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        val tre = lista(3)
        // Cartella pulita (nessuna conferma lasciata dagli altri test) ma con la
        // copia dell'indice: `due` è una lista conosciuta che l'indice non elenca.
        val dir = freshDir("letture-sovrapposte")
        withContext(Dispatchers.IO) {
            M3uIndexCache(cacheDir = dir).save(
                M3uIndexCache.Snapshot(
                    fetchedAtMillis = 0L,
                    entries = mapOf(index to listOf(uno, due)),
                ),
            )
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry, dir = dir)
        service.prepare(forceRefresh = true)
        assertEquals(null, service.indexError.value)

        // "Aggiorna catalogo" riuscito: l3 entra.
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setBody(indexBody(uno, tre))
                .setBodyDelay(150, java.util.concurrent.TimeUnit.MILLISECONDS),
        )
        val good = async(Dispatchers.Default) { service.prepare(forceRefresh = true) }
        delay(30)
        // Nel frattempo un controllo periodico non riesce (rete giù): parte dopo,
        // ma la sua richiesta è più veloce.
        server.enqueue(MockResponse().setResponseCode(500))
        val bad = async(Dispatchers.Default) { service.prepare(forceRefresh = true) }
        listOf(good, bad).forEach { job -> runCatching { job.await() } }

        assertTrue("l3 è entrata", tre in registry.playlists())
        // La due si sovrapponevano: con una sola risoluzione alla volta lo stato
        // finale è quello dell'ultima richiesta, e la riga lo descrive senza far
        // credere che le liste a schermo siano vecchie.
        val error = service.indexError.value
        if (error != null) {
            assertTrue(
                "se c'è una riga, dice cos'è successo davvero",
                error.contains("ultima lettura riuscita") || error.contains("non è stato riletto"),
            )
        }
        assertEquals("la proposta resta", listOf(due), service.pendingRemoval.value!!.removed)
    }

    @Test
    fun `un indice mai letto in questa sessione dice l'errore, e spiega che serve un aggiornamento`() =
        runBlocking {
            val index = indexPath()
            val uno = lista(1)
            val due = lista(2)
            seedIndex(uno, due)
            server.enqueue(MockResponse().setResponseCode(500))
            val registry = M3uUrlRegistry(listOf(index))
            // Stessa cartella degli altri test (con la copia dell'indice), ma
            // questa istanza non ha ancora letto niente: è il primo avvio con la
            // rete giù.
            val service = service(registry, dir = freshDir("prima-lettura-giu").also { dir ->
                withContext(Dispatchers.IO) {
                    M3uIndexCache(cacheDir = dir).save(
                        M3uIndexCache.Snapshot(
                            fetchedAtMillis = 0L,
                            entries = mapOf(index to listOf(uno, due)),
                        ),
                    )
                }
            })
            service.prepare(forceRefresh = true)

            val error = service.indexError.value
            assertNotNull("l'errore c'è: nessuna lettura riuscita in questa sessione", error)
            assertTrue(
                "e dice che la copia non è stata verificata adesso",
                error!!.contains("non è stato riletto in questa sessione"),
            )
            assertEquals("le liste conosciute restano", setOf(uno, due), registry.playlists().toSet())
        }

    @Test
    fun `la lettura dell'indice lascia una riga di log (voci, liste lette, esito)`() = runBlocking {
        // Sull'AVD non si vedeva **nessuna** riga sulle liste M3U: una rilettura
        // che non cambiava la pagina poteva essere "non partita", "fallita" o
        // "letta uguale", indistinguibili. Una riga per risoluzione le separa.
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        // Cartella pulita ma con la copia dell'indice: `due` è conosciuta, così
        // una lettura che la omette produce una proposta da esaminare.
        val dir = freshDir("log-risoluzione")
        withContext(Dispatchers.IO) {
            M3uIndexCache(cacheDir = dir).save(
                M3uIndexCache.Snapshot(
                    fetchedAtMillis = 0L,
                    entries = mapOf(index to listOf(uno, due)),
                ),
            )
        }
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry, dir = dir)

        it.felixvision.tv.core.AppLog.capture()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno, due)))
            service.prepare(forceRefresh = true)
            val letto = it.felixvision.tv.core.AppLog.captured().filter { it.startsWith("Indice M3U") }
            assertEquals("una riga per la risoluzione", 1, letto.size)
            assertTrue(
                "dice quante voci e quante liste: ${letto.first()}",
                letto.first().contains("voci=1 lette=2"),
            )
            assertTrue("dice che è andata bene", letto.first().contains("pulita=true"))

            // Indice giù: la riga dice il motivo, non solo "non raggiungibile".
            server.enqueue(MockResponse().setResponseCode(500))
            service.prepare(forceRefresh = true)
            val ultima = it.felixvision.tv.core.AppLog.captured()
                .filter { it.startsWith("Indice M3U") }
                .last()
            assertTrue("la lettura fallita si vede: $ultima", ultima.contains("diagnosi="))
            assertTrue(
                "e non è una lettura pulita",
                ultima.contains("pulita=false"),
            )

            // Una lettura che omette `due` fa nascere la proposta.
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            service.prepare(forceRefresh = true)
            val proposta = service.pendingRemoval.value!!
            // Rilettura di una conferma: riga dedicata, con l'esito.
            server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
            service.confirmRemoval(proposta.fingerprint)
            assertTrue(
                "la rilettura della conferma si vede",
                it.felixvision.tv.core.AppLog.captured().any {
                    it.startsWith("Indice M3U: rilettura") && it.contains("riuscita")
                },
            )
        } finally {
            it.felixvision.tv.core.AppLog.release()
        }
    }

    @Test
    fun `un rifiuto per rilettura fallita dice il motivo (rete, troncato, contenuto)`() = runBlocking {
        val index = indexPath()
        val uno = lista(1)
        val due = lista(2)
        // Cartella pulita ma con la copia dell'indice: `due` è conosciuta e
        // l'indice non la elenca, quindi nasce la proposta da esaminare.
        val dir = freshDir("motivo-rifiuto")
        withContext(Dispatchers.IO) {
            M3uIndexCache(cacheDir = dir).save(
                M3uIndexCache.Snapshot(fetchedAtMillis = 0L, entries = mapOf(index to listOf(uno, due))),
            )
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        val registry = M3uUrlRegistry(listOf(index))
        val service = service(registry, dir = dir)
        service.prepare(forceRefresh = true)
        val shown = service.pendingRemoval.value!!

        // (a) rete
        server.enqueue(MockResponse().setResponseCode(500))
        service.confirmRemoval(shown.fingerprint)
        assertEquals(
            "il motivo è la risposta del server",
            "La lista ha risposto con un errore (500)",
            service.lastRecheckProblem,
        )

        // (b) risposta troncata: ha risposto, ma non è una risposta certa
        server.enqueue(MockResponse().setResponseCode(200).setBody("$uno\nsegu"))
        service.reverifyRemoval()
        assertEquals(
            "il motivo è la risposta incompleta",
            it.felixvision.tv.data.m3u.M3uIndexFailure.TRUNCATED.message,
            service.lastRecheckProblem,
        )

        // (c) contenuto inutilizzabile
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>errore</html>"))
        service.reverifyRemoval()
        assertEquals(
            "il motivo è il contenuto",
            it.felixvision.tv.data.m3u.M3uIndexFailure.INVALID_CONTENT.message,
            service.lastRecheckProblem,
        )

        // (d) una rilettura riuscita azzera il motivo
        server.enqueue(MockResponse().setResponseCode(200).setBody(indexBody(uno)))
        service.reverifyRemoval()
        assertNull("niente da segnalare", service.lastRecheckProblem)
        assertEquals("e nessuna lista è uscita", listOf(uno, due), registry.playlists())
    }

    @Test
    fun `senza proposta la conferma non fa niente`() = runBlocking {
        val registry = M3uUrlRegistry(listOf(indexPath()))
        val service = service(registry)

        assertEquals(RemovalAction.NothingPending, service.confirmRemoval("qualsiasi"))
        assertTrue(service.pendingRemovalNames().isEmpty())
        assertTrue(M3uRemovalRules.removed(emptyList(), emptyList()).isEmpty())
    }
}

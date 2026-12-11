package it.felixvision.tv.data.m3u

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.felixvision.tv.core.Clock
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Storico su disco: file per lista, scrittura solo quando la lettura è
 * accettata, conferma legata al contenuto, riallineamento senza cancellazioni e
 * file corrotto messo da parte invece di essere sovrascritto.
 *
 * I test usano il vero file system di Robolectric: nessun server, nessuna rete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class M3uNoveltyStoreTest {

    private val sourceId = "m3u_ab12cd"
    private val otherSource = "m3u_ff99aa"
    private var now = 1_000_000L

    private fun store(dir: File = tempDir()): M3uNoveltyStore {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clock = Clock { now }
        return M3uNoveltyStore(dir = dir, clock = clock)
    }

    private fun tempDir(): File = File(
        ApplicationProvider.getApplicationContext<Context>().filesDir,
        "novelty-${System.nanoTime()}",
    ).apply { mkdirs() }

    private fun ids(count: Int, prefix: String = "v"): List<String> =
        (0 until count).map { "$prefix$it" }

    @Test
    fun `una lista mai letta non ha storico`() = runTest {
        val store = store()
        assertNull(store.load(sourceId))
    }

    @Test
    fun `la prima lettura completa crea la baseline e non produce novita`() = runTest {
        val store = store()

        val decision = store.applyRead(sourceId, ids(5))

        assertTrue("atteso Seed, trovato $decision", decision is ReadDecision.Seed)
        val state = store.load(sourceId)
        assertNotNull(state)
        assertEquals(5, state!!.entries.size)
        assertTrue(state.entries.all { it.firstSeenAtMillis == now })
    }

    @Test
    fun `una prima lettura corta resta in attesa e non scrive lo storico`() = runTest {
        val store = store()

        val decision = store.applyRead(sourceId, ids(2))

        assertTrue(decision is ReadDecision.ConfirmFirstRead)
        val state = store.load(sourceId)
        assertNotNull(state)
        assertTrue(state!!.awaitingFirstRead)
        assertTrue(state.entries.isEmpty())
        assertEquals(M3uNoveltyNotice.FIRST_READ_CONFIRMATION, store.notice(sourceId))
    }

    @Test
    fun `la conferma di una prima lettura corta crea la baseline`() = runTest {
        val store = store()
        val pending = (store.applyRead(sourceId, ids(2)) as ReadDecision.ConfirmFirstRead).pending

        val decision = store.confirm(sourceId, ids(2), pending.fingerprint)

        assertTrue("atteso Applied, trovato $decision", decision is ConfirmDecision.Applied)
        assertTrue((decision as ConfirmDecision.Applied).noveltyIds.isEmpty())
        assertEquals(2, store.load(sourceId)!!.entries.size)
    }

    @Test
    fun `una voce nuova diventa novita e resta salvata`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(5))
        now += 10_000L

        val decision = store.applyRead(sourceId, ids(6))

        assertEquals(listOf("v5"), M3uNoveltyRules.noveltyIds(decision))
        val entry = store.load(sourceId)!!.entries.single { it.id == "v5" }
        assertEquals(now, entry.firstSeenAtMillis)
    }

    @Test
    fun `una riduzione sospetta chiede conferma e non tocca lo storico`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(10))
        val before = store.load(sourceId)
        now += 10_000L

        val decision = store.applyRead(sourceId, ids(2))

        assertTrue(decision is ReadDecision.ConfirmReduction)
        // Lo stato precedente resta com'è, salvo la proposta in attesa.
        val after = store.load(sourceId)!!
        assertEquals(before!!.entries, after.entries)
        assertEquals(M3uNoveltyNotice.REDUCTION_CONFIRMATION, store.notice(sourceId))
    }

    @Test
    fun `una conferma su un contenuto cambiato non si applica`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(10))
        val pending = (store.applyRead(sourceId, ids(2)) as ReadDecision.ConfirmReduction).pending

        // Nel frattempo la lista è diversa: la conferma esaminata non vale più.
        val decision = store.confirm(sourceId, listOf("v0", "v7"), pending.fingerprint)

        assertTrue("atteso Stale, trovato $decision", decision is ConfirmDecision.Stale)
        assertEquals(10, store.load(sourceId)!!.entries.size)
    }

    @Test
    fun `la conferma valida applica lo stato e registra le voci mai viste`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(10))
        now += 10_000L
        val pending = (store.applyRead(sourceId, listOf("v0", "v1", "nuova")) as ReadDecision.ConfirmReduction).pending

        val decision = store.confirm(sourceId, listOf("v0", "v1", "nuova"), pending.fingerprint)

        assertTrue(decision is ConfirmDecision.Applied)
        assertEquals(listOf("nuova"), (decision as ConfirmDecision.Applied).noveltyIds)
        val state = store.load(sourceId)!!
        assertNull(state.pending)
        assertEquals(11, state.entries.size)
    }

    @Test
    fun `l orologio indietro non scrive e viene segnalato`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(5))
        val before = store.load(sourceId)
        now -= 10_000_000L

        val decision = store.applyRead(sourceId, ids(6))

        assertTrue("atteso ClockBehind, trovato $decision", decision is ReadDecision.ClockBehind)
        assertEquals(before!!.entries, store.load(sourceId)!!.entries)
        assertEquals(M3uNoveltyNotice.CLOCK_BEHIND, store.notice(sourceId))
    }

    @Test
    fun `l anteprima del riallineamento dice quante voci entrerebbero`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(3))
        now -= 10_000_000L

        val preview = store.alignPreview(sourceId, listOf("v0", "v1", "v2", "nuova1", "nuova2"))

        // Con l'ora corretta (indietro) le date salvate risultano nel futuro.
        assertEquals(listOf("nuova1", "nuova2"), preview.unseenIds)
        assertEquals(3, preview.futureDates.size)
    }

    @Test
    fun `il riallineamento non cancella lo storico e non cambia le date precedenti`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(3))
        val before = store.load(sourceId)!!
        now += 50_000L

        val decision = store.alignClock(sourceId, listOf("v0", "v1", "v2", "nuova"))

        assertTrue(decision is ReadDecision.Apply)
        val after = store.load(sourceId)!!
        assertEquals(4, after.entries.size)
        assertEquals(
            before.entries.map { it.firstSeenAtMillis },
            after.entries.filter { it.id != "nuova" }.map { it.firstSeenAtMillis },
        )
        assertEquals(now, after.historyUpdatedAtMillis)
    }

    @Test
    fun `le liste hanno storici separati`() = runTest {
        val store = store()
        store.applyRead(sourceId, ids(4))
        store.applyRead(otherSource, ids(6, prefix = "x"))

        assertEquals(4, store.load(sourceId)!!.entries.size)
        assertEquals(6, store.load(otherSource)!!.entries.size)
        // Un identificativo di una lista non è "noto" per l'altra.
        val decision = store.applyRead(otherSource, ids(4) + ids(6, prefix = "x"))
        assertEquals(4, M3uNoveltyRules.noveltyIds(decision).size)
    }

    @Test
    fun `un file corrotto viene messo da parte e si riparte`() = runTest {
        val dir = tempDir()
        val store = store(dir)
        store.applyRead(sourceId, ids(5))
        val file = store.fileFor(sourceId)
        file.writeText("{ non è json")

        val reloaded = store(dir)
        assertNull(reloaded.load(sourceId))
        val corrupt = File(dir, file.name + ".corrotto")
        assertTrue("il file corrotto deve restare per l'ispezione", corrupt.exists())
    }

    @Test
    fun `il file dello storico non contiene indirizzi`() = runTest {
        val dir = tempDir()
        val store = store(dir)
        store.applyRead(sourceId, listOf("abc123", "def456", "ghi789"))

        val text = store.fileFor(sourceId).readText()

        assertTrue(text.contains("abc123"))
        assertTrue(!text.contains("http"))
    }

    @Test
    fun `un file corrotto viene conservato e si dice che c'e`() = runTest {
        val dir = tempDir()
        val store = store(dir)
        // Storico scritto a mano, illeggibile: non deve essere sovrascritto.
        val file = store.fileFor(sourceId)
        file.writeText("{ non è json")

        val state = store.load(sourceId)

        assertNull(state)
        val copia = store.corruptedCopy(sourceId)
        assertNotNull("la copia va conservata, non cancellata", copia)
        assertEquals("{ non è json", copia!!.readText())
        assertFalse("il file rotto non resta al suo posto", file.exists())
    }

    @Test
    fun `senza file corrotto non c'e nessuna copia da mostrare`() = runTest {
        val store = store()

        assertNull(store.corruptedCopy(sourceId))

        store.applyRead(sourceId, ids(5))

        assertNull(store.corruptedCopy(sourceId))
    }
}

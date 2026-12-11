package it.felixvision.tv.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.felixvision.tv.AppContainer
import it.felixvision.tv.data.m3u.M3uRemovalRules
import it.felixvision.tv.data.m3u.M3uRemovalStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4

/**
 * Il rifiuto di una conferma arriva **alla pagina** con il suo motivo.
 *
 * Il difetto che questo test avrebbe intercettato: la pagina sapeva gestire il
 * motivo, ma `SettingsScreen` passava solo il testo. Il motivo restava `null`,
 * quindi «Riprova» non compariva mai in produzione — mentre i test della pagina,
 * che il motivo lo passavano a mano, erano verdi.
 *
 * Qui si parte dallo stato che il ViewModel produce davvero.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SettingsRemovalRefusalWiringTest {

    private lateinit var server: MockWebServer
    private lateinit var container: AppContainer

    private val index = "http://server.esempio:8099/indice.txt"
    private val uno = "http://server.esempio:8099/lista1.m3u8"
    private val due = "http://server.esempio:8099/lista2.m3u8"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        container = AppContainer(context = context)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Un indice valido con le liste indicate. */
    private fun indexBody(vararg urls: String): String =
        buildString {
            appendLine("#EXTM3U")
            urls.forEach { appendLine(it) }
        }

    private fun newViewModel(): SettingsViewModel = SettingsViewModel(
        container = container,
        server = "http://server.esempio:8080",
        username = "demo",
        password = "demo",
        expiresAtEpochSeconds = null,
        status = "Attivo",
        maxConnections = 2,
        activeConnections = 1,
        onCredentialsReplaced = { _, _, _ -> },
        onSignOut = {},
    )

    @Test
    fun `dopo un rifiuto per rilettura fallita lo stato porta motivo e testo insieme`() =
        runBlocking {
            // Proposta: `due` è nota (copia dell'indice) e l'indice letto non la
            // contiene. Il servizio del container usa le **sue** cartelle, quindi
            // si scrive la copia dove il servizio la legge.
            withContext(Dispatchers.IO) {
                // La proposta si salva a mano: è lo stato che l'utente vede
                // quando ha davanti il riquadro da confermare. Deve essere
                // **verificata** (`unverified = false`, con un'impronta), altrimenti
                // la conferma esce subito come "senza verifica" e non rilegge.
                val prova = M3uRemovalRules.Pending(
                    removed = listOf(due),
                    proposedAtMillis = 1L,
                    fingerprint = M3uRemovalRules.fingerprint(listOf(uno, due)),
                    unverified = false,
                )
                M3uRemovalStore(ApplicationProvider.getApplicationContext<Context>().filesDir)
                    .save(prova)
                container.m3uSourceService.loadPendingRemoval()
            }

            val viewModel = newViewModel()
            val fingerprint = M3uRemovalRules.fingerprint(listOf(uno, due))
            // Rilettura della conferma: il server non risponde.
            server.enqueue(MockResponse().setResponseCode(500))
            viewModel.confirmRemoval(fingerprint)
            // L'azione è sospesa (rete + scritture): si aspetta che lo stato
            // cambi, invece di sperare in una pausa fissa. Le coroutine del
            // ViewModel girano sul main dispatcher di Robolectric.
            val scadenza = System.currentTimeMillis() + 10_000
            while (viewModel.ui.value.removalNotice == null && System.currentTimeMillis() < scadenza) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                TimeUnit.MILLISECONDS.sleep(20)
            }

            val state = viewModel.ui.value
            val refusal = state.removalRefusal
            assertNotNull("lo stato porta il rifiuto, non solo il testo: ${state.removalNotice}", refusal)
            assertEquals(
                "il motivo è quello della rilettura fallita",
                it.felixvision.tv.data.sources.RemovalAction.Stale.Reason.Unreadable,
                refusal!!.reason,
            )
            assertTrue(
                "e il testo mostrato lo accompagna: ${refusal.text}",
                refusal.text.contains("non è stato riletto"),
            )
            // Il testo del rifiuto e quello del motivo sono la stessa cosa: è
            // quello che la pagina mostra sotto la riga del rifiuto.
            assertEquals(refusal.text, state.removalNotice)
        }
}

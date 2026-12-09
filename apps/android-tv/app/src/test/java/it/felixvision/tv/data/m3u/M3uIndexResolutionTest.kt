package it.felixvision.tv.data.m3u

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Quando l'elenco delle liste va risolto **senza aspettare l'orario**: solo se
 * non c'è nessuna lista da mostrare e non si è ancora provato.
 *
 * Senza questa regola, con una copia dell'indice ancora valida e il server
 * irraggiungibile, `prepare` usciva subito e l'app restava senza liste per un
 * tempo indefinito.
 */
class M3uIndexResolutionTest {

    @Test
    fun `senza liste e senza tentativi si risolve adesso`() {
        assertTrue(
            M3uIndexResolution.mustResolveNow(
                hasConfiguredEntries = true,
                attempted = false,
                knownLists = emptyList(),
            ),
        )
    }

    @Test
    fun `con una lista gia disponibile valgono gli orari`() {
        // Lista diretta ripresa dalla copia: all'avvio non si va in rete.
        assertFalse(
            M3uIndexResolution.mustResolveNow(
                hasConfiguredEntries = true,
                attempted = false,
                knownLists = listOf("http://server.esempio/lista.m3u8"),
            ),
        )
    }

    @Test
    fun `dopo un tentativo non si insiste`() {
        // Indice irraggiungibile o vuoto: da qui decide la scadenza, altrimenti
        // ogni controllo periodico tornerebbe in rete.
        assertFalse(
            M3uIndexResolution.mustResolveNow(
                hasConfiguredEntries = true,
                attempted = true,
                knownLists = emptyList(),
            ),
        )
    }

    @Test
    fun `senza voci configurate non c'e niente da risolvere`() {
        assertFalse(
            M3uIndexResolution.mustResolveNow(
                hasConfiguredEntries = false,
                attempted = false,
                knownLists = emptyList(),
            ),
        )
    }
}

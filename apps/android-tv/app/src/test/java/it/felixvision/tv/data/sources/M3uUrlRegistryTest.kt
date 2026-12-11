package it.felixvision.tv.data.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Registro degli indirizzi: quali liste esistono **prima** che l'indice sia
 * risolto.
 *
 * Il registro vive in memoria e a ogni avvio riparte vuoto; `FVP_M3U_URL` però
 * può contenere una lista diretta, che è già la lista e non ha bisogno di
 * nessuna risoluzione. Questi test fissano la regola:
 *
 * - una voce riconosciuta come lista diretta compare subito;
 * - una voce che è un indice **non** compare finché la risoluzione non la
 *   espande: nessuna sorgente `M<n>` fittizia per l'indirizzo dell'indice;
 * - una voce tolta dalla configurazione non riappare, nemmeno se era
 *   riconosciuta prima;
 * - un indice vuoto o una lista scomparsa non fanno tornare le liste di prima.
 */
class M3uUrlRegistryTest {

    private val listaA = "http://server.esempio:8080/lista-a.m3u8"
    private val listaB = "http://server.esempio:8080/lista-b.m3u8"
    private val indice = "http://server.esempio:8080/indice.txt"
    private val altraList = "http://server.esempio:8080/lista-c.m3u8"

    @Test
    fun `la lista diretta riconosciuta compare subito, senza risoluzione`() {
        val registry = M3uUrlRegistry(listOf(listaA))

        registry.markDirect(listOf(listaA))

        assertEquals(listOf(listaA), registry.playlists())
        assertTrue("nessuna lista risolta: non è un indice", registry.resolved().isEmpty())
    }

    @Test
    fun `un indice non risolto non crea sorgenti fittizie`() {
        // La voce è un indice: il registro lo sa (non è una lista diretta) ma
        // non ha ancora le liste che contiene. Prima del ripiego, `playlists()`
        // restituiva l'indirizzo dell'indice e nasceva una riga M<n> per lui.
        val registry = M3uUrlRegistry(listOf(indice))

        assertTrue(registry.playlists().isEmpty())
    }

    @Test
    fun `una voce mai riconosciuta non compare`() {
        val registry = M3uUrlRegistry(listOf(listaA, indice))

        // Nessuna risoluzione, nessun riconoscimento: niente da mostrare.
        assertTrue(registry.playlists().isEmpty())
    }

    @Test
    fun `la voce tolta dalla configurazione non riappare`() {
        val registry = M3uUrlRegistry(listOf(listaA))
        registry.markDirect(listOf(listaA, listaB))

        // `listaB` non è più in `FVP_M3U_URL`: anche se era riconosciuta, non
        // deve produrre una sorgente.
        assertEquals(listOf(listaA), registry.playlists())
    }

    @Test
    fun `l indice risolto vince sulle liste dirette e non le mescola`() {
        val registry = M3uUrlRegistry(listOf(listaA, indice))
        registry.markDirect(listOf(listaA))

        registry.update(listOf(listaB, altraList))

        // La risoluzione è la verità: le liste dell'indice, e basta.
        assertEquals(listOf(listaB, altraList), registry.playlists())
    }

    @Test
    fun `un aggiornamento vuoto non cancella le liste risolte`() {
        // È il contratto di sempre: un errore di rete non svuota l'elenco.
        val registry = M3uUrlRegistry(listOf(indice))
        registry.update(listOf(listaA, listaB))

        registry.update(emptyList())

        assertEquals(listOf(listaA, listaB), registry.playlists())
    }

    @Test
    fun `un indice vuoto che risponde cancella le liste di prima`() {
        // Qui invece la risposta è vera: l'indice non contiene più liste. Le
        // sorgenti escono (le righe restano su disco), non tornano di nascosto.
        val registry = M3uUrlRegistry(listOf(indice))
        registry.update(listOf(listaA, listaB))

        registry.replaceResolved(emptyList())

        assertTrue(registry.playlists().isEmpty())
    }

    @Test
    fun `una lista scomparsa dall indice non torna con il ripiego`() {
        val registry = M3uUrlRegistry(listOf(listaA, indice))
        registry.markDirect(listOf(listaA))
        registry.update(listOf(listaB))

        // La lista non è più nell'indice: `playlists` resta la risoluzione,
        // senza rimettere dentro la vecchia lista diretta.
        assertEquals(listOf(listaB), registry.playlists())
    }
}

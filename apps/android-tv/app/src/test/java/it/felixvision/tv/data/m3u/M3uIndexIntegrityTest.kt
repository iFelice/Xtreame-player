package it.felixvision.tv.data.m3u

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Un indice raggiungibile che rimpicciolisce è sospetto **solo** nei casi in cui
 * il rischio di un troncamento supera quello di una scelta: questo test fissa la
 * soglia, così non si sposta per caso.
 *
 * Serve al difetto segnalato in revisione: una risposta incompleta o malformata
 * non deve mai essere trattata come "indice vuoto per scelta".
 */
class M3uIndexIntegrityTest {

    private fun liste(n: Int): List<String> =
        (1..n).map { "http://server.esempio:8080/lista$it.m3u8" }

    @Test
    fun `zero liste al posto di alcune sono sospette`() {
        assertTrue(M3uIndexIntegrity.shrunk(liste(1), emptyList(), answered = true))
        assertTrue(M3uIndexIntegrity.shrunk(liste(8), emptyList(), answered = true))
    }

    @Test
    fun `senza una risposta non si giudica`() {
        // Rete giù: la copia di prima resta per la regola di sempre.
        assertFalse(M3uIndexIntegrity.shrunk(liste(4), emptyList(), answered = false))
    }

    @Test
    fun `un indice prima vuoto non diventa sospetto quando si popola`() {
        assertFalse(M3uIndexIntegrity.shrunk(emptyList(), emptyList(), answered = true))
        assertFalse(M3uIndexIntegrity.shrunk(emptyList(), liste(3), answered = true))
    }

    @Test
    fun `da due a una lista e una scelta plausibile, non un troncamento`() {
        assertFalse(M3uIndexIntegrity.shrunk(liste(2), liste(1), answered = true))
    }

    @Test
    fun `meno di un terzo con almeno tre liste e sospetto`() {
        assertTrue(M3uIndexIntegrity.shrunk(liste(6), liste(1), answered = true))
        // Da 4 a 1: meno di un terzo, con almeno tre liste prima.
        assertTrue(M3uIndexIntegrity.shrunk(liste(4), liste(1), answered = true))
    }

    @Test
    fun `poco meno di prima non e sospetto`() {
        assertFalse(M3uIndexIntegrity.shrunk(liste(6), liste(5), answered = true))
        // 2 su 6 è meno di un terzo: sospetto. Ne resta 3 su 6.
        assertFalse(M3uIndexIntegrity.shrunk(liste(6), liste(3), answered = true))
    }

    @Test
    fun `alla seconda lettura concorde l elenco corto viene accettato`() {
        assertFalse("prima lettura: resta in dubbio", M3uIndexIntegrity.confirmed(0))
        assertTrue("seconda lettura: conferma", M3uIndexIntegrity.confirmed(1))
        assertTrue(M3uIndexIntegrity.confirmed(5))
    }
}

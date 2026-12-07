package it.felixvision.tv.data.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Indirizzi dell'archivio: **solo https://**, `http://` unicamente per la rete
 * privata, messaggi chiari per tutto il resto.
 *
 * Valori dimostrativi: `https://dav.esempio.test` e `http://192.168.1.50`, come
 * nei documenti del progetto. Nessun indirizzo reale.
 */
class ArchiveAddressTest {

    @Test
    fun `https è sempre ammesso`() {
        val result = ArchiveAddresses.validate("https://dav.esempio.test/dav/")

        assertTrue(result is ArchiveAddressResult.Valid)
        val valid = result as ArchiveAddressResult.Valid
        assertEquals("https://dav.esempio.test/dav", valid.url)
        assertTrue(valid.secure)
        assertFalse(valid.private)
    }

    @Test
    fun `http è ammesso solo su rete privata`() {
        listOf(
            "http://192.168.1.50/dav/",
            "http://10.0.0.10/dav/",
            "http://172.16.4.4/dav/",
            "http://172.31.0.1/dav/",
        ).forEach { address ->
            val result = ArchiveAddresses.validate(address)
            assertTrue("$address dovrebbe essere valido", result is ArchiveAddressResult.Valid)
            assertTrue((result as ArchiveAddressResult.Valid).private)
            assertFalse(result.secure)
        }
    }

    @Test
    fun `http su internet viene rifiutato con un motivo leggibile`() {
        val result = ArchiveAddresses.validate("http://dav.esempio.test/dav/")

        assertTrue(result is ArchiveAddressResult.Rejected)
        assertEquals(ArchiveError.NOT_ALLOWED, (result as ArchiveAddressResult.Rejected).error)
        assertEquals(ArchiveAddresses.PRIVATE_NETWORK_MESSAGE, result.reason)
        // Il messaggio non contiene l'indirizzo digitato.
        assertFalse(result.reason.contains("dav.esempio.test"))
    }

    @Test
    fun `172 fuori dall'intervallo privato non è privato`() {
        assertFalse(ArchiveAddresses.isPrivateHost("172.15.0.1"))
        assertFalse(ArchiveAddresses.isPrivateHost("172.32.0.1"))
        assertFalse(ArchiveAddresses.isPrivateHost("8.8.8.8"))
        assertTrue(ArchiveAddresses.isPrivateHost("172.16.0.1"))
        assertTrue(ArchiveAddresses.isPrivateHost("172.31.255.255"))
    }

    @Test
    fun `un altro schema viene rifiutato`() {
        listOf("ftp://dav.esempio.test", "file:///sdcard/dav", "socket://dav.esempio.test").forEach { address ->
            val result = ArchiveAddresses.validate(address)
            assertTrue("$address dovrebbe essere rifiutato", result is ArchiveAddressResult.Rejected)
        }
    }

    @Test
    fun `un testo senza server viene rifiutato`() {
        listOf("", "   ", "dav.esempio.test", "https://").forEach { address ->
            assertTrue(
                "\"$address\" dovrebbe essere rifiutato",
                ArchiveAddresses.validate(address) is ArchiveAddressResult.Rejected,
            )
        }
    }

    @Test
    fun `l'indirizzo normalizzato non ha barre finali`() {
        assertEquals(
            "https://dav.esempio.test/dav",
            ArchiveAddresses.normalizeOrNull("https://dav.esempio.test/dav///"),
        )
        assertEquals(
            "https://dav.esempio.test",
            ArchiveAddresses.normalizeOrNull("https://dav.esempio.test/"),
        )
    }

    @Test
    fun `origine uguale solo con schema host e porta uguali`() {
        val origin = ArchiveAddresses.originOf("https://dav.esempio.test/dav/")

        assertEquals("https://dav.esempio.test:443", origin)
        assertTrue(ArchiveAddresses.sameOrigin("https://dav.esempio.test/altra/cartella/", origin!!))
        assertFalse(ArchiveAddresses.sameOrigin("https://altro.esempio.test/dav/", origin))
        assertFalse(ArchiveAddresses.sameOrigin("http://dav.esempio.test/dav/", origin))
        assertFalse(ArchiveAddresses.sameOrigin("https://dav.esempio.test:8443/dav/", origin))
    }

    @Test
    fun `l'host non porta con sé utente e percorso`() {
        assertEquals("dav.esempio.test", ArchiveAddresses.hostOf("https://dav.esempio.test/dav/film/"))
        assertNull(ArchiveAddresses.hostOf("non un url"))
    }

    @Test
    fun `localhost e nomi locali sono privati`() {
        assertTrue(ArchiveAddresses.isPrivateHost("localhost"))
        assertTrue(ArchiveAddresses.isPrivateHost("::1"))
        assertTrue(ArchiveAddresses.isPrivateUrl("http://nas.local/dav/"))
        assertTrue(ArchiveAddresses.isPrivateUrl("http://stanza.lan/dav/"))
        assertFalse(ArchiveAddresses.isPrivateUrl("https://dav.esempio.test/dav/"))
    }

    @Test
    fun `gli identificativi non usano la porta predefinita`() {
        assertNotEquals(
            ArchiveAddresses.originOf("https://dav.esempio.test/dav/"),
            ArchiveAddresses.originOf("https://dav.esempio.test:8443/dav/"),
        )
    }
}

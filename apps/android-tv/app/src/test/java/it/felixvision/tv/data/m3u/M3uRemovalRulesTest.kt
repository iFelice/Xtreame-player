package it.felixvision.tv.data.m3u

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regole della rimozione delle liste (C3), senza Android e senza rete.
 *
 * Il punto di partenza è il difetto: un indice troncato o servito per metà non
 * deve togliere sorgenti conosciute. Qui si prova la parte che non dipende dal
 * servizio: cosa è una rimozione, su quale contenuto si calcola l'impronta, e
 * quando una conferma è **superata**.
 */
class M3uRemovalRulesTest {

    private val lista1 = "http://server.esempio:8080/lista1.m3u8"
    private val lista2 = "http://server.esempio:8080/lista2.m3u8?token=abc"
    private val lista3 = "https://server.esempio:8443/lista3.m3u8"

    @Test
    fun `una lista sparita dall'indice diventa una proposta, non un fatto`() {
        val removed = M3uRemovalRules.removed(
            known = listOf(lista1, lista2),
            current = listOf(lista1),
        )
        assertEquals(listOf(lista2), removed)
    }

    @Test
    fun `da due a una non e' automatico`() {
        // Il caso 2 → 1: nessuna soglia, quindi è una proposta come le altre;
        // nessun auto-OK, quindi non sparisce niente finché non si conferma.
        val removed = M3uRemovalRules.removed(listOf(lista1, lista2), listOf(lista1))
        assertEquals(1, removed.size)
        val pending = M3uRemovalRules.Pending(
            removed = removed,
            proposedAtMillis = 1_000L,
            fingerprint = M3uRemovalRules.fingerprint(listOf(lista1)),
        )
        assertTrue("la conferma con l'impronta esaminata si applica", M3uRemovalRules.matches(pending, pending.fingerprint))
        assertFalse("un'altra impronta non si applica", M3uRemovalRules.matches(pending, "impronta-vecchia"))
    }

    @Test
    fun `un indice vuoto propone tutte le liste conosciute ma non le toglie`() {
        val removed = M3uRemovalRules.removed(listOf(lista1, lista2, lista3), emptyList())
        assertEquals(3, removed.size)
        assertTrue(M3uRemovalRules.removed(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `le aggiunte non sono mai una rimozione`() {
        val removed = M3uRemovalRules.removed(listOf(lista1), listOf(lista1, lista2, lista3))
        assertTrue(removed.isEmpty())
    }

    @Test
    fun `il riordino delle righe dell'indice non cambia l'impronta`() {
        val avanti = M3uRemovalRules.fingerprint(listOf(lista1, lista2, lista3))
        val indietro = M3uRemovalRules.fingerprint(listOf(lista3, lista1, lista2))
        assertEquals(avanti, indietro)
    }

    @Test
    fun `un parametro diverso cambia l'impronta`() {
        // L'indirizzo completo conta: la conferma vale per il contenuto esaminato,
        // non per "una lista con lo stesso nome".
        val senzaToken = M3uRemovalRules.fingerprint(listOf("$lista1"))
        val conToken = M3uRemovalRules.fingerprint(listOf("$lista1?token=abc"))
        assertNotEquals(senzaToken, conToken)
    }

    @Test
    fun `cambiare schema o porta cambia l'impronta`() {
        val http = M3uRemovalRules.fingerprint(listOf("http://server.esempio:8080/lista1.m3u8"))
        val https = M3uRemovalRules.fingerprint(listOf("https://server.esempio:8080/lista1.m3u8"))
        val altraPorta = M3uRemovalRules.fingerprint(listOf("http://server.esempio:9090/lista1.m3u8"))
        assertNotEquals(http, https)
        assertNotEquals(http, altraPorta)
    }

    @Test
    fun `l'impronta copre anche le liste rimaste, non solo quelle sparite`() {
        val proposta = M3uRemovalRules.fingerprint(listOf(lista1, lista2))
        val dopoAggiunta = M3uRemovalRules.fingerprint(listOf(lista1, lista2, lista3))
        assertNotEquals(
            "una lista nuova arrivata dopo l'anteprima rende la conferma superata",
            proposta,
            dopoAggiunta,
        )
    }

    @Test
    fun `una conferma su un contenuto diverso e' superata`() {
        val pending = M3uRemovalRules.Pending(
            removed = listOf(lista2),
            proposedAtMillis = 1_000L,
            fingerprint = M3uRemovalRules.fingerprint(listOf(lista1, lista2)),
        )
        assertTrue(
            M3uRemovalRules.isStale(
                pending,
                M3uRemovalRules.fingerprint(listOf(lista1, lista2, lista3)),
            ),
        )
        assertFalse(
            M3uRemovalRules.isStale(
                pending,
                M3uRemovalRules.fingerprint(listOf(lista2, lista1)),
            ),
        )
    }

    @Test
    fun `una proposta vuota non e' ne' scaduta ne' confermabile`() {
        assertFalse(M3uRemovalRules.isStale(null, "qualsiasi"))
        assertFalse(M3uRemovalRules.isStale(M3uRemovalRules.Pending(), "qualsiasi"))
        assertFalse(M3uRemovalRules.matches(null, "qualsiasi"))
        assertFalse(M3uRemovalRules.matches(M3uRemovalRules.Pending(), ""))
    }

    @Test
    fun `le liste in attesa non si confondono con nessun'altra rimozione`() {
        val removed = M3uRemovalRules.removed(
            known = listOf(lista1, lista2, lista3),
            current = listOf(lista1),
        )
        assertEquals("indirizzi completi, ordinati", listOf(lista2, lista3), removed)
    }

    @Test
    fun `la riga del Log non contiene indirizzi`() {
        val message = M3uRemovalRules.logMessage(listOf("lista2", "lista3"))
        assertTrue(message.contains("lista2"))
        assertFalse(message.contains("http"))
        assertFalse(message.contains("token"))
        assertTrue("dice che resta tutto attivo", message.contains("restano attive"))
    }

    @Test
    fun `la riga del Log avverte quando l'indice e' corto`() {
        val normale = M3uRemovalRules.logMessage(listOf("lista2"))
        val sospetto = M3uRemovalRules.logMessage(listOf("lista2"), suspect = true)
        assertNotEquals(normale, sospetto)
        assertTrue(sospetto.contains(M3uRemovalRules.ATTENZIONE))
        assertTrue("l'avviso non è un indirizzo", !sospetto.contains("http"))
    }

    @Test
    fun `una rimozione confermata resta fuori indice finche' non torna`() {
        val confirmed = M3uRemovalRules.addRemoved(emptyList(), listOf(lista2))
        assertTrue(M3uRemovalRules.isConfirmedRemoved(confirmed, lista2))
        assertFalse(M3uRemovalRules.isConfirmedRemoved(confirmed, lista1))

        // Le aggiunte successive non cancellano le conferme precedenti.
        val due = M3uRemovalRules.addRemoved(confirmed, listOf(lista3))
        assertEquals(listOf(lista2, lista3), due)

        // La lista che torna nell'indice rientra (con il suo stato salvato).
        val dopoRitorno = M3uRemovalRules.clearRemoved(due, listOf(lista2))
        assertEquals(listOf(lista3), dopoRitorno)
        assertFalse(M3uRemovalRules.isConfirmedRemoved(dopoRitorno, lista2))
    }

    @Test
    fun `il confronto delle rimozioni confermate e' esatto`() {
        // Un parametro diverso è una lista diversa: non basta il nome del file.
        val confirmed = M3uRemovalRules.addRemoved(emptyList(), listOf("$lista1?token=abc"))
        assertFalse(M3uRemovalRules.isConfirmedRemoved(confirmed, "$lista1?token=xyz"))
        assertTrue(M3uRemovalRules.isConfirmedRemoved(confirmed, "  $lista1?token=abc  "))
    }

    @Test
    fun `una proposta non verificabile non si può confermare`() {
        val pending = M3uRemovalRules.Pending(
            removed = listOf(lista2),
            proposedAtMillis = 1_000L,
            fingerprint = M3uRemovalRules.fingerprint(listOf(lista1, lista2)),
            unverified = true,
        )
        assertFalse(M3uRemovalRules.canConfirm(pending))
        assertTrue(
            "e una conferma, qualunque impronta porti, non si applica",
            !M3uRemovalRules.canConfirm(pending),
        )
        assertTrue(M3uRemovalRules.canConfirm(pending.copy(unverified = false)))
    }

    @Test
    fun `una rete caduta non trasforma una domanda in segnalazione`() {
        // Proposta verificata: resta verificabile anche quando l'indice non
        // risponde, con la stessa impronta e la stessa data.
        val verified = M3uRemovalRules.Pending(
            removed = listOf(lista2),
            proposedAtMillis = 1_000L,
            fingerprint = "impronta-esaminata",
        )
        val afterNetworkError = M3uRemovalRules.keep(
            previous = verified,
            removed = listOf(lista2),
            proposedAtMillis = 5_000L,
            fingerprint = "impronta-dei-dati-noti",
            suspect = false,
            verifiedNow = false,
        )
        assertFalse(afterNetworkError.unverified)
        assertEquals("impronta-esaminata", afterNetworkError.fingerprint)
        assertEquals("la data della verifica non cambia", 1_000L, afterNetworkError.proposedAtMillis)
        assertTrue(M3uRemovalRules.canConfirm(afterNetworkError))
    }

    @Test
    fun `una proposta nata senza lettura pulita resta una segnalazione`() {
        val bornUnverified = M3uRemovalRules.keep(
            previous = null,
            removed = listOf(lista2),
            proposedAtMillis = 2_000L,
            fingerprint = "impronta-dei-dati-noti",
            suspect = false,
            verifiedNow = false,
        )
        assertTrue(bornUnverified.unverified)
        assertFalse(M3uRemovalRules.canConfirm(bornUnverified))
        // Una lettura non pulita che trova la stessa lista non declassa una
        // proposta già verificata (vedi il test qui sopra); una lettura pulita
        // successiva, invece, la rende confermabile.
        val later = M3uRemovalRules.keep(
            previous = bornUnverified,
            removed = listOf(lista2),
            proposedAtMillis = 3_000L,
            fingerprint = "impronta-letta",
            suspect = false,
            verifiedNow = true,
        )
        assertFalse("adesso è una domanda", later.unverified)
        assertEquals("impronta-letta", later.fingerprint)
        assertTrue(M3uRemovalRules.canConfirm(later))
    }

    @Test
    fun `la riga del Log di una segnalazione non promette una conferma`() {
        val message = M3uRemovalRules.unverifiedMessage(listOf("l2"))
        assertTrue(message.contains("l2"))
        assertTrue(message.contains("non è disponibile"))
        assertTrue("dice che restano attive", message.contains("restano attive"))
        assertFalse("niente indirizzi", message.contains("http"))
    }

    @Test
    fun `una prima lettura pulita produce una domanda, non una segnalazione`() {
        // Il caso che la prova sull'emulatore ha reso evidente: senza proposta
        // precedente, una lettura pulita deve nascere confermabile.
        val first = M3uRemovalRules.keep(
            previous = null,
            removed = listOf(lista2),
            proposedAtMillis = 1_000L,
            fingerprint = "impronta-letta",
            suspect = false,
            verifiedNow = true,
        )
        assertFalse(first.unverified)
        assertEquals("impronta-letta", first.fingerprint)
        assertTrue(M3uRemovalRules.canConfirm(first))
        assertTrue(M3uRemovalRules.confirmable(first, "impronta-letta"))
    }

    @Test
    fun `una proposta senza indirizzi e' vuota`() {
        assertTrue(M3uRemovalRules.Pending().isEmpty())
        assertTrue(M3uRemovalRules.Removed().isEmpty())
        assertTrue(M3uRemovalRules.addRemoved(emptyList(), emptyList()).isEmpty())
        assertNull(M3uRemovalRules.Pending().fingerprint.takeIf { it.isNotEmpty() })
    }
}

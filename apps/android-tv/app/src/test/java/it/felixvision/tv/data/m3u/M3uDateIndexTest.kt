package it.felixvision.tv.data.m3u

import it.felixvision.tv.data.catalog.CatalogOrdering
import it.felixvision.tv.data.sources.SourceIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ponte fra storico e catalogo: le due date restano separate, la baseline non
 * riceve date inventate, gli identificativi non cambiano e un indirizzo cambiato
 * non viene associato a una voce che non c'è più.
 *
 * La lista di prova ha solo `server.esempio`; nessuna rete.
 */
class M3uDateIndexTest {

    private val sourceId = "m3u_ab12cd"
    private val nowSeconds = 1_796_000_400L

    private fun entry(
        tvgId: String?,
        title: String = "Film",
        url: String = "https://server.esempio/film.mp4",
        published: Long? = null,
        added: Long? = null,
    ) = M3uEntry(title = title, url = url, tvgId = tvgId, publishedAt = published, addedAt = added)

    private fun scoped(localId: String) = SourceIds.scoped(sourceId, localId)

    /**
     * Storico con le voci indicate come note. Di default sono **baseline** (già
     * presenti alla prima lettura); con [afterBaseline] sono voci comparse dopo,
     * le uniche idonee a Novità.
     */
    private fun state(
        vararg localIds: String,
        seenAtMillis: Long = 1_700_000_000_000L,
        afterBaseline: Boolean = false,
    ) = M3uNoveltyState(
        sourceId = sourceId,
        historyUpdatedAtMillis = seenAtMillis,
        entries = localIds.map {
            M3uNoveltyEntry(
                id = scoped(it),
                firstSeenAtMillis = seenAtMillis,
                lastSeenAtMillis = seenAtMillis,
                baseline = !afterBaseline,
            )
        },
    )

    @Test
    fun `un film pubblicato anni fa e inserito oggi e una novita ordinata per inserimento`() {
        // Pagina vecchia: pubblicata nel 1994, entrata nella lista oggi.
        val vecchio = entry("film-1994", published = 757_382_400L, added = nowSeconds - 60L)
        val nuovo = entry("film-oggi", published = nowSeconds - 3_600L, added = nowSeconds - 60L)
        val entries = listOf(vecchio, nuovo)
        val index = M3uDateIndex(
            sourceId,
            entries,
            state(
                M3uLibrary.stableId(vecchio),
                M3uLibrary.stableId(nuovo),
                seenAtMillis = (nowSeconds - 120L) * 1000L,
                afterBaseline = true,
            ),
            nowSeconds,
        )

        // In categoria ordina la pubblicazione: il film del 1994 è "vecchio".
        assertEquals(757_382_400L, index.categoryDateSeconds(scoped(M3uLibrary.stableId(vecchio))))
        // In Novità ordina l'inserimento: entrambi di oggi, non l'anno del film.
        assertEquals(
            nowSeconds - 60L,
            index.firstInsertionSeconds(scoped(M3uLibrary.stableId(vecchio))),
        )
        assertTrue(index.isNovelty(scoped(M3uLibrary.stableId(vecchio))))
        assertTrue(index.isNovelty(scoped(M3uLibrary.stableId(nuovo))))
    }

    @Test
    fun `le voci della baseline senza date restano senza data`() {
        val vecchio = entry("film-1")
        val index = M3uDateIndex(
            sourceId,
            listOf(vecchio),
            state(M3uLibrary.stableId(vecchio)),
            nowSeconds,
        )

        assertNull(index.categoryDateSeconds(scoped(M3uLibrary.stableId(vecchio))))
        assertNull(index.firstInsertionSeconds(scoped(M3uLibrary.stableId(vecchio))))
        assertFalse(index.isNovelty(scoped(M3uLibrary.stableId(vecchio))))
    }

    @Test
    fun `una voce nuova senza date prende il primo avvistamento locale`() {
        val nuova = entry("film-nuovo")
        val index = M3uDateIndex(sourceId, listOf(nuova), state(), nowSeconds)

        // Lo storico esiste (baseline non vuota o vuota), ma la voce non è nota:
        // senza storico della voce non c'è primo avvistamento, quindi nessuna data.
        assertNull(index.categoryDateSeconds(scoped(M3uLibrary.stableId(nuova))))

        // Con lo storico che contiene la voce, il primo avvistamento è quello
        // registrato al momento in cui è comparsa.
        val withEntry = M3uDateIndex(
            sourceId,
            listOf(nuova),
            state(
                M3uLibrary.stableId(nuova),
                seenAtMillis = (nowSeconds - 100L) * 1000L,
                afterBaseline = true,
            ),
            nowSeconds,
        )
        assertEquals(
            nowSeconds - 100L,
            withEntry.categoryDateSeconds(scoped(M3uLibrary.stableId(nuova))),
        )
    }

    @Test
    fun `la pubblicazione non entra mai nella data di novita`() {
        val vecchioPubblicato = entry("film-vecchio", published = 600_000_000L, added = nowSeconds - 10L)
        val index = M3uDateIndex(sourceId, listOf(vecchioPubblicato), state(), nowSeconds)

        assertEquals(
            nowSeconds - 10L,
            index.firstInsertionSeconds(scoped(M3uLibrary.stableId(vecchioPubblicato))),
        )
    }

    @Test
    fun `un indirizzo media cambiato senza tvg-id crea una voce nuova`() {
        // Nessuna associazione automatica per percorso o titolo: l'identità è
        // l'hash dell'indirizzo e cambia con lui.
        val ieri = entry(null, title = "Stesso titolo", url = "https://cdn1.esempio/film.mp4")
        val oggi = entry(null, title = "Stesso titolo", url = "https://cdn2.esempio/film.mp4?token=1")
        val index = M3uDateIndex(sourceId, listOf(ieri, oggi), state(M3uLibrary.stableId(ieri)), nowSeconds)

        assertFalse(index.isNovelty(scoped(M3uLibrary.stableId(ieri))))
        // La voce nuova è idonea solo se lo storico la conosce già come comparsa
        // dopo la baseline: qui non la conosce, quindi non entra in Novità da
        // sola. Quando la lettura la registra, l'indice successivo la vede.
        val dopoLaLettura = M3uDateIndex(
            sourceId,
            listOf(ieri, oggi),
            state(
                M3uLibrary.stableId(ieri),
                M3uLibrary.stableId(oggi),
                seenAtMillis = (nowSeconds - 60L) * 1000L,
                afterBaseline = true,
            ),
            nowSeconds,
        )
        assertTrue(dopoLaLettura.isNovelty(scoped(M3uLibrary.stableId(oggi))))
    }

    @Test
    fun `con tvg-id lo stesso film resta lo stesso anche se cambia indirizzo`() {
        val prima = entry("film-id", url = "https://cdn1.esempio/a.mp4")
        val dopo = entry("film-id", url = "https://cdn2.esempio/a.mp4")
        val index = M3uDateIndex(sourceId, listOf(dopo), state(M3uLibrary.stableId(prima)), nowSeconds)

        assertFalse("la voce nota non torna nuova", index.isNovelty(scoped(M3uLibrary.stableId(dopo))))
        assertEquals(M3uLibrary.stableId(prima), M3uLibrary.stableId(dopo))
    }

    @Test
    fun `due voci con lo stesso tvg-id hanno identificativi e date distinti`() {
        // Identità ambigua: l'app non le fonde, le distingue con -2 e non
        // associa l'una all'altra.
        val prima = entry("doppione", title = "Prima", published = 1_000L)
        val seconda = entry("doppione", title = "Seconda", published = 2_000L)
        val entries = listOf(prima, seconda)

        val ids = M3uDateIndex.localIds(entries)

        assertEquals(2, ids.distinct().size)
        assertEquals("${M3uLibrary.stableId(prima)}-2", ids[1])
        val index = M3uDateIndex(sourceId, entries, state(), nowSeconds)
        assertEquals(1_000L, index.categoryDateSeconds(scoped(ids[0])))
        assertEquals(2_000L, index.categoryDateSeconds(scoped(ids[1])))
    }

    @Test
    fun `gli identificativi del catalogo non cambiano con o senza date`() {
        val entries = listOf(entry("uno"), entry("due"), entry("uno"))
        val senzaDate = M3uLibrary.buildCatalog(sourceId, entries)
        val index = M3uDateIndex(sourceId, entries, state(), nowSeconds)
        val conDate = M3uLibrary.buildCatalog(sourceId, entries, index)

        assertEquals(
            senzaDate.vodStreams.map { it.streamId },
            conDate.vodStreams.map { it.streamId },
        )
    }

    @Test
    fun `la data di categoria finisce in added come secondi leggibili da CatalogOrdering`() {
        val vecchio = entry("film-1994", published = 757_382_400L, added = nowSeconds)
        val index = M3uDateIndex(sourceId, listOf(vecchio), state(), nowSeconds)

        val catalog = M3uLibrary.buildCatalog(sourceId, listOf(vecchio), index)

        val added = catalog.vodStreams.single().added
        assertEquals("757382400", added)
        assertEquals(757_382_400_000L, CatalogOrdering.parseDateToMillis(added))
    }

    @Test
    fun `senza indice delle date le voci restano senza data`() {
        val catalog = M3uLibrary.buildCatalog(sourceId, listOf(entry("uno", published = 1_000L)))

        assertNull(catalog.vodStreams.single().added)
    }

    @Test
    fun `senza storico nessuna voce e una novita`() {
        val index = M3uDateIndex.withoutHistory(sourceId, listOf(entry("uno", added = nowSeconds)), nowSeconds)

        assertFalse(index.isNovelty(scoped(M3uLibrary.stableId(entry("uno")))))
        // Le date dichiarate restano, perché non dipendono dallo storico.
        assertEquals(nowSeconds, index.categoryDateSeconds(scoped(M3uLibrary.stableId(entry("uno")))))
    }
}

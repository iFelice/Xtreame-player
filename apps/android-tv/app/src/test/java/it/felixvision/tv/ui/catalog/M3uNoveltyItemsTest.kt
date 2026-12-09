package it.felixvision.tv.ui.catalog

import it.felixvision.tv.data.catalog.VodStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Raccolta delle novità M3U: ordine per primo inserimento, filtro dei contenuti
 * protetti **prima** del limite, nessuna quota per lista.
 *
 * Il filtro è simulato con un predicato: la regola vera resta quella di
 * `ProtectedFilter`, che questi test non duplicano.
 */
class M3uNoveltyItemsTest {

    private fun stream(id: String, name: String = id) = VodStream(name = name, streamId = id)

    private fun candidate(
        id: String,
        firstInsertion: Long,
        name: String = id,
        sourceId: String = "m3u_ab12cd",
    ) = M3uNoveltyCandidate(
        stream = stream(id, name),
        sourceId = sourceId,
        firstInsertionSeconds = firstInsertion,
    )

    @Test
    fun `ordina per primo inserimento dal piu recente`() {
        val selection = M3uNoveltyItems.select(
            candidates = listOf(candidate("a", 1_000L), candidate("b", 3_000L), candidate("c", 2_000L)),
            limit = NOVITA_CATEGORY_RECENT_LIMIT,
            visible = { true },
        )

        assertEquals(listOf("b", "c", "a"), selection.items.map { it.stream.streamId })
    }

    @Test
    fun `a parita di data ordina per titolo e poi per identificativo`() {
        val selection = M3uNoveltyItems.select(
            candidates = listOf(
                candidate("z", 1_000L, name = "Zeta"),
                candidate("a", 1_000L, name = "Alfa"),
                candidate("m", 1_000L, name = "Alfa"),
            ),
            limit = 10,
            visible = { true },
        )

        // "Alfa" prima di "Zeta"; fra i due "Alfa" decide l'identificativo.
        assertEquals(listOf("a", "m", "z"), selection.items.map { it.stream.streamId })
    }

    @Test
    fun `i contenuti protetti non occupano posti visibili`() {
        // Primo per data ma nascosto: se il filtro arrivasse dopo il limite, il
        // risultato sarebbe vuoto invece di mostrare il visibile.
        val hidden = candidate("nascosto", 9_000L)
        val selection = M3uNoveltyItems.select(
            candidates = listOf(hidden, candidate("visibile", 1_000L)),
            limit = 1,
            visible = { it.streamId != "nascosto" },
        )

        assertEquals(listOf("visibile"), selection.items.map { it.stream.streamId })
        assertEquals(1, selection.eligible)
    }

    @Test
    fun `il limite e totale e senza quota per lista`() {
        val selection = M3uNoveltyItems.select(
            candidates = listOf(
                candidate("a1", 5_000L, sourceId = "m3u_aaa"),
                candidate("a2", 4_000L, sourceId = "m3u_aaa"),
                candidate("b1", 3_000L, sourceId = "m3u_bbb"),
            ),
            limit = 2,
            visible = { true },
        )

        assertEquals(listOf("a1", "a2"), selection.items.map { it.stream.streamId })
        assertEquals(3, selection.eligible)
    }

    @Test
    fun `i limiti della Home e di Film restano quelli esistenti`() {
        val many = (0 until 200).map { candidate("v$it", 1_000L + it) }

        val film = M3uNoveltyItems.select(many, NOVITA_CATEGORY_RECENT_LIMIT, { true })
        val home = M3uNoveltyItems.select(many, NOVITA_HOME_ROW_LIMIT, { true })

        assertEquals(120, film.items.size)
        assertEquals(60, home.items.size)
        assertEquals(200, film.eligible)
    }

    @Test
    fun `senza candidati non c e nessuna novita`() {
        val selection = M3uNoveltyItems.select(emptyList(), NOVITA_CATEGORY_RECENT_LIMIT, { true })

        assertTrue(selection.items.isEmpty())
        assertEquals(0, selection.eligible)
    }

    @Test
    fun `il filtro vale anche quando nasconde tutto`() {
        val selection = M3uNoveltyItems.select(
            candidates = listOf(candidate("a", 1_000L)),
            limit = 10,
            visible = { false },
        )

        assertTrue(selection.items.isEmpty())
        assertEquals(0, selection.eligible)
    }

    @Test
    fun `le novita di piu liste restano distinguibili`() {
        val selection = M3uNoveltyItems.select(
            candidates = listOf(
                candidate("a", 2_000L, sourceId = "m3u_aaa"),
                candidate("b", 1_000L, sourceId = "m3u_bbb"),
            ),
            limit = 10,
            visible = { true },
        )

        assertEquals(listOf("m3u_aaa", "m3u_bbb"), selection.items.map { it.sourceId })
    }
}

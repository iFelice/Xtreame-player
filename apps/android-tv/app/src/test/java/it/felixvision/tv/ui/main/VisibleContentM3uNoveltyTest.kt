package it.felixvision.tv.ui.main

import it.felixvision.tv.data.catalog.Catalog
import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.m3u.M3uDateNovelty
import it.felixvision.tv.data.protection.HiddenItem
import it.felixvision.tv.data.protection.ProtectedContentData
import it.felixvision.tv.data.protection.ProtectedKind
import it.felixvision.tv.ui.catalog.NOVITA_HOME_M3U_LIMIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Novità delle liste M3U viste dalla schermata principale.
 *
 * Tre regole, tutte deliberatamente non ovvie:
 *
 * 1. il filtro dei contenuti protetti viene **prima** del taglio: una voce
 *    nascosta non consuma un posto visibile;
 * 2. l'ordine è il primo inserimento ricevuto dal catalogo, non viene
 *    ricalcolato qui (e non è mai la data di pubblicazione);
 * 3. le due viste hanno tetti diversi: 60 in Home, 120 in Film.
 */
class VisibleContentM3uNoveltyTest {

    private val sourceId = "m3u_1a2b"

    private fun stream(id: String, name: String = id) = VodStream(
        name = name,
        streamId = "$sourceId:$id",
        categoryId = "m3u_all:m3u_cat_0",
    )

    private fun novelty(stream: VodStream, firstInsertion: Long, ordinal: Int = 0) =
        M3uDateNovelty(
            stream = stream,
            sourceId = sourceId,
            firstInsertionSeconds = firstInsertion,
            ordinal = ordinal,
        )

    private fun hidden(id: String): ProtectedContentData = ProtectedContentData(
        hiddenItems = listOf(HiddenItem(ProtectedKind.VOD.storageKey, "$sourceId:$id", "m3u_all:m3u_cat_0", id)),
    )

    private fun visible(
        candidates: List<M3uDateNovelty>,
        data: ProtectedContentData? = null,
        unlocked: Boolean = false,
    ) = visibleContent(
        catalog = Catalog(),
        recentFilms = emptyList(),
        recentSeries = emptyList(),
        favorites = emptyList(),
        continueEntries = emptyList(),
        myChannels = emptyList(),
        data = data ?: ProtectedContentData(),
        unlocked = unlocked,
        m3uNovelties = candidates,
    )

    @Test
    fun `le novita nascoste non occupano posti nel taglio della Home`() {
        // 70 novità: le prime 10 sono nascoste. Se il filtro arrivasse dopo il
        // taglio, la Home mostrerebbe 50 voci invece di 60.
        val candidates = (1..70).map { i ->
            novelty(stream("s$i"), firstInsertion = 10_000L - i)
        }
        val data = ProtectedContentData(
            hiddenItems = (1..10).map { i ->
                HiddenItem(ProtectedKind.VOD.storageKey, "$sourceId:s$i", "m3u_all:m3u_cat_0", "s$i")
            },
        )

        val all = visible(candidates)
        assertEquals(70, all.m3uNovelties.size)

        val filtered = visible(candidates, data)
        val film = m3uFilmNovelties(filtered.m3uNovelties)
        // 70 candidate, 10 nascoste: restano 60, sotto il tetto di 120 di Film.
        assertEquals(60, film.size)
        assertEquals("s11", film.first().streamId.substringAfter(":"))
    }

    @Test
    fun `il taglio della Home e 60 voci visibili, sempre dopo il filtro`() {
        val candidates = (1..(NOVITA_HOME_M3U_LIMIT + 20)).map { i ->
            novelty(stream("s$i"), firstInsertion = 100_000L - i)
        }

        val filtered = visible(candidates, hidden("s1"))
        val home = m3uHomeNovelties(filtered.m3uNovelties)

        assertEquals(NOVITA_HOME_M3U_LIMIT, home.size)
        assertTrue(home.none { it.streamId == "$sourceId:s1" })
        // La voce nascosta è sparita dai dati, non solo dalla vista: il taglio
        // non ha dovuto "sprecare" un posto per lei.
        assertEquals(NOVITA_HOME_M3U_LIMIT + 20 - 1, filtered.m3uNovelties.size)
    }

    @Test
    fun `l ordine ricevuto resta quello del primo inserimento`() {
        val vecchio = stream("aaaa", name = "Vecchio")
        val nuovo = stream("bbbb", name = "Nuovo")
        // Il primo inserimento (secondi) decide: il più recente sta davanti,
        // anche se il titolo verrebbe dopo in ordine alfabetico.
        val verified = visible(listOf(novelty(nuovo, 2_000L), novelty(vecchio, 1_000L)))

        val film = m3uFilmNovelties(verified.m3uNovelties)
        assertEquals(listOf(nuovo.streamId, vecchio.streamId), film.map { it.streamId })
    }

    @Test
    fun `sessione bloccata e archivio non letto non mostrano novita`() {
        val candidates = listOf(novelty(stream("a"), 1_000L))

        val locked = visibleContent(
            catalog = Catalog(),
            recentFilms = emptyList(),
            recentSeries = emptyList(),
            favorites = emptyList(),
            continueEntries = emptyList(),
            myChannels = emptyList(),
            data = null,
            unlocked = false,
            m3uNovelties = candidates,
        )

        assertTrue(locked.pending)
        assertTrue(locked.m3uNovelties.isEmpty())
    }

    @Test
    fun `senza nulla di nascosto le novita sono le stesse istanze`() {
        val candidates = listOf(novelty(stream("a"), 1_000L))

        val verified = visibleContent(
            catalog = Catalog(),
            recentFilms = emptyList(),
            recentSeries = emptyList(),
            favorites = emptyList(),
            continueEntries = emptyList(),
            myChannels = emptyList(),
            data = ProtectedContentData(),
            unlocked = false,
            m3uNovelties = candidates,
        )

        assertSame(candidates, verified.m3uNovelties)
    }
}

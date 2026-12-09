package it.felixvision.tv.data.m3u

import it.felixvision.tv.data.catalog.VodStream
import it.felixvision.tv.data.sources.SourceIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ordinamento delle categorie M3U e novità delle liste, con lo storico vero:
 * baseline senza date inventate, ordine del file ancora scegliibile, novità
 * ordinate per primo inserimento e mai per pubblicazione, due liste che non si
 * contaminano.
 *
 * Nessuna rete: liste costruite a mano, orologio fisso.
 */
class M3uDateIndexSetTest {

    private val nowSeconds = 1_796_000_400L
    private val sourceA = "m3u_aaaaaa"
    private val sourceB = "m3u_bbbbbb"

    private fun entry(
        tvgId: String?,
        title: String = tvgId.orEmpty(),
        published: Long? = null,
        added: Long? = null,
    ) = M3uEntry(
        title = title,
        url = "https://server.esempio/$title.mp4",
        tvgId = tvgId,
        publishedAt = published,
        addedAt = added,
    )

    private fun scoped(sourceId: String, localId: String) = SourceIds.scoped(sourceId, localId)

    /** Storico: le voci sono della baseline oppure comparse dopo. */
    private fun state(
        sourceId: String,
        vararg localIds: String,
        seenAtMillis: Long = 1_700_000_000_000L,
        afterBaseline: Boolean = false,
    ) = M3uNoveltyState(
        sourceId = sourceId,
        historyUpdatedAtMillis = seenAtMillis,
        entries = localIds.map {
            M3uNoveltyEntry(
                id = scoped(sourceId, it),
                firstSeenAtMillis = seenAtMillis,
                lastSeenAtMillis = seenAtMillis,
                baseline = !afterBaseline,
            )
        },
    )

    private fun index(
        sourceId: String,
        entries: List<M3uEntry>,
        state: M3uNoveltyState?,
    ) = M3uDateIndex(sourceId = sourceId, entries = entries, state = state, nowSeconds = nowSeconds)

    private fun stream(sourceId: String, localId: String, name: String = localId) = VodStream(
        name = name,
        streamId = scoped(sourceId, localId),
        categoryId = SourceIds.scoped("m3u_all", "m3u_cat_0"),
    )

    @Test
    fun `in categoria ordina la pubblicazione e la voce senza data resta in fondo`() {
        val pubblicato = entry("pubblicato", published = 1_600_000_000L)
        val senzaData = entry("senza-data")
        val entries = listOf(senzaData, pubblicato)
        val dates = M3uDateIndexSet.of(
            mapOf(
                sourceA to index(
                    sourceA,
                    entries,
                    state(sourceA, M3uLibrary.stableId(pubblicato), M3uLibrary.stableId(senzaData)),
                ),
            ),
        )

        val films = listOf(
            stream(sourceA, M3uLibrary.stableId(senzaData), name = "Senza data"),
            stream(sourceA, M3uLibrary.stableId(pubblicato), name = "Pubblicato"),
        )
        val ordinati = sortedM3uFilms(films, M3uCategoryOrder.ADDED, dates) { a, b -> a.compareTo(b) }

        // La voce con data viene prima; quella della baseline senza date non
        // riceve una data inventata e resta in fondo.
        assertEquals("Pubblicato", ordinati.first().name)
        assertNull(dates.categoryDateSeconds(ordinati.last().streamId))
    }

    @Test
    fun `l ordine del file resta scegliibile e non usa le date`() {
        val vecchio = entry("vecchio", published = 1_500_000_000L)
        val nuovo = entry("nuovo", published = 1_700_000_000L)
        val entries = listOf(vecchio, nuovo)
        val dates = M3uDateIndexSet.of(
            mapOf(sourceA to index(sourceA, entries, state(sourceA, *(entries.map { M3uLibrary.stableId(it) }.toTypedArray())))),
        )
        val films = listOf(
            stream(sourceA, M3uLibrary.stableId(vecchio), name = "Vecchio"),
            stream(sourceA, M3uLibrary.stableId(nuovo), name = "Nuovo"),
        )

        val file = sortedM3uFilms(films, M3uCategoryOrder.FILE, dates) { a, b -> a.compareTo(b) }
        val date = sortedM3uFilms(films, M3uCategoryOrder.ADDED, dates) { a, b -> a.compareTo(b) }

        assertEquals(listOf("Vecchio", "Nuovo"), file.map { it.name })
        assertEquals(listOf("Nuovo", "Vecchio"), date.map { it.name })
    }

    @Test
    fun `il primo inserimento dichiarato vince sulla pubblicazione in Novita`() {
        val vecchioFilm = entry("vecchio-film", published = 757_382_400L, added = nowSeconds - 60L)
        val nuovoFilm = entry("nuovo-film", published = nowSeconds - 3_600L, added = nowSeconds - 3_600L)
        val entries = listOf(vecchioFilm, nuovoFilm)
        val ids = entries.map { M3uLibrary.stableId(it) }
        val dates = M3uDateIndexSet.of(
            mapOf(
                sourceA to index(
                    sourceA,
                    entries,
                    state(sourceA, *ids.toTypedArray(), seenAtMillis = (nowSeconds - 7_200L) * 1000L, afterBaseline = true),
                ),
            ),
        )

        val films = listOf(
            stream(sourceA, ids[0], name = "Vecchio film"),
            stream(sourceA, ids[1], name = "Nuovo film"),
        )
        val novita = M3uFilmNovelties.candidates(films, dates)
            .sortedByDescending { it.firstInsertionSeconds }

        assertEquals(2, novita.size)
        // Il film pubblicato nel 1994 è la novità più recente: conta l'inserimento.
        assertEquals("Vecchio film", novita.first().stream.name)
    }

    @Test
    fun `le voci della baseline non sono novita nemmeno con una data dichiarata`() {
        val vecchio = entry("vecchio", published = 1_600_000_000L, added = nowSeconds - 60L)
        val dates = M3uDateIndexSet.of(
            mapOf(sourceA to index(sourceA, listOf(vecchio), state(sourceA, M3uLibrary.stableId(vecchio)))),
        )

        val films = listOf(stream(sourceA, M3uLibrary.stableId(vecchio)))
        assertFalse(dates.isNovelty(films.first().streamId))
        assertTrue(M3uFilmNovelties.candidates(films, dates).isEmpty())
    }

    @Test
    fun `due liste non si contaminano e una voce nota da una non e nuova nell altra`() {
        val filmA = entry("film-a")
        val filmB = entry("film-b")
        // Lista A: film A comparso dopo la baseline. Lista B: film B in baseline.
        val set = M3uDateIndexSet.of(
            mapOf(
                sourceA to index(
                    sourceA,
                    listOf(filmA),
                    state(sourceA, M3uLibrary.stableId(filmA), seenAtMillis = (nowSeconds - 600L) * 1000L, afterBaseline = true),
                ),
                sourceB to index(
                    sourceB,
                    listOf(filmB),
                    state(sourceB, M3uLibrary.stableId(filmB)),
                ),
            ),
        )

        val a = stream(sourceA, M3uLibrary.stableId(filmA))
        val b = stream(sourceB, M3uLibrary.stableId(filmB))
        assertTrue(set.isNovelty(a.streamId))
        assertFalse(set.isNovelty(b.streamId))
        // Ognuno legge solo il proprio storico: la lista B non ha date per il film A.
        assertNull(set.indexOf(sourceB)!!.categoryDateSeconds(a.streamId))
    }

    @Test
    fun `una lista senza storico non produce novita`() {
        val film = entry("film")
        val set = M3uDateIndexSet.of(mapOf(sourceA to index(sourceA, listOf(film), null)))

        assertTrue(M3uFilmNovelties.candidates(listOf(stream(sourceA, M3uLibrary.stableId(film))), set).isEmpty())
        assertEquals(M3uDateIndexSet.EMPTY, M3uDateIndexSet.of(emptyMap()))
    }

    @Test
    fun `una conferma in sospeso non produce novita e non cambia le date`() {
        val film = entry("film", published = 1_600_000_000L)
        val ids = listOf(M3uLibrary.stableId(film))
        val baseline = state(sourceA, *ids.toTypedArray())
        // Lettura sospesa: lo storico non l'ha applicata, quindi le voci restano
        // la baseline di prima. Nessuna entra in Novità.
        val pending = baseline.copy(
            pending = PendingRead(
                readAtMillis = (nowSeconds - 60L) * 1000L,
                total = 1,
                known = 1,
                unseen = 0,
                fingerprint = "impronta",
            ),
        )
        val dates = M3uDateIndexSet.of(mapOf(sourceA to index(sourceA, listOf(film), pending)))
        val filmStream = stream(sourceA, ids.first())

        assertFalse(dates.isNovelty(filmStream.streamId))
        assertTrue(M3uFilmNovelties.candidates(listOf(filmStream), dates).isEmpty())
        // La data dichiarata resta quella della lista: la conferma non la tocca.
        assertEquals(1_600_000_000L, dates.categoryDateSeconds(filmStream.streamId))
    }

    @Test
    fun `dopo un riavvio lo stesso storico da lo stesso ordine e le stesse novita`() {
        val vecchio = entry("vecchio", published = 1_500_000_000L)
        val nuovo = entry("nuovo", published = 1_700_000_000L)
        val entries = listOf(vecchio, nuovo)
        val ids = entries.map { M3uLibrary.stableId(it) }
        val state = state(
            sourceA,
            *ids.toTypedArray(),
            seenAtMillis = (nowSeconds - 600L) * 1000L,
            afterBaseline = true,
        )
        val films = listOf(
            stream(sourceA, ids[0], name = "Vecchio"),
            stream(sourceA, ids[1], name = "Nuovo"),
        )

        // Due indici costruiti dallo stesso stato: è quello che succede quando
        // l'app riparte e rilegge lo storico da disco.
        fun run(): Pair<List<String>, List<String>> {
            val dates = M3uDateIndexSet.of(mapOf(sourceA to index(sourceA, entries, state)))
            val ordinati = sortedM3uFilms(films, M3uCategoryOrder.ADDED, dates) { a, b -> a.compareTo(b) }
            val novita = M3uFilmNovelties.candidates(films, dates).map { it.stream.streamId }
            return ordinati.map { it.streamId } to novita
        }

        assertEquals(run(), run())
        assertEquals(listOf(films[1].streamId, films[0].streamId), run().first)
    }

    @Test
    fun `una lista aggiunta oggi non rende nuovi i film che conosce come baseline`() {
        // La lista B è stata aggiunta oggi e la sua prima lettura è la baseline:
        // il suo catalogo intero non deve entrare in Novità, e non deve
        // ringiovanire le date della lista A.
        val film = entry("film-comune")
        val set = M3uDateIndexSet.of(
            mapOf(
                sourceA to index(
                    sourceA,
                    listOf(film),
                    state(sourceA, M3uLibrary.stableId(film), seenAtMillis = (nowSeconds - 86_400L) * 1000L, afterBaseline = true),
                ),
                sourceB to index(
                    sourceB,
                    listOf(film),
                    state(sourceB, M3uLibrary.stableId(film), seenAtMillis = nowSeconds * 1000L),
                ),
            ),
        )

        val inB = stream(sourceB, M3uLibrary.stableId(film))
        assertFalse("in B è baseline: non è nuova", set.isNovelty(inB.streamId))
        // Ogni voce è spiegata dalla sua lista: B non le dà un primo
        // inserimento perché non l'ha mai vista comparire, e non si prende
        // quello della lista A che la conosceva da ieri.
        assertNull(set.firstInsertionSeconds(inB.streamId))
        assertEquals(
            nowSeconds - 86_400L,
            set.firstInsertionSeconds(stream(sourceA, M3uLibrary.stableId(film)).streamId),
        )
    }
}

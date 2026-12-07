package it.felixvision.tv.data.images

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Registro degli header delle copertine: cosa arriva a un indirizzo, cosa non
 * arriva a nessuno e come si sostituiscono gli header di una lista.
 *
 * Nessun indirizzo reale: solo `https://cdn.esempio/…`.
 */
class ImageHeadersTest {

    private val coverA = "https://cdn.esempio/a.jpg"
    private val coverB = "https://cdn.esempio/b.jpg"

    @Before
    fun setUp() = ImageHeaders.clear()

    @After
    fun tearDown() = ImageHeaders.clear()

    @Test
    fun `senza registrazioni nessun indirizzo ha header`() {
        assertTrue(ImageHeaders.isEmpty())
        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverA))
    }

    @Test
    fun `gli header valgono solo per l'indirizzo registrato`() {
        ImageHeaders.register("s1", mapOf(coverA to mapOf("Referer" to "https://www.sito.esempio/")))

        assertEquals(
            mapOf("Referer" to "https://www.sito.esempio/"),
            ImageHeaders.headersFor(coverA),
        )
        // Un'altra copertina della stessa lista resta senza header: è la
        // differenza che protegge le liste che funzionano già.
        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverB))
    }

    @Test
    fun `l'indirizzo si riconosce anche scritto in forma diversa`() {
        ImageHeaders.register("s1", mapOf("https://cdn.esempio" to mapOf("Referer" to "https://a/")))

        // `https://cdn.esempio` e `https://cdn.esempio/` sono lo stesso host:
        // Coil chiede la forma normalizzata, la lista può scriverla come vuole.
        assertEquals(
            mapOf("Referer" to "https://a/"),
            ImageHeaders.headersFor("https://cdn.esempio/"),
        )
        assertEquals(
            mapOf("Referer" to "https://a/"),
            ImageHeaders.headersFor("  https://cdn.esempio  "),
        )
    }

    @Test
    fun `una lista sostituisce in blocco i propri header`() {
        ImageHeaders.register("s1", mapOf(coverA to mapOf("Referer" to "https://prima/")))
        ImageHeaders.register("s1", mapOf(coverB to mapOf("Referer" to "https://dopo/")))

        // L'aggiornamento della lista toglie gli header vecchi, non li somma.
        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverA))
        assertEquals(mapOf("Referer" to "https://dopo/"), ImageHeaders.headersFor(coverB))
        assertEquals(1, ImageHeaders.size())
    }

    @Test
    fun `liste diverse convivono e non si cancellano`() {
        ImageHeaders.register("s1", mapOf(coverA to mapOf("Referer" to "https://uno/")))
        ImageHeaders.register("s2", mapOf(coverB to mapOf("Referer" to "https://due/")))

        assertEquals(mapOf("Referer" to "https://uno/"), ImageHeaders.headersFor(coverA))
        assertEquals(mapOf("Referer" to "https://due/"), ImageHeaders.headersFor(coverB))
        assertEquals(2, ImageHeaders.size())
    }

    @Test
    fun `una lista che non dichiara più niente si toglie dal registro`() {
        ImageHeaders.register("s1", mapOf(coverA to mapOf("Referer" to "https://uno/")))
        ImageHeaders.register("s1", emptyMap())

        assertTrue(ImageHeaders.isEmpty())
        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverA))
    }

    @Test
    fun `togliere una lista non tocca le altre`() {
        ImageHeaders.register("s1", mapOf(coverA to mapOf("Referer" to "https://uno/")))
        ImageHeaders.register("s2", mapOf(coverB to mapOf("Referer" to "https://due/")))

        ImageHeaders.unregister("s1")

        assertEquals(emptyMap<String, String>(), ImageHeaders.headersFor(coverA))
        assertEquals(mapOf("Referer" to "https://due/"), ImageHeaders.headersFor(coverB))
    }

    @Test
    fun `le voci vuote si scartano`() {
        ImageHeaders.register(
            "s1",
            mapOf(
                coverA to mapOf("Referer" to "   ", "User-Agent" to ""),
                "   " to mapOf("Referer" to "https://uno/"),
            ),
        )

        assertTrue(ImageHeaders.isEmpty())
    }

    @Test
    fun `indirizzi non http restano se stessi`() {
        // Un `tvg-logo` non http non passa comunque dal client delle immagini;
        // qui interessa solo che la chiave non si perda per strada.
        assertEquals("file:///tmp/a.jpg", ImageHeaders.canonical("file:///tmp/a.jpg"))
        assertEquals("", ImageHeaders.canonical("   "))
    }
}

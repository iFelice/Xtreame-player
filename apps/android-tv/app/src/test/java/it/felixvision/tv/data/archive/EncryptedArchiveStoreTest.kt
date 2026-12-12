package it.felixvision.tv.data.archive

import it.felixvision.tv.data.store.CredentialCipher
import it.felixvision.tv.data.store.CredentialDecryptionException
import it.felixvision.tv.data.store.SecurePreferences
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Archivi su disco: cifrati come le credenziali Xtream, mai in chiaro, al
 * massimo tre, interruttore "Mostra" e archivio in uso.
 *
 * Il cifrario è finto (XOR con chiave fissa): qui si prova che **tutto** il
 * contenuto passa dal cifrario e che la password non compare mai in chiaro nel
 * dato salvato. Nessuna credenziale vera: utente e password sono `demo`.
 */
class EncryptedArchiveStoreTest {

    private class InMemoryPreferences : SecurePreferences {
        val values = mutableMapOf<String, String>()
        override suspend fun read(key: String): String? = values[key]
        override suspend fun write(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    private class FakeCipher(private val breakDecryption: Boolean = false) : CredentialCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            ByteArray(plaintext.size) { index -> (plaintext[index].toInt() xor KEY).toByte() }

        override fun decrypt(blob: ByteArray): ByteArray {
            if (breakDecryption) {
                throw CredentialDecryptionException("Chiave del Keystore non più disponibile")
            }
            return ByteArray(blob.size) { index -> (blob[index].toInt() xor KEY).toByte() }
        }

        private companion object {
            const val KEY = 0x5A
        }
    }

    private class InMemorySettings : ArchiveSettings {
        override var gridView = false
        var lastUsed: String? = null
        var seconds: Int = ArchiveSlideshow.DEFAULT_SECONDS
        override suspend fun lastUsed(): String? = lastUsed
        override suspend fun setLastUsed(id: String) {
            lastUsed = id
        }
        override suspend fun slideshowSeconds(): Int = seconds
        override suspend fun setSlideshowSeconds(seconds: Int) {
            this.seconds = ArchiveSlideshow.normalize(seconds)
        }
    }

    private fun archive(id: String, enabled: Boolean = true) = Archive(
        id = id,
        name = "NAS di casa",
        url = "https://dav.esempio.test/dav",
        username = "demo",
        password = "demo-password",
        enabled = enabled,
    )

    private fun store(
        preferences: InMemoryPreferences = InMemoryPreferences(),
        cipher: CredentialCipher = FakeCipher(),
    ) = EncryptedArchiveStore(
        preferences = preferences,
        cipher = cipher,
    )

    @Test
    fun `l'archivio salvato si rilegge con le sue credenziali`() = runTest {
        val subject = store()

        subject.add(archive("arc1"))

        val loaded = subject.load()
        assertEquals(1, loaded.size)
        assertEquals("demo", loaded.single().username)
        assertEquals("demo-password", loaded.single().password)
        assertEquals("https://dav.esempio.test/dav", loaded.single().url)
    }

    @Test
    fun `su disco non c'è niente in chiaro`() = runTest {
        val preferences = InMemoryPreferences()
        val subject = store(preferences)

        subject.add(archive("arc1"))

        val stored = preferences.values.getValue(EncryptedArchiveStore.KEY_ARCHIVES)
        // Il valore è Base64 di un blob cifrato: né la password né l'utente né
        // l'indirizzo compaiono.
        assertFalse(stored.contains("demo-password"))
        assertFalse(stored.contains("dav.esempio.test"))
        assertTrue(runCatching { Base64.getDecoder().decode(stored) }.isSuccess)
    }

    @Test
    fun `al massimo tre archivi e il quarto non entra`() = runTest {
        val subject = store()

        assertTrue(subject.add(archive("arc1")) != null)
        assertTrue(subject.add(archive("arc2")) != null)
        assertTrue(subject.add(archive("arc3")) != null)
        assertNull(subject.add(archive("arc4")))
        assertEquals(3, subject.load().size)
        assertFalse(Archives.canAdd(subject.load()))
    }

    @Test
    fun `l'interruttore Mostra toglie l'archivio dall'elenco abilitato`() = runTest {
        val subject = store()
        subject.add(archive("arc1"))
        subject.add(archive("arc2"))

        subject.setEnabled("arc1", false)

        val all = subject.load()
        assertEquals(2, all.size)
        assertEquals(listOf("arc2"), Archives.enabled(all).map { it.id })
        // I dati della riga spenta restano: riaccendendola torna tutto.
        assertFalse(all.first { it.id == "arc1" }.enabled)
    }

    @Test
    fun `la revisione cresce a ogni modifica`() = runTest {
        val subject = store()
        val before = subject.revision.value

        subject.add(archive("arc1"))
        val afterAdd = subject.revision.value
        subject.setEnabled("arc1", false)
        val afterToggle = subject.revision.value

        assertTrue(afterAdd > before)
        assertTrue(afterToggle > afterAdd)
    }

    @Test
    fun `rimuovere un archivio lo toglie del tutto`() = runTest {
        val subject = store()
        subject.add(archive("arc1"))
        subject.add(archive("arc2"))

        subject.remove("arc1")

        assertEquals(listOf("arc2"), subject.load().map { it.id })
    }

    @Test
    fun `un blob illeggibile non fa crash e riparte vuoto`() = runTest {
        val preferences = InMemoryPreferences()
        val broken = store(preferences, FakeCipher(breakDecryption = true))

        assertTrue(broken.load().isEmpty())
        assertNull(preferences.values[EncryptedArchiveStore.KEY_ARCHIVES])
    }

    @Test
    fun `l'archivio in uso è l'ultimo aperto se è ancora abilitato`() = runTest {
        val subject = store()
        val settings = InMemorySettings()
        subject.add(archive("arc1", enabled = true))
        subject.add(archive("arc2", enabled = true))
        val repository = ArchiveRepository(store = subject, settings = settings)

        repository.rememberUsed("arc2")

        assertEquals("arc2", repository.current()?.id)
    }

    @Test
    fun `se l'ultimo usato è spento si apre il primo abilitato`() = runTest {
        val subject = store()
        val settings = InMemorySettings()
        subject.add(archive("arc1", enabled = true))
        subject.add(archive("arc2", enabled = true))
        val repository = ArchiveRepository(store = subject, settings = settings)
        repository.rememberUsed("arc2")
        subject.setEnabled("arc2", false)

        assertEquals("arc1", repository.current()?.id)
    }

    @Test
    fun `senza archivi abilitati non c'è niente da aprire`() = runTest {
        val subject = store()
        val repository = ArchiveRepository(store = subject, settings = InMemorySettings())
        subject.add(archive("arc1", enabled = false))

        assertNull(repository.current())
        assertTrue(repository.enabledArchives().isEmpty())
    }

    @Test
    fun `l'intervallo della presentazione resta fra le scelte ammesse`() = runTest {
        val subject = store()
        val settings = InMemorySettings()
        val repository = ArchiveRepository(store = subject, settings = settings)

        repository.setSlideshowSeconds(10)
        assertEquals(10, repository.slideshowSeconds())

        // Un valore arbitrario torna al predefinito.
        repository.setSlideshowSeconds(7)
        assertEquals(ArchiveSlideshow.DEFAULT_SECONDS, repository.slideshowSeconds())
    }

    @Test
    fun `toString dell'archivio non contiene la password`() {
        val archive = archive("arc1")

        assertFalse(archive.toString().contains("demo-password"))
        assertFalse(archive.credentials.toString().contains("demo-password"))
    }

    @Test
    fun `le etichette interne non coincidono con i nomi`() {
        assertEquals("A1", Archives.label(0))
        assertNotEquals(Archives.label(0), Archives.label(1))
    }
}

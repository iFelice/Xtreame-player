package it.felixvision.tv.data.archive

import it.felixvision.tv.core.FvpJson
import it.felixvision.tv.data.store.CredentialCipher
import it.felixvision.tv.data.store.CredentialCipherException
import it.felixvision.tv.data.store.SecurePreferences
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Un archivio WebDAV configurato dalla TV.
 *
 * @property id identificativo **stabile**, assegnato alla creazione e mai
 *   riusato: la ripresa dei video (chiavi `arc_…`) resta attaccata a lui.
 * @property name nome digitato dall'utente ("NAS di casa").
 * @property url indirizzo validato e normalizzato ([ArchiveAddresses]).
 * @property username utente Basic, cifrato su disco insieme alla password.
 * @property password password Basic, **solo** in memoria e nel blob cifrato:
 *   non compare in `toString`, nei log e nemmeno nelle righe d'errore.
 * @property enabled interruttore "Mostra": spento, l'archivio sparisce dal menu
 *   e dalle Impostazioni continuano a esistere i suoi dati.
 */
data class Archive(
    val id: String,
    val name: String,
    val url: String,
    val username: String,
    val password: String,
    val enabled: Boolean = true,
) {
    /** Credenziali per una richiesta: mai loggate. */
    val credentials: ArchiveCredentials get() = ArchiveCredentials(username, password)

    /** Rappresentazione sicura: né password né utente. */
    override fun toString(): String = "Archive(id=$id, name=$name, enabled=$enabled)"
}

/** Limiti dell'archivio: tre al massimo, come gli account Xtream. */
object Archives {

    const val MAX_ARCHIVES = 3

    /** Lunghezza massima del nome mostrato. */
    const val MAX_NAME_LENGTH = 40

    /**
     * Nome da mostrare: quello digitato, oppure l'host quando è vuoto. Nessun
     * archivio si presenta con il percorso o con l'utente.
     */
    fun displayName(archive: Archive): String =
        archive.name.trim().takeIf { it.isNotEmpty() }
            ?: ArchiveAddresses.hostOf(archive.url)
            ?: "Archivio"

    /** Ordine delle righe: per nome, senza distinzione di maiuscole. */
    fun ordered(archives: List<Archive>): List<Archive> = archives.sortedWith(
        compareBy<Archive> { displayName(it).lowercase() }.thenBy { it.id },
    )

    /** Solo gli archivi accesi: quelli che alimentano la voce di menu. */
    fun enabled(archives: List<Archive>): List<Archive> = ordered(archives).filter { it.enabled }

    /** Numero di archivi ancora configurabili. */
    fun remaining(archives: List<Archive>): Int = (MAX_ARCHIVES - archives.size).coerceAtLeast(0)

    /** Vero quando si può ancora aggiungere un archivio. */
    fun canAdd(archives: List<Archive>): Boolean = archives.size < MAX_ARCHIVES

    /** Identificativo nuovo e stabile: `arc1`, `arc2`, … mai riusati. */
    fun newId(existing: List<Archive>): String {
        val used = existing.mapTo(HashSet()) { it.id }
        var index = existing.size + 1
        while ("arc$index" in used) index += 1
        return "arc$index"
    }

    /** Etichetta interna progressiva (`A1`, `A2`, `A3`), solo per i test. */
    fun label(index: Int): String = "${ArchiveIds.LABEL_PREFIX}${index + 1}"
}

/** Preferenze non sensibili dell'archivio. */
interface ArchiveSettings {

    /** Unica scelta di visualizzazione per tutti gli archivi della TV. */
    var gridView: Boolean

    /** Archivio aperto l'ultima volta dalla voce di menu, `null` se nessuno. */
    suspend fun lastUsed(): String?

    suspend fun setLastUsed(id: String)

    /** Intervallo della presentazione automatica, in secondi. */
    suspend fun slideshowSeconds(): Int

    suspend fun setSlideshowSeconds(seconds: Int)
}

/** Valori ammessi per la presentazione automatica delle foto. */
object ArchiveSlideshow {

    const val DEFAULT_SECONDS = 5

    /** Le scelte mostrate nel visualizzatore. */
    val CHOICES: List<Int> = listOf(3, 5, 10, 30)

    /** Il valore salvato, riportato a una delle scelte ammesse. */
    fun normalize(seconds: Int): Int = if (seconds in CHOICES) seconds else DEFAULT_SECONDS
}

/**
 * Archivio degli archivi WebDAV su disco, **cifrato con lo stesso meccanismo
 * delle credenziali Xtream**: payload JSON con utente e password dentro
 * [CredentialCipher] (AES-GCM, chiave nel Keystore) e Base64 in
 * [SecurePreferences]. Nessun campo in chiaro finisce su disco.
 *
 * Se la decifratura fallisce (chiave del Keystore persa dopo un ripristino) il
 * blob viene eliminato e l'elenco torna vuoto: l'app non si rompe e l'utente
 * reinserisce gli archivi.
 */
class EncryptedArchiveStore(
    private val preferences: SecurePreferences,
    private val cipher: CredentialCipher,
    private val json: Json = FvpJson,
    private val onDecryptionFailure: (Throwable) -> Unit = {},
) : ArchiveStore {

    private val mutex = Mutex()
    private val _revision = MutableStateFlow(0L)

    override val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * Lettura **senza sospensione**, per chi compone un elenco già pronto
     * (l'elenco delle sorgenti nelle Impostazioni). Non prende il lock: legge
     * una volta il blob e se lo tiene in un'istantanea aggiornata da ogni
     * scrittura, così non può aspettare una scrittura in corso né bloccarla.
     */
    override fun loadBlocking(): List<Archive> = Archives.ordered(snapshot.get())

    /** Istantanea dell'elenco, aggiornata dopo ogni modifica riuscita. */
    private val snapshot = java.util.concurrent.atomic.AtomicReference<List<Archive>>(emptyList())

    override suspend fun load(): List<Archive> {
        val loaded = mutex.withLock {
            val stored = read() ?: return@withLock emptyList()
            val sanitized = sanitize(stored)
            if (sanitized != stored) write(sanitized)
            Archives.ordered(sanitized)
        }
        // L'istantanea resta allineata anche per chi legge senza sospensione.
        snapshot.set(loaded)
        return loaded
    }

    override suspend fun save(archives: List<Archive>) {
        val sanitized = sanitize(archives)
        mutex.withLock { write(sanitized) }
        snapshot.set(sanitized)
        _revision.value += 1L
    }

    override suspend fun add(archive: Archive): Archive? {
        val added = mutex.withLock {
            val current = read().orEmpty()
            if (!Archives.canAdd(current)) return@withLock null
            val withId = if (current.any { it.id == archive.id }) {
                archive.copy(id = Archives.newId(current))
            } else {
                archive
            }
            write(sanitize(current + withId))
            withId
        }
        snapshot.set(runCatching { loadNow() }.getOrDefault(emptyList()))
        _revision.value += 1L
        return added
    }

    override suspend fun update(archive: Archive) {
        mutex.withLock {
            val current = read().orEmpty()
            if (current.none { it.id == archive.id }) return@withLock
            write(sanitize(current.map { if (it.id == archive.id) archive.copy(id = it.id) else it }))
        }
        snapshot.set(runCatching { loadNow() }.getOrDefault(emptyList()))
        _revision.value += 1L
    }

    override suspend fun remove(id: String) {
        mutex.withLock {
            val current = read().orEmpty()
            val remaining = current.filterNot { it.id == id }
            if (remaining == current) return@withLock
            write(sanitize(remaining))
        }
        snapshot.set(runCatching { loadNow() }.getOrDefault(emptyList()))
        _revision.value += 1L
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        mutex.withLock {
            val current = read().orEmpty()
            val updated = current.map { archive ->
                if (archive.id == id) archive.copy(enabled = enabled) else archive
            }
            if (updated == current) return@withLock
            write(sanitize(updated))
        }
        snapshot.set(runCatching { loadNow() }.getOrDefault(emptyList()))
        _revision.value += 1L
    }

    /**
     * Al massimo [Archives.MAX_ARCHIVES] archivi, identificativi unici, nome
     * entro [Archives.MAX_NAME_LENGTH] e indirizzi già validati. Le righe senza
     * indirizzo o con identificativo doppio si scartano: sono residui di un
     * blob scritto male, non archivi.
     */
    private fun sanitize(archives: List<Archive>): List<Archive> = archives
        .filter { it.id.isNotBlank() && it.url.isNotBlank() }
        .distinctBy { it.id }
        .map { archive ->
            archive.copy(name = archive.name.trim().take(Archives.MAX_NAME_LENGTH))
        }
        .take(Archives.MAX_ARCHIVES)

    /** Rilettura dell'istantanea dopo una scrittura. */
    private suspend fun loadNow(): List<Archive> {
        val stored = read().orEmpty()
        return Archives.ordered(sanitize(stored))
    }

    private suspend fun read(): List<Archive>? {
        val encoded = preferences.read(KEY_ARCHIVES) ?: return null
        return try {
            val blob = Base64.getDecoder().decode(encoded)
            val plaintext = cipher.decrypt(blob)
            val record = json.decodeFromString<ArchiveListRecord>(plaintext.toString(Charsets.UTF_8))
            record.archives.mapNotNull { item -> item.toArchive() }
        } catch (error: CredentialCipherException) {
            discardUnreadableData(error)
            null
        } catch (error: Exception) {
            discardUnreadableData(error)
            null
        }
    }

    private suspend fun write(archives: List<Archive>) {
        val record = ArchiveListRecord(archives = archives.map { ArchiveRecord.from(it) })
        val plaintext = json.encodeToString(record).toByteArray(Charsets.UTF_8)
        val blob = cipher.encrypt(plaintext)
        preferences.write(KEY_ARCHIVES, Base64.getEncoder().encodeToString(blob))
    }

    private suspend fun discardUnreadableData(error: Throwable) {
        onDecryptionFailure(error)
        preferences.write(KEY_ARCHIVES, null)
    }

    @Serializable
    internal data class ArchiveRecord(
        val id: String,
        val name: String = "",
        val url: String = "",
        val username: String = "",
        val password: String = "",
        val enabled: Boolean = true,
    ) {
        fun toArchive(): Archive? {
            if (id.isBlank() || url.isBlank()) return null
            return Archive(
                id = id,
                name = name,
                url = url,
                username = username,
                password = password,
                enabled = enabled,
            )
        }

        companion object {
            fun from(archive: Archive): ArchiveRecord = ArchiveRecord(
                id = archive.id,
                name = archive.name,
                url = archive.url,
                username = archive.username,
                password = archive.password,
                enabled = archive.enabled,
            )
        }
    }

    @Serializable
    internal data class ArchiveListRecord(
        val version: Int = LIST_VERSION,
        val archives: List<ArchiveRecord> = emptyList(),
    )

    companion object {

        /** Chiave del blob cifrato degli archivi. */
        const val KEY_ARCHIVES = "archives_blob_v1"

        /** Versione del formato. */
        const val LIST_VERSION = 1
    }
}

/** Elenco degli archivi: lettura, scrittura, interruttore e revisione. */
interface ArchiveStore {

    /** Incrementato dopo ogni modifica: la UI e le Impostazioni si ricaricano. */
    val revision: StateFlow<Long>

    /** Archivi, in ordine di nome. */
    suspend fun load(): List<Archive>

    /**
     * Archivio **istantaneo** (mai in sospensione, nessun accesso al disco): lo
     * usano le parti che devono comporre un elenco già pronto, come la lista
     * delle sorgenti nelle Impostazioni. Parte vuoto e si riempie dopo la prima
     * [load] o scrittura.
     */
    fun loadBlocking(): List<Archive> = emptyList()

    /** Sostituisce l'elenco (massimo tre). */
    suspend fun save(archives: List<Archive>)

    /** Aggiunge un archivio, `null` se i tre posti sono già occupati. */
    suspend fun add(archive: Archive): Archive?

    /** Aggiorna un archivio esistente (per identificativo). */
    suspend fun update(archive: Archive)

    /** Rimuove un archivio e i suoi dati di configurazione. */
    suspend fun remove(id: String)

    /** Interruttore "Mostra". */
    suspend fun setEnabled(id: String, enabled: Boolean)
}

/**
 * Facciata usata dalla UI: elenco, interruttore, archivio in uso e
 * impostazioni non sensibili. Tiene insieme [ArchiveStore] e
 * [ArchiveSettings], così le schermate parlano di una cosa sola.
 */
class ArchiveRepository(
    private val store: ArchiveStore,
    private val settings: ArchiveSettings,
) {

    val revision: StateFlow<Long> get() = store.revision

    var gridView: Boolean
        get() = settings.gridView
        set(value) { settings.gridView = value }

    suspend fun archives(): List<Archive> = store.load()

    suspend fun enabledArchives(): List<Archive> = Archives.enabled(store.load())

    suspend fun add(archive: Archive): Archive? = store.add(archive)

    suspend fun update(archive: Archive) = store.update(archive)

    suspend fun remove(id: String) = store.remove(id)

    suspend fun setEnabled(id: String, enabled: Boolean) = store.setEnabled(id, enabled)

    /**
     * Archivio da aprire dalla voce di menu: l'ultimo usato se è ancora
     * abilitato, altrimenti il primo abilitato, altrimenti `null`.
     */
    suspend fun current(): Archive? {
        val enabled = enabledArchives()
        if (enabled.isEmpty()) return null
        val lastUsed = runCatching { settings.lastUsed() }.getOrNull()
        return enabled.firstOrNull { it.id == lastUsed } ?: enabled.first()
    }

    suspend fun rememberUsed(id: String) {
        runCatching { settings.setLastUsed(id) }
    }

    suspend fun slideshowSeconds(): Int =
        runCatching { ArchiveSlideshow.normalize(settings.slideshowSeconds()) }
            .getOrDefault(ArchiveSlideshow.DEFAULT_SECONDS)

    suspend fun setSlideshowSeconds(seconds: Int) {
        runCatching { settings.setSlideshowSeconds(ArchiveSlideshow.normalize(seconds)) }
    }
}

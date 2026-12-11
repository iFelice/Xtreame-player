package it.felixvision.tv.data.m3u

import it.felixvision.tv.core.FvpJson
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/**
 * La proposta di rimozione in sospeso: quali liste l'indice non contiene più e
 * su quale contenuto è stata calcolata ([M3uRemovalRules.Pending]).
 *
 * Sta accanto alla copia dell'indice (`m3u_removals_pending.json`), con la stessa
 * scrittura atomica. Si salva **solo** quando c'è qualcosa da chiedere: appena
 * tutto torna in ordine il file sparisce, così non resta una proposta vecchia a
 * far credere che ci sia ancora qualcosa da verificare.
 *
 * Il file contiene indirizzi completi di liste: sta nella cartella privata
 * dell'applicazione e non va mai mostrato né registrato nei log.
 */
class M3uRemovalStore(
    private val dir: File,
    private val json: Json = FvpJson,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    constructor(
        context: android.content.Context,
        json: Json = FvpJson,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(dir = context.filesDir, json = json, io = io)

    /** File delle rimozioni già confermate. */
    fun confirmedFile(): File = File(dir, M3uRemovalRules.CONFIRMED_FILE_NAME)

    private val mutex = Mutex()

    fun file(): File = File(dir, M3uRemovalRules.FILE_NAME)

    /** Proposta salvata, `null` se non c'è (o se è illeggibile). */
    suspend fun load(): M3uRemovalRules.Pending? = withContext(io) {
        mutex.withLock { readLocked() }
    }

    /**
     * Salva la proposta; con un elenco vuoto cancella il file. Il ritorno è la
     * proposta effettivamente in vigore dopo il salvataggio (`null` = niente).
     */
    suspend fun save(pending: M3uRemovalRules.Pending): M3uRemovalRules.Pending? = withContext(io) {
        mutex.withLock {
            if (pending.isEmpty()) {
                val target = file()
                if (target.exists()) target.delete()
                return@withLock null
            }
            val target = file()
            val temporary = File(target.parentFile, "${target.name}.tmp")
            try {
                temporary.outputStream().use { output ->
                    json.encodeToStream(M3uRemovalRules.Pending.serializer(), pending, output)
                    output.flush()
                }
                if (!temporary.renameTo(target)) {
                    temporary.copyTo(target, overwrite = true)
                    temporary.delete()
                }
            } catch (_: Exception) {
                temporary.delete()
            }
            pending
        }
    }

    /**
     * Rimozioni già confermate: indirizzi usciti dal catalogo dopo un OK. Un file
     * assente (o illeggibile) vuol dire "nessuna conferma", non "tutte fuori".
     */
    suspend fun loadConfirmed(): M3uRemovalRules.Removed = withContext(io) {
        mutex.withLock {
            val file = confirmedFile()
            if (!file.exists()) return@withLock M3uRemovalRules.Removed()
            try {
                file.inputStream().use { input ->
                    json.decodeFromStream<M3uRemovalRules.Removed>(input)
                }.takeUnless { it.isEmpty() } ?: M3uRemovalRules.Removed()
            } catch (_: Exception) {
                M3uRemovalRules.Removed()
            }
        }
    }

    /**
     * Le rimozioni confermate, lette **subito** dal file (senza sospensione).
     *
     * Serve a chi compone l'elenco delle sorgenti ([it.felixvision.tv.data.sources.EncryptedSourceStore])
     * nel punto in cui la lista deve già sapere se una riga è fuori indice: il
     * file è piccolo e la lettura avviene dentro una chiamata già in background.
     * Se il file non c'è o è illeggibile l'elenco è vuoto: nessuna conferma,
     * quindi nessuna lista nascosta per errore.
     */
    fun confirmedBlocking(): List<String> {
        val file = confirmedFile()
        if (!file.exists()) return emptyList()
        return runCatching {
            file.inputStream().use { input ->
                json.decodeFromStream<M3uRemovalRules.Removed>(input)
            }.urls.map { it.trim() }.filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    /** Salva le rimozioni confermate; con un elenco vuoto il file sparisce. */
    suspend fun saveConfirmed(removed: M3uRemovalRules.Removed): M3uRemovalRules.Removed =
        withContext(io) {
            mutex.withLock {
                val target = confirmedFile()
                if (removed.isEmpty()) {
                    if (target.exists()) target.delete()
                    return@withLock M3uRemovalRules.Removed()
                }
                val temporary = File(target.parentFile, "${target.name}.tmp")
                try {
                    temporary.outputStream().use { output ->
                        json.encodeToStream(M3uRemovalRules.Removed.serializer(), removed, output)
                        output.flush()
                    }
                    if (!temporary.renameTo(target)) {
                        temporary.copyTo(target, overwrite = true)
                        temporary.delete()
                    }
                } catch (_: Exception) {
                    temporary.delete()
                }
                removed
            }
        }

    private fun readLocked(): M3uRemovalRules.Pending? {
        val file = file()
        if (!file.exists()) return null
        return try {
            file.inputStream().use { input ->
                json.decodeFromStream<M3uRemovalRules.Pending>(input)
            }.takeUnless { it.isEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}

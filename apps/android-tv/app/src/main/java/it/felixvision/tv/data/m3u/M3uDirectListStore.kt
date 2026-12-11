package it.felixvision.tv.data.m3u

import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Voci configurate (`FVP_M3U_URL`) che il loro **contenuto** ha già dimostrato
 * essere liste dirette, e non indici di liste.
 *
 * Serve al primo avvio dopo un riavvio: il registro degli indirizzi vive in
 * memoria e la copia dell'indice può essere ancora valida, quindi senza questo
 * elenco non si saprebbe quali voci sono liste e la lista non comparirebbe fra
 * le sorgenti finché la rete non risponde.
 *
 * ## Perché serve un file, e non basta la copia dell'indice
 *
 * [M3uIndexCache] associa a ogni voce le liste che conteneva, ma **non** dice
 * se la voce *era* una lista: quando una voce non risponde, la risoluzione la
 * salva come `[voce]` "per non perdere la copia su disco". Un indice
 * irraggiungibile finisce quindi nello snapshot con lo stesso aspetto di una
 * lista diretta, e non si possono distinguere leggendo il solo snapshot.
 *
 * Qui finiscono quindi solo le voci la cui risposta è arrivata e cominciava con
 * `#EXTM3U` ([M3uIndex.looksLikePlaylist]): [save] è chiamato unicamente da una
 * risoluzione riuscita. Un indice non entra mai in questo file, nemmeno se la
 * sua risoluzione fallisce o se è intenzionalmente vuoto.
 *
 * Il file contiene indirizzi di liste: sta nella cartella privata
 * dell'applicazione e non va mai mostrato né registrato nei log.
 */
class M3uDirectListStore(
    private val cacheDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    constructor(
        context: android.content.Context,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(cacheDir = context.filesDir, io = io)

    fun file(): File = File(cacheDir, "m3u_direct_lists.txt")

    /** Voci riconosciute come lista diretta, nella forma in cui sono salvate. */
    suspend fun load(): List<String> = withContext(io) {
        val file = file()
        if (!file.exists()) return@withContext emptyList()
        runCatching {
            file.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
        }.getOrDefault(emptyList())
    }

    /**
     * Sostituisce l'elenco, in modo atomico come le altre copie dell'app.
     * L'elenco vuoto cancella il file: se `FVP_M3U_URL` non ha più liste
     * dirette non resta niente che possa far riapparire una sorgente.
     */
    suspend fun save(values: List<String>) = withContext(io) {
        val target = file()
        val clean = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) {
            if (target.exists()) target.delete()
            return@withContext
        }
        val temporary = File(target.parentFile, "${target.name}.tmp")
        try {
            temporary.writeText(clean.joinToString("\n"), Charsets.UTF_8)
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } catch (_: Exception) {
            temporary.delete()
        }
    }
}

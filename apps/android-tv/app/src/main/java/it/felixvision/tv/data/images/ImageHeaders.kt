package it.felixvision.tv.data.images

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Header HTTP da mandare **solo** a certi indirizzi di immagine, dichiarati
 * dalle liste M3U con le direttive `#EXTVLCOPT:http-logo-referrer` e
 * `#EXTVLCOPT:http-logo-user-agent`.
 *
 * Perché un registro a parte e non un campo nei modelli: gli indirizzi delle
 * copertine viaggiano nel catalogo come stringhe (`VodStream.streamIcon`,
 * `FavoriteItem.poster`, `ContinueEntry.poster`, `MyChannel.logo`) e vengono
 * salvati così su disco dai preferiti, dal "Continua a guardare" e dai canali
 * personali. Aggiungere gli header accanto a ogni stringa avrebbe voluto dire
 * cambiare tutti i modelli salvati (con migrazione delle copie esistenti) e
 * tutte le schermate. Il registro è invece indicizzato per indirizzo: chi
 * disegna la copertina passa la stessa stringa di sempre e il caricatore di
 * immagini trova qui gli header, se la lista ne ha dichiarati.
 *
 * Regole:
 * - **Nessun header senza direttiva**: un indirizzo che nessuna lista dichiara
 *   non compare nel registro, quindi le liste che funzionano oggi continuano a
 *   fare richieste identiche (nessun Referer, nessun User-Agent).
 * - **Separazione dal video**: qui arrivano solo le direttive `http-logo-*`,
 *   mai `http-referrer`/`http-user-agent` della riproduzione.
 * - **Niente header per altri host**: il registro dice *quali* header mandare a
 *   un indirizzo; il confinamento durante i redirect lo fa
 *   [CoverRedirectInterceptor].
 * - **Sostituzione per sorgente**: ogni lista registra la propria mappa intera.
 *   Se una lista aggiornata smette di dichiarare gli header di una copertina,
 *   quella copertina torna a essere scaricata senza (nessun residuo).
 *
 * Gli indirizzi sono normalizzati con [toHttpUrlOrNull] (`https://host` e
 * `https://host/` sono lo stesso indirizzo), perché Coil e OkHttp richiedono
 * l'indirizzo normalizzato: la chiave registrata e quella cercata devono
 * coincidere per forza.
 *
 * Nessuna dipendenza da Android: la stessa classe è compilata anche dall'app
 * per il tablet (vedi `apps/android-mobile`).
 */
object ImageHeaders {

    private val lock = Any()

    /** Header per indirizzo normalizzato, per identificativo di sorgente. */
    private val bySource = LinkedHashMap<String, Map<String, Map<String, String>>>()

    /**
     * Unione di tutte le sorgenti, pronta per la lettura: si ricostruisce a
     * ogni registrazione, così chi legge non prende mai il lucchetto.
     */
    @Volatile
    private var merged: Map<String, Map<String, String>> = emptyMap()

    /**
     * Registra gli header di una lista, sostituendo in blocco quelli della
     * registrazione precedente della stessa [sourceId].
     *
     * @param headers header per indirizzo del logo, come escono da
     *   `M3uLibrary.logoHeaders`: indirizzo → (nome header → valore).
     */
    fun register(sourceId: String, headers: Map<String, Map<String, String>>) {
        synchronized(lock) {
            val cleaned = HashMap<String, Map<String, String>>(headers.size)
            for ((url, values) in headers) {
                // Un `tvg-logo` vuoto non si chiede mai: nessuna chiave vuota.
                val key = canonical(url)
                if (key.isEmpty()) continue
                val normalized = normalize(values)
                if (normalized.isEmpty()) continue
                cleaned[key] = normalized
            }
            if (cleaned.isEmpty()) {
                bySource.remove(sourceId)
            } else {
                bySource[sourceId] = cleaned
            }
            merged = bySource.values.fold(emptyMap()) { acc, next -> acc + next }
        }
    }

    /** Toglie gli header di [sourceId]; le altre sorgenti non cambiano. */
    fun unregister(sourceId: String) {
        synchronized(lock) {
            if (bySource.remove(sourceId) == null) return
            merged = bySource.values.fold(emptyMap()) { acc, next -> acc + next }
        }
    }

    /**
     * Header da mandare a [url], vuoto se nessuna lista ne dichiara. La stringa
     * può essere quella grezza della lista o già normalizzata: si prova la
     * forma canonica e poi quella scritta.
     */
    fun headersFor(url: String): Map<String, String> {
        val current = merged
        if (current.isEmpty()) return emptyMap()
        current[canonical(url)]?.let { return it }
        return current[url.trim()] ?: emptyMap()
    }

    /** Vero quando nessuna lista dichiara header per le copertine. */
    fun isEmpty(): Boolean = merged.isEmpty()

    /** Numero di indirizzi con header: usato dai test e dal Log. */
    fun size(): Int = merged.size

    /** Tutti gli header registrati, per indirizzo: solo per test e diagnostica. */
    fun snapshot(): Map<String, Map<String, String>> = merged

    /** Svuota il registro (cambio utente, test). */
    fun clear() {
        synchronized(lock) {
            bySource.clear()
            merged = emptyMap()
        }
    }

    /** Forma canonica dell'indirizzo; la stringa scritta se non è un URL http. */
    fun canonical(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return trimmed
        return trimmed.toHttpUrlOrNull()?.toString() ?: trimmed
    }

    /**
     * Nomi canonici e valori senza spazi ai bordi; le voci vuote si scartano.
     * I nomi restano quelli scritti dalla lista: OkHttp li tratta comunque
     * senza distinzione fra maiuscole e minuscole.
     */
    private fun normalize(headers: Map<String, String>): Map<String, String> {
        val result = LinkedHashMap<String, String>(headers.size)
        for ((name, value) in headers) {
            val key = name.trim()
            val clean = value.trim()
            if (key.isEmpty() || clean.isEmpty()) continue
            result[key] = clean
        }
        return result
    }
}

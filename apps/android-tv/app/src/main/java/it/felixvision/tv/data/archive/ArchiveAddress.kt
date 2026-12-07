package it.felixvision.tv.data.archive

import java.net.URI

/**
 * Esito della validazione di un indirizzo di archivio.
 *
 * Regola di prodotto (non negoziabile): **solo https://**. `http://` è ammesso
 * unicamente per indirizzi di **rete privata** (192.168.x.x, 10.x.x.x,
 * 172.16-31.x.x), dove TLS non aggiunge nulla e i NAS casalinghi parlan spesso
 * solo in chiaro. Ogni altro caso viene rifiutato con un messaggio leggibile.
 */
sealed interface ArchiveAddressResult {

    /** Indirizzo utilizzabile, normalizzato (senza barre finali). */
    data class Valid(
        val url: String,
        val secure: Boolean,
        val private: Boolean,
    ) : ArchiveAddressResult

    /** Indirizzo rifiutato: [error] porta il messaggio per lo schermo. */
    data class Rejected(val error: ArchiveError, val reason: String) : ArchiveAddressResult
}

/**
 * Validazione e normalizzazione dell'indirizzo dell'archivio.
 *
 * Non fa rete e non risolve nomi: guarda solo la forma dell'indirizzo, così i
 * test restano deterministici e nessuna richiesta parte su un indirizzo che non
 * va bene.
 */
object ArchiveAddresses {

    /** Suffisso dei messaggi di rifiuto mostrati sotto il campo. */
    const val HTTPS_ONLY_MESSAGE = "Usa un indirizzo https://"

    const val PRIVATE_NETWORK_MESSAGE =
        "http:// è ammesso solo per indirizzi di rete privata (192.168.x.x, 10.x.x.x, 172.16-31.x.x)"

    const val INVALID_MESSAGE = "Indirizzo non valido: manca il server"

    private const val SCHEME_HTTP = "http"
    private const val SCHEME_HTTPS = "https"

    /**
     * Valida [raw]. Restituisce [ArchiveAddressResult.Valid] con l'indirizzo
     * normalizzato, oppure [ArchiveAddressResult.Rejected] con il motivo.
     *
     * Lo schema è obbligatorio: un testo senza `http://` o `https://` viene
     * rifiutato, così si vede subito che manca qualcosa invece di indovinare.
     */
    fun validate(raw: String): ArchiveAddressResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, INVALID_MESSAGE)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, INVALID_MESSAGE)
        val scheme = uri.scheme?.lowercase()
            ?: return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, INVALID_MESSAGE)
        if (scheme != SCHEME_HTTP && scheme != SCHEME_HTTPS) {
            return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, HTTPS_ONLY_MESSAGE)
        }
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() }
            ?: return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, INVALID_MESSAGE)
        if (host.contains(' ') || host.contains('\t')) {
            return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, INVALID_MESSAGE)
        }
        val private = isPrivateHost(host)
        if (scheme == SCHEME_HTTP && !private) {
            return ArchiveAddressResult.Rejected(ArchiveError.NOT_ALLOWED, PRIVATE_NETWORK_MESSAGE)
        }
        val normalized = normalized(uri, scheme)
        return ArchiveAddressResult.Valid(url = normalized, secure = scheme == SCHEME_HTTPS, private = private)
    }

    /** Solo il messaggio del rifiuto, per le righe d'errore. */
    fun rejectionMessage(raw: String): String? =
        (validate(raw) as? ArchiveAddressResult.Rejected)?.reason

    /**
     * Indirizzo normalizzato: schema minuscolo, senza frammento, senza query e
     * senza barre finali. Il percorso resta quello digitato (la radice è
     * `/`).
     */
    fun normalized(uri: URI, scheme: String = uri.scheme.lowercase()): String {
        val authority = uri.rawAuthority ?: ""
        val rawPath = uri.rawPath.orEmpty()
        val path = rawPath.trimEnd('/')
        val query = uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        val base = if (path.isEmpty()) {
            "$scheme://$authority"
        } else {
            "$scheme://$authority$path"
        }
        return base + query
    }

    /** Prova [validate] e restituisce l'indirizzo normalizzato, se valido. */
    fun normalizeOrNull(raw: String): String? =
        (validate(raw) as? ArchiveAddressResult.Valid)?.url

    /** Host di [url] in minuscolo, senza porta: `null` se non è leggibile. */
    fun hostOf(url: String): String? = runCatching { URI(url).host?.lowercase() }.getOrNull()

    /** Porta di [url]: quella esplicita, altrimenti il valore predefinito dello schema. */
    fun portOf(url: String): Int? = runCatching {
        val uri = URI(url)
        if (uri.port > 0) {
            uri.port
        } else {
            when (uri.scheme?.lowercase()) {
                SCHEME_HTTPS -> 443
                SCHEME_HTTP -> 80
                else -> null
            }
        }
    }.getOrNull()

    /** Origine `schema://host:porta` di [url]: è la chiave dell'autenticazione. */
    fun originOf(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase() ?: return@runCatching null
        val host = uri.host?.lowercase() ?: return@runCatching null
        val port = if (uri.port > 0) uri.port else defaultPort(scheme)
        "$scheme://$host:$port"
    }.getOrNull()

    /** Vero quando [url] ha la stessa origine (schema, host e porta) di [origin]. */
    fun sameOrigin(url: String, origin: String): Boolean {
        val candidate = originOf(url) ?: return false
        return candidate == origin.lowercase()
    }

    /**
     * Vero per un host di **rete privata** secondo RFC 1918: 10.0.0.0/8,
     * 172.16.0.0/12 e 192.168.0.0/16. Accetta anche il solo nome locale
     * (`localhost`) e gli indirizzi IPv6 di loopback, che sono privati per
     * natura.
     */
    fun isPrivateHost(host: String): Boolean {
        val cleaned = host.trim().trim('[', ']').lowercase()
        if (cleaned.isEmpty()) return false
        if (cleaned == "localhost") return true
        if (cleaned == "::1" || cleaned == "0:0:0:0:0:0:0:1") return true
        val parts = cleaned.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part -> part.toIntOrNull()?.takeIf { it in 0..255 } ?: return false }
        return when (octets[0]) {
            10 -> true
            172 -> octets[1] in 16..31
            192 -> octets[1] == 168
            else -> false
        }
    }

    /**
     * Vero se l'host **letterale** di [url] è di rete privata. Non risolve
     * nomi: nessuna richiesta DNS, quindi si può chiamare anche dal thread
     * dell'interfaccia.
     */
    fun isPrivateUrl(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return isPrivateHost(host) || isLocalName(host)
    }

    /** Nomi locali tipici delle reti domestiche (`nas.local`, `stanza.lan`). */
    internal fun isLocalName(host: String): Boolean {
        val cleaned = host.lowercase()
        return cleaned.endsWith(".local") || cleaned.endsWith(".lan") || cleaned.endsWith(".home")
    }

    private fun defaultPort(scheme: String): Int = when (scheme) {
        SCHEME_HTTPS -> 443
        else -> 80
    }
}

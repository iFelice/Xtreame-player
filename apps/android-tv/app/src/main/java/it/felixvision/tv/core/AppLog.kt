package it.felixvision.tv.core

import android.util.Log

/**
 * Log dell'app. Regola invariabile: le credenziali (server, utente, password)
 * non compaiono mai nei log, nemmeno in caso di errore.
 */
object AppLog {

    private const val TAG = "FelixVP"

    /**
     * Le righe passate qui dopo [capture] (e prima di [release]): serve ai test
     * per verificare **cosa** l'app scrive in logcat, senza dipendere da
     * Robolectric per le sole stringhe.
     */
    private val captured = mutableListOf<String>()
    private var capturing = false

    /** Inizia a raccogliere le righe, per un test. */
    fun capture() {
        synchronized(captured) {
            captured.clear()
            capturing = true
        }
    }

    /** Le righe raccolte finora. */
    fun captured(): List<String> = synchronized(captured) { captured.toList() }

    /** Smette di raccogliere. */
    fun release() {
        synchronized(captured) { capturing = false }
    }

    private fun record(message: String) {
        if (!capturing) return
        synchronized(captured) {
            if (capturing) captured += message
        }
    }

    fun info(message: String) {
        record(message)
        Log.i(TAG, message)
    }

    fun warn(message: String, error: Throwable? = null) {
        record(message)
        Log.w(TAG, message, error)
    }
}

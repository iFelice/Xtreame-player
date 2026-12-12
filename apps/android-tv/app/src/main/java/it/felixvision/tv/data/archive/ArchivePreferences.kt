package it.felixvision.tv.data.archive

import android.content.Context

/**
 * Preferenze dell'archivio che non sono segreti: l'archivio aperto l'ultima
 * volta, la vista lista/griglia e l'intervallo della presentazione automatica.
 *
 * SharedPreferences, non DataStore: la lettura sincrona serve al primo
 * fotogramma della voce di menu.
 *
 * Il nome dell'archivio, l'indirizzo e le credenziali **non** stanno qui: sono
 * nel blob cifrato ([EncryptedArchiveStore]).
 */
class SharedPreferencesArchiveSettings(
    context: Context,
    private val preferencesName: String = PREFERENCES_NAME,
) : ArchiveSettings {

    private val preferences = context.applicationContext
        .getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    override var gridView: Boolean
        get() = runCatching { preferences.getBoolean(KEY_GRID_VIEW, false) }.getOrDefault(false)
        set(value) { preferences.edit().putBoolean(KEY_GRID_VIEW, value).apply() }

    override suspend fun lastUsed(): String? =
        runCatching { preferences.getString(KEY_LAST_USED, null) }.getOrNull()

    override suspend fun setLastUsed(id: String) {
        runCatching { preferences.edit().putString(KEY_LAST_USED, id).apply() }
    }

    override suspend fun slideshowSeconds(): Int =
        runCatching { preferences.getInt(KEY_SLIDESHOW, ArchiveSlideshow.DEFAULT_SECONDS) }
            .getOrDefault(ArchiveSlideshow.DEFAULT_SECONDS)

    override suspend fun setSlideshowSeconds(seconds: Int) {
        runCatching {
            preferences.edit()
                .putInt(KEY_SLIDESHOW, ArchiveSlideshow.normalize(seconds))
                .apply()
        }
    }

    companion object {

        /** Nome del file: `fvp_archive`. */
        const val PREFERENCES_NAME = "fvp_archive"

        const val KEY_GRID_VIEW = "grid_view"

        const val KEY_LAST_USED = "last_used_archive"

        const val KEY_SLIDESHOW = "slideshow_seconds"
    }
}

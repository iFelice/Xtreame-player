package it.felixvision.tv

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Applicazione dell'app TV.
 *
 * Implementa [SingletonImageLoader.Factory] perché le schermate caricano le
 * immagini con `AsyncImage(model = <stringa>)` di `coil-compose`: senza
 * `imageLoader` esplicito Coil usa il **singleton**, e senza questa factory il
 * singleton sarebbe quello predefinito (client HTTP suo, cache sua), non quello
 * di [AppContainer]. Con la factory il singleton è l'`ImageLoader` dell'app:
 * stesso client immagini (4 download insieme, nessun retry, gli header delle
 * copertine M3U), stessa cache da 200 MB che la pagina "Svuota cache" misura e
 * svuota.
 */
class FvpApplication : Application(), SingletonImageLoader.Factory {

    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        Media3Logging.configure(isDebugBuild = BuildConfig.DEBUG)
        container = AppContainer(this)
        container.cleanupDownloadedUpdates(applicationScope)
        // Prima della prima creazione di una sessione di abbinamento si verifica
        // in sottofondo che il servizio risponda; l'esito non blocca l'avvio.
        container.checkPairingServiceHealth(applicationScope)
    }

    /**
     * L'unico `ImageLoader` dell'app (Coil lo crea alla prima immagine e mai
     * più di una volta). È lo stesso oggetto di [AppContainer.imageLoader].
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader = container.imageLoader
}

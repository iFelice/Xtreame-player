package it.felixvision.tv.ui.archive

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveEntry
import it.felixvision.tv.data.archive.ArchiveKind
import it.felixvision.tv.data.archive.SharedPreferencesArchiveSettings
import it.felixvision.tv.data.archive.WebDavClient
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ArchiveThumbnailLoaderTest {
    @Test
    fun `preferenza unica inizialmente lista, riletta alla riapertura senza immagini o URL`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = "archive-view-test"
        val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
        val settings = SharedPreferencesArchiveSettings(context, file)
        assertFalse(settings.gridView)
        settings.gridView = true
        val reopened = SharedPreferencesArchiveSettings(context, file)
        assertTrue(reopened.gridView)
        assertEquals(setOf(SharedPreferencesArchiveSettings.KEY_GRID_VIEW), prefs.all.keys)
        reopened.gridView = false
        assertFalse(settings.gridView)
    }

    @Test
    fun `foto visibile da un solo GET autenticato cache in memoria e nessun GET per cartelle`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val archive = Archive("arc", "Casa", server.url("/dav/").toString(), "utente", "prova")
            val loader = ArchiveThumbnailLoader(WebDavClient.withDefaults(OkHttpClient()), archive)
            val photo = ArchiveEntry("a.png", server.url("/dav/a.png").toString(), ArchiveKind.PHOTO)
            assertNull(loader.load(photo.copy(kind = ArchiveKind.FOLDER)))
            assertNull(loader.load(photo.copy(sizeBytes = WebDavClient.DEFAULT_MAX_BYTES + 1)))
            val image = Bitmap.createBitmap(16, 12, Bitmap.Config.ARGB_8888)
            val bytes = ByteArrayOutputStream().use { output ->
                check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            val preview = checkNotNull(loader.load(photo))
            assertEquals(16, preview.width)
            assertSame(preview, loader.load(photo))
            assertEquals(1, server.requestCount)
            val request = server.takeRequest()
            assertEquals(archive.credentials.basicHeader(), request.getHeader("Authorization"))
            assertEquals("no-store", request.getHeader("Cache-Control"))
        } finally {
            server.shutdown()
        }
    }
}

package com.example

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SavageDatabase
import com.example.data.local.SavageRepository
import com.example.data.scanner.AudioLibraryScanner
import com.example.data.scanner.LibraryScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
class ScannerAndConcurrencyTest {

    private class FakeMediaProvider : ContentProvider() {
        var behavior: () -> Cursor? = { emptyAudioCursor() }

        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = behavior()

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    @Test
    fun `scanner distinguishes empty Success from MediaStore Error`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val controller = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create("media")
        val provider = controller.get()
        ShadowContentResolver.registerProviderInternal("media", provider)

        val scanner = AudioLibraryScanner(context, repository = null)

        // 1. Valid empty cursor -> Success(emptyList)
        provider.behavior = { emptyAudioCursor() }
        val emptyResult = scanner.scanDeviceAudio(fixCp1251 = true)
        assertTrue("Expected Success for empty cursor, got $emptyResult", emptyResult is LibraryScanResult.Success)
        assertTrue((emptyResult as LibraryScanResult.Success).tracks.isEmpty())

        // 2. Null cursor -> Error (not masked as emptyList)
        provider.behavior = { null }
        val nullResult = scanner.scanDeviceAudio(fixCp1251 = true)
        assertTrue("Expected Error for null cursor, got $nullResult", nullResult is LibraryScanResult.Error)

        // 3. Exception thrown by ContentResolver -> Error
        provider.behavior = { throw SecurityException("Permission revoked") }
        val errorResult = scanner.scanDeviceAudio(fixCp1251 = true)
        assertTrue("Expected Error for SecurityException, got $errorResult", errorResult is LibraryScanResult.Error)
        assertTrue((errorResult as LibraryScanResult.Error).cause is SecurityException)
    }

    @Test
    fun `incremental scan caches large 2000-track library using lightweight signatures`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = Room.inMemoryDatabaseBuilder(context, SavageDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = SavageRepository(db)
            val controller = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create("media")
            val provider = controller.get()
            ShadowContentResolver.registerProviderInternal("media", provider)

            val trackCount = 2_000
            provider.behavior = { populatedAudioCursor(trackCount) }
            val scanner = AudioLibraryScanner(context, repository = repo)

            // Cold scan parses all 2,000 tracks
            val tCold = System.nanoTime()
            val coldResult = scanner.scanDeviceAudio(fixCp1251 = true) as LibraryScanResult.Success
            val coldMs = (System.nanoTime() - tCold) / 1_000_000.0
            assertEquals(trackCount, coldResult.tracks.size)
            assertEquals(trackCount, coldResult.parsedCount)
            assertEquals(0, coldResult.fromCacheCount)

            // Warm scan matches all 2,000 signatures and parses zero files
            val tWarm = System.nanoTime()
            val warmResult = scanner.scanDeviceAudio(fixCp1251 = true) as LibraryScanResult.Success
            val warmMs = (System.nanoTime() - tWarm) / 1_000_000.0
            assertEquals(trackCount, warmResult.tracks.size)
            assertEquals(0, warmResult.parsedCount)
            assertEquals(trackCount, warmResult.fromCacheCount)

            println("JVM_BENCH: 2000-track cold scan=${"%.1f".format(coldMs)} ms, warm incremental=${"%.1f".format(warmMs)} ms")
        } finally {
            db.close()
        }
    }

    @Test
    fun `concurrent scan scheduling cancels stale job and applies only latest generation`() = runBlocking {
        val generation = AtomicLong(0L)
        val mutex = Mutex()
        var currentJob: Job? = null
        val appliedResults = mutableListOf<String>()
        val activeScans = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        fun schedule(label: String, delayMs: Long) {
            val gen = generation.incrementAndGet()
            currentJob?.cancel()
            currentJob = launch {
                mutex.withLock {
                    if (gen != generation.get()) return@withLock
                    val concurrent = activeScans.incrementAndGet()
                    maxConcurrent.updateAndGet { max -> maxOf(max, concurrent) }
                    try {
                        delay(delayMs)
                        if (gen != generation.get()) return@withLock
                        appliedResults.add(label)
                    } catch (ce: CancellationException) {
                        throw ce
                    } finally {
                        activeScans.decrementAndGet()
                    }
                }
            }
        }

        schedule("stale_1", delayMs = 200L)
        delay(10L)
        schedule("stale_2", delayMs = 150L)
        delay(10L)
        schedule("latest_3", delayMs = 20L)
        currentJob?.join()

        assertEquals(1, maxConcurrent.get())
        assertEquals(listOf("latest_3"), appliedResults)
    }

    companion object {
        private val AUDIO_COLUMNS = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )

        private fun emptyAudioCursor(): Cursor = MatrixCursor(AUDIO_COLUMNS)

        private fun populatedAudioCursor(count: Int): Cursor {
            val cursor = MatrixCursor(AUDIO_COLUMNS, count)
            for (i in 1..count) {
                cursor.addRow(
                    arrayOf<Any>(
                        i.toLong(),
                        "Трек $i",
                        "Исполнитель ${i % 40}",
                        "Альбом ${i % 120}",
                        (i % 120).toLong(),
                        180_000L + i,
                        "/storage/emulated/0/Music/track_$i.flac",
                        "track_$i.flac",
                        "audio/flac",
                        12_000_000L + i,
                        1_700_000_000L + i,
                        1_700_000_000L,
                    )
                )
            }
            return cursor
        }
    }
}

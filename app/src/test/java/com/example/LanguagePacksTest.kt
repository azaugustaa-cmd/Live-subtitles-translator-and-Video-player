package com.example

import com.example.core.OnDeviceText
import com.example.data.LanguagePackStore
import com.example.data.LanguagePacks
import com.example.data.PackStatus
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LanguagePacksTest {
    private class FakeStore(vararg present: String) : LanguagePackStore {
        val present = present.toMutableSet()
        val requests = mutableListOf<String>()
        var onDownload: suspend () -> Unit = {}

        override suspend fun downloaded(): Set<String> = present.toSet()
        override suspend fun download(language: String) {
            requests += language
            onDownload()
            present += language
        }
        override suspend fun delete(language: String) {
            present -= language
        }
    }

    private fun TestScope.packs(store: FakeStore) = LanguagePacks(store, backgroundScope, timeoutMs = 1_000)

    @Test
    fun `languages already on the phone are not downloaded`() = runTest {
        val store = FakeStore("ja")
        var announced = false
        assertTrue(packs(store).ensure(listOf("ja", "en")) { announced = true })
        assertFalse(announced)
        assertTrue(store.requests.isEmpty())
    }

    @Test
    fun `simultaneous requests share one download`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = FakeStore().apply { onDownload = { gate.await() } }
        val packs = packs(store)
        val first = async { packs.ensure(listOf("ja")) }
        val second = async { packs.ensure(listOf("ja", "es")) }
        runCurrent()
        assertEquals(PackStatus.DOWNLOADING, packs.statuses.value["ja"])
        gate.complete(Unit)
        assertTrue(first.await() && second.await())
        assertEquals(listOf("es", "ja"), store.requests.sorted())
        assertEquals(PackStatus.DOWNLOADED, packs.statuses.value["ja"])
    }

    @Test
    fun `a download outlives the subtitle that asked for it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = FakeStore().apply { onDownload = { gate.await() } }
        val packs = packs(store)
        val waiting = launch { packs.ensure(listOf("ko")) }
        runCurrent()
        waiting.cancel()
        gate.complete(Unit)
        runCurrent()
        assertEquals(PackStatus.DOWNLOADED, packs.statuses.value["ko"])
    }

    @Test
    fun `a failed download can be retried`() = runTest {
        val store = FakeStore().apply { onDownload = { throw IOException("offline") } }
        val packs = packs(store)
        assertFalse(packs.ensure(listOf("fr")))
        assertEquals(PackStatus.FAILED, packs.statuses.value["fr"])
        store.onDownload = {}
        assertTrue(packs.ensure(listOf("fr")))
        assertEquals(PackStatus.DOWNLOADED, packs.statuses.value["fr"])
    }

    @Test
    fun `a stalled download gives up`() = runTest {
        val store = FakeStore().apply { onDownload = { awaitCancellation() } }
        val packs = packs(store)
        assertFalse(packs.ensure(listOf("de")))
        assertEquals(PackStatus.FAILED, packs.statuses.value["de"])
    }

    @Test
    fun `a deleted language is downloaded again when needed`() = runTest {
        val store = FakeStore("hi")
        val packs = packs(store)
        packs.refresh()
        packs.delete("hi")
        runCurrent()
        assertNull(packs.statuses.value["hi"])
        assertTrue(packs.ensure(listOf("hi")))
        assertEquals(listOf("hi"), store.requests)
    }

    @Test
    fun `downloads list covers the catalog without English or duplicate Chinese`() {
        val tags = OnDeviceText.LANGUAGE_PACKS.map { it.tag }
        assertEquals(22, tags.size)
        assertEquals(tags.distinct(), tags)
        assertFalse("en" in tags)
        assertEquals("Chinese", OnDeviceText.LANGUAGE_PACKS.single { it.tag == "zh" }.name)
        assertFalse(OnDeviceText.LANGUAGE_PACKS.single { it.tag == "ru" }.readableOnScreen)
        assertEquals("Downloading Japanese… (one time, about 30 MB)", OnDeviceText.downloadingMessage(listOf("ja")))
    }

    @Test
    fun `download all fetches what is missing, two at a time`() = runTest {
        var running = 0
        var most = 0
        val store = FakeStore("ja").apply {
            onDownload = {
                most = maxOf(most, ++running)
                delay(100)
                running--
            }
        }
        val packs = packs(store)
        packs.downloadAll(listOf("ja", "es", "fr", "de", "ko"))
        runCurrent()
        assertEquals(2, packs.statuses.value.count { it.value == PackStatus.DOWNLOADING })
        assertEquals(2, packs.statuses.value.count { it.value == PackStatus.WAITING })
        advanceTimeBy(1_000)
        assertEquals(listOf("de", "es", "fr", "ko"), store.requests.sorted())
        assertEquals(2, most)
        assertTrue(packs.statuses.value.values.all { it == PackStatus.DOWNLOADED })
    }

    @Test
    fun `download all can be stopped, and stops by itself when a download fails`() = runTest {
        val store = FakeStore().apply { onDownload = { delay(100) } }
        val packs = packs(store)
        val languages = listOf("es", "fr", "de", "ko")
        packs.downloadAll(languages)
        runCurrent()
        packs.stopDownloadAll()
        advanceTimeBy(1_000)
        assertEquals("the two that had started are finished", setOf("es", "fr"), store.present)
        assertFalse(packs.statuses.value.containsValue(PackStatus.WAITING))

        store.onDownload = { throw IOException("offline") }
        packs.downloadAll(languages)
        advanceTimeBy(1_000)
        assertTrue("${store.requests}", store.requests.size <= 4)
        assertFalse(packs.statuses.value.containsValue(PackStatus.WAITING))
    }
}

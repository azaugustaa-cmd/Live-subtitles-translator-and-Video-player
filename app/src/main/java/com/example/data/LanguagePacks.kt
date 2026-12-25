package com.example.data

import android.util.Log
import com.example.core.OnDeviceText
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "LanguagePacks"
private const val DOWNLOAD_TIMEOUT_MS = 180_000L

/** More at once would slow each other down until they time out. */
private const val PARALLEL_DOWNLOADS = 2

/** [WAITING] languages are in the queue of [LanguagePacks.downloadAll]. */
enum class PackStatus { NOT_DOWNLOADED, WAITING, DOWNLOADING, DOWNLOADED, FAILED }

/** Where translation models are kept. Languages are ML Kit tags such as "ja". */
interface LanguagePackStore {
    suspend fun downloaded(): Set<String>
    suspend fun download(language: String)
    suspend fun delete(language: String)
}

/**
 * Tracks the offline translation models. The app and the overlay service use [shared], so a
 * language is only downloaded once however many of them ask for it.
 */
class LanguagePacks(
    private val store: LanguagePackStore,
    private val scope: CoroutineScope,
    private val timeoutMs: Long = DOWNLOAD_TIMEOUT_MS,
) {
    private val _statuses = MutableStateFlow<Map<String, PackStatus>>(emptyMap())

    /** Languages that are absent are not downloaded. */
    val statuses: StateFlow<Map<String, PackStatus>> = _statuses.asStateFlow()

    private val mutex = Mutex()

    @Volatile
    private var queue: Job? = null

    @Volatile
    private var hasListed = false
    private val downloads = mutableMapOf<String, Deferred<Boolean>>()

    /** Reloads what is on the phone; downloads in progress and failures keep their status. */
    suspend fun refresh() = mutex.withLock {
        try {
            val present = store.downloaded()
            hasListed = true
            _statuses.update { current ->
                current.filterValues { it != PackStatus.DOWNLOADED } +
                    present.associateWith { PackStatus.DOWNLOADED }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't list downloaded languages", e)
        }
    }

    /**
     * Waits until every language is on the phone, calling [onDownloading] with those that have to
     * be fetched. Returns false if any failed. Cancelling the wait doesn't stop the download.
     */
    suspend fun ensure(
        languages: Collection<String>,
        onDownloading: (List<String>) -> Unit = {},
    ): Boolean {
        if (missing(languages).isEmpty()) return true
        refresh()
        val missing = missing(languages)
        if (missing.isEmpty()) return true
        onDownloading(missing)
        return missing.map { start(it) }.awaitAll().all { it }
    }

    /** Whether every language is on the phone already; never downloads anything. */
    suspend fun areReady(languages: Collection<String>): Boolean {
        if (missing(languages).isEmpty()) return true
        if (!hasListed) refresh()
        return missing(languages).isEmpty()
    }

    fun download(language: String) {
        scope.launch { ensure(listOf(language)) }
    }

    /** Downloads what is missing, a few at a time. Stops at the first failure, as the rest would fail too. */
    fun downloadAll(languages: List<String>) {
        if (queue?.isActive == true) return
        queue = scope.launch {
            refresh()
            val waiting = missing(languages).filter { _statuses.value[it] != PackStatus.DOWNLOADING }
            _statuses.update { it + waiting.associateWith { PackStatus.WAITING } }
            val next = ArrayDeque(waiting)
            try {
                coroutineScope {
                    repeat(PARALLEL_DOWNLOADS) {
                        launch {
                            while (true) {
                                val language = synchronized(next) { next.removeFirstOrNull() } ?: break
                                if (!ensure(listOf(language))) synchronized(next) { next.clear() }
                            }
                        }
                    }
                }
            } finally {
                _statuses.update { all -> all.filterValues { it != PackStatus.WAITING } }
            }
        }
    }

    /** Languages that are being downloaded already are finished; the others are not started. */
    fun stopDownloadAll() {
        queue?.cancel()
    }

    fun delete(language: String) {
        scope.launch {
            mutex.withLock {
                if (language in downloads) return@withLock
                try {
                    store.delete(language)
                    _statuses.update { it - language }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't delete $language", e)
                }
            }
        }
    }

    private fun missing(languages: Collection<String>) = languages.filter {
        it != OnDeviceText.BUILT_IN_LANGUAGE && _statuses.value[it] != PackStatus.DOWNLOADED
    }

    private suspend fun start(language: String): Deferred<Boolean> = mutex.withLock {
        downloads.getOrPut(language) {
            _statuses.update { it + (language to PackStatus.DOWNLOADING) }
            scope.async { fetch(language) }
        }
    }

    private suspend fun fetch(language: String): Boolean {
        val succeeded = try {
            withTimeoutOrNull(timeoutMs) {
                store.download(language)
                true
            } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't download $language", e)
            false
        }
        mutex.withLock {
            downloads.remove(language)
            val status = if (succeeded) PackStatus.DOWNLOADED else PackStatus.FAILED
            _statuses.update { it + (language to status) }
        }
        return succeeded
    }

    companion object {
        val shared: LanguagePacks by lazy {
            LanguagePacks(MlKitLanguagePackStore(), CoroutineScope(SupervisorJob() + Dispatchers.Default))
        }
    }
}

private class MlKitLanguagePackStore : LanguagePackStore {
    private val manager by lazy { RemoteModelManager.getInstance() }

    private fun model(language: String) = TranslateRemoteModel.Builder(language).build()

    override suspend fun downloaded(): Set<String> =
        manager.getDownloadedModels(TranslateRemoteModel::class.java).await()
            .map { it.language }
            .toSet()

    override suspend fun download(language: String) {
        manager.download(model(language), DownloadConditions.Builder().build()).await()
    }

    override suspend fun delete(language: String) {
        manager.deleteDownloadedModel(model(language)).await()
    }
}

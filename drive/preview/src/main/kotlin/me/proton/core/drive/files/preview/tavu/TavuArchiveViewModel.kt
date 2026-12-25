// TAVU: the open archive of a preview page and everything unpacked from it, see TAVU_CHANGES.md.
package me.proton.core.drive.files.preview.tavu

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.proton.core.drive.base.domain.log.LogTag
import me.proton.core.drive.files.preview.R
import me.proton.core.util.kotlin.CoreLogger
import org.apache.commons.compress.MemoryLimitException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.minutes

enum class TavuArchiveStep { Closed, Opening, Password, Browsing, Failed }

data class TavuArchiveState(
    val step: TavuArchiveStep = TavuArchiveStep.Closed,
    val files: List<TavuArchiveEntry> = emptyList(),
    val folder: String = "",
    val isWeaklyEncrypted: Boolean = false,
    /** The file being unpacked. */
    val unpacking: TavuArchiveEntry? = null,
    val shown: TavuShownFile? = null,
    @StringRes val messageResId: Int? = null,
)

data class TavuShownFile(val entry: TavuArchiveEntry, val uri: Uri)

/**
 * Unpacked files live only in the app's private cache: one at a time, deleted when the user goes back
 * to the list, when the archive is closed (page left, 5 minutes in the background) and, after a crash,
 * at the next start ([deleteLeftovers]). The password is never stored.
 */
@HiltViewModel
class TavuArchiveViewModel @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
) : ViewModel() {

    private class Session(val folder: File) {
        val archive = File(folder, "archive")
        var reader: TavuArchiveReader? = null

        /** Held while files are read or written, so that closing never pulls them away. */
        val mutex = Mutex()
    }

    private val _state = MutableStateFlow(TavuArchiveState())
    val state: StateFlow<TavuArchiveState> = _state.asStateFlow()

    private var session: Session? = null
    private var job: Job? = null
    private var backgroundJob: Job? = null
    private var stoppedAt: Long? = null

    fun open(uri: Uri) {
        if (_state.value.step != TavuArchiveStep.Closed) return
        val session = Session(File(processFolder(appContext), UUID.randomUUID().toString())).also { session = it }
        _state.value = TavuArchiveState(step = TavuArchiveStep.Opening)
        run(session) {
            io(session) {
                session.folder.mkdirs()
                val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read archive")
                input.use { it.copyTo(session.archive) }
            }
            unlock(session, password = null)
        }
    }

    fun unlock(password: String) {
        val session = session ?: return
        if (_state.value.step != TavuArchiveStep.Password) return
        _state.value = TavuArchiveState(step = TavuArchiveStep.Opening)
        run(session) { unlock(session, password.toCharArray()) }
    }

    private suspend fun unlock(session: Session, password: CharArray?) {
        try {
            val reader = io(session) {
                openTavuArchive(session.archive, password).also { session.reader = it }
            }
            _state.value = TavuArchiveState(
                step = TavuArchiveStep.Browsing,
                files = reader.files,
                isWeaklyEncrypted = reader.isWeaklyEncrypted,
            )
        } catch (e: TavuArchivePasswordException) {
            _state.value = TavuArchiveState(
                step = TavuArchiveStep.Password,
                messageResId = R.string.tavu_archive_wrong_password.takeUnless { e.isMissing },
            )
        }
    }

    fun openFolder(folder: String) = _state.update { it.copy(folder = folder, messageResId = null) }

    fun showMessage(@StringRes messageResId: Int) = _state.update { it.copy(messageResId = messageResId) }

    fun show(entry: TavuArchiveEntry) {
        val session = session ?: return
        if (_state.value.step != TavuArchiveStep.Browsing) return
        _state.update { it.copy(unpacking = entry, messageResId = null) }
        // Never named after the entry: a crafted archive could point outside of our folder.
        val extension = entry.name.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(8)
        val file = File(session.folder, "${UUID.randomUUID()}.$extension")
        run(session) {
            var isShown = false
            try {
                io(session) { requireNotNull(session.reader).open(entry).use { it.copyTo(file) } }
                _state.update { it.copy(unpacking = null, shown = TavuShownFile(entry, Uri.fromFile(file))) }
                isShown = true
            } finally {
                if (!isShown) file.delete()
            }
        }
    }

    /** One step back: from the file (or its unpacking) to the list, from a folder to its parent. */
    fun back() {
        val state = _state.value
        if (state.shown != null || state.unpacking != null) {
            hideFile()
        } else {
            openFolder(state.folder.substringBeforeLast('/', ""))
        }
    }

    fun onRenderFailed(error: Throwable) {
        CoreLogger.w(LogTag.DEFAULT, error, "TAVU cannot show a file of an archive")
        hideFile(R.string.tavu_archive_cannot_show)
    }

    private fun hideFile(@StringRes messageResId: Int? = null) {
        job?.cancel()
        // A canceled unpacking deletes its own file.
        _state.value.shown?.uri?.path?.let { path -> cleanupScope.launch { File(path).delete() } }
        _state.update { it.copy(unpacking = null, shown = null, messageResId = messageResId) }
    }

    fun close() {
        job?.cancel()
        backgroundJob?.cancel()
        stoppedAt = null
        _state.value = TavuArchiveState()
        session?.let { session ->
            cleanupScope.launch {
                session.mutex.withLock {
                    runCatching { session.reader?.close() }
                    session.folder.deleteRecursively()
                }
            }
        }
        session = null
    }

    fun onStop() {
        stoppedAt = SystemClock.elapsedRealtime()
        backgroundJob?.cancel()
        backgroundJob = viewModelScope.launch {
            delay(BACKGROUND_LIMIT)
            close()
        }
    }

    /** Android may freeze the app in the background and the timer with it, so the time is checked here too. */
    fun onStart() {
        backgroundJob?.cancel()
        val stoppedAt = stoppedAt ?: return
        this.stoppedAt = null
        if (SystemClock.elapsedRealtime() - stoppedAt >= BACKGROUND_LIMIT.inWholeMilliseconds) close()
    }

    override fun onCleared() = close()

    private fun run(session: Session, block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure(session, e, e.messageResId)
            } catch (e: OutOfMemoryError) {
                onFailure(session, e, R.string.tavu_archive_too_large)
            }
        }
    }

    private fun onFailure(session: Session, error: Throwable, @StringRes messageResId: Int) {
        CoreLogger.w(LogTag.DEFAULT, error, "TAVU cannot read an archive")
        if (session !== this.session) return
        _state.update { state ->
            if (state.step == TavuArchiveStep.Browsing) {
                state.copy(unpacking = null, messageResId = messageResId)
            } else {
                TavuArchiveState(step = TavuArchiveStep.Failed, messageResId = messageResId)
            }
        }
    }

    private val Exception.messageResId: Int
        get() = when (this) {
            is TavuArchiveUnsupportedException -> R.string.tavu_archive_unsupported
            is MemoryLimitException -> R.string.tavu_archive_too_large
            else -> R.string.tavu_archive_damaged
        }

    private suspend fun <T> io(session: Session, block: suspend () -> T): T =
        withContext(Dispatchers.IO) { session.mutex.withLock { block() } }

    private suspend fun InputStream.copyTo(file: File) = file.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            val read = read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }

    companion object {
        private val BACKGROUND_LIMIT = 5.minutes

        /** Outlives the view model: cleaning up must not be cancelled with it. */
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val processId = UUID.randomUUID().toString()

        private fun rootFolder(context: Context) = File(context.cacheDir, "tavu_archive")
        private fun processFolder(context: Context) = File(rootFolder(context), processId)

        /** Deletes what a killed app left behind; files of this process are not touched. */
        fun deleteLeftovers(context: Context) {
            cleanupScope.launch {
                rootFolder(context).listFiles()?.filter { it.name != processId }?.forEach { it.deleteRecursively() }
            }
        }
    }
}

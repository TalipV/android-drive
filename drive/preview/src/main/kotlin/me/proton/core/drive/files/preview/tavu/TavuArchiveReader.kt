// TAVU: reads password-protected 7z and ZIP archives for the preview, see TAVU_CHANGES.md.
package me.proton.core.drive.files.preview.tavu

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream

/** A file inside an archive; [path] uses "/" and never starts with it. [size] is -1 when unknown. */
data class TavuArchiveEntry(val path: String, val size: Long) {
    val name: String get() = path.substringAfterLast('/')
}

/** One row of a folder inside the archive; [file] is null for a folder. */
data class TavuArchiveNode(val name: String, val path: String, val file: TavuArchiveEntry?)

class TavuArchivePasswordException(val isMissing: Boolean, cause: Throwable? = null) : IOException(cause)
class TavuArchiveUnsupportedException(message: String) : IOException(message)

/** Not thread-safe. */
interface TavuArchiveReader : Closeable {
    val files: List<TavuArchiveEntry>

    /** At least one file uses the old ZIP encryption (ZipCrypto), which can be broken. */
    val isWeaklyEncrypted: Boolean

    fun open(entry: TavuArchiveEntry): InputStream
}

/**
 * Opens [archive] and checks [password] on its first file, so a wrong one is reported here.
 * The type is read from the content, not from the file name.
 */
fun openTavuArchive(archive: File, password: CharArray?): TavuArchiveReader {
    val start = archive.inputStream().use { input -> ByteArray(4).also { input.read(it) } }
    val reader = when {
        start.contentEquals(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte())) -> SevenZipReader(archive, password)
        start[0] == 'P'.code.toByte() && start[1] == 'K'.code.toByte() -> ZipReader(archive, password)
        else -> throw TavuArchiveUnsupportedException("Neither 7z nor ZIP")
    }
    try {
        reader.files.firstOrNull { it.size != 0L }?.let { entry ->
            reader.open(entry).use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                var left = MAX_CHECKED_BYTES
                while (left > 0) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    left -= read
                }
            }
        }
    } catch (e: MemoryLimitException) {
        reader.close()
        throw e
    } catch (e: TavuArchivePasswordException) {
        reader.close()
        throw e
    } catch (e: PasswordRequiredException) {
        // A 7z whose file names are readable asks for the password only when a file is read.
        reader.close()
        throw TavuArchivePasswordException(isMissing = true, e)
    } catch (e: Exception) {
        reader.close()
        // Decrypting with a wrong password gives garbage, which fails in many different ways.
        throw if (password != null) TavuArchivePasswordException(isMissing = false, e) else e
    }
    return reader
}

/** What [folder] ("" for the top level) contains: folders first, then files, both by name. */
fun List<TavuArchiveEntry>.childrenOf(folder: String): List<TavuArchiveNode> {
    val prefix = if (folder.isEmpty()) "" else "$folder/"
    return filter { it.path.startsWith(prefix) }
        .map { entry ->
            val rest = entry.path.removePrefix(prefix)
            val name = rest.substringBefore('/')
            TavuArchiveNode(name, prefix + name, entry.takeIf { '/' !in rest })
        }
        .distinctBy { it.path to (it.file == null) }
        .sortedWith(compareBy<TavuArchiveNode> { it.file != null }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

private class SevenZipReader(archive: File, password: CharArray?) : TavuArchiveReader {
    private val sevenZ: SevenZFile = try {
        SevenZFile.builder()
            .setFile(archive)
            .setPassword(password)
            // The unpacker keeps its dictionary in memory; a clear error beats a crash of the app.
            .setMaxMemoryLimitKiB((Runtime.getRuntime().maxMemory() / 1024 / 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .get()
    } catch (e: PasswordRequiredException) {
        throw TavuArchivePasswordException(isMissing = true, e)
    } catch (e: MemoryLimitException) {
        throw e
    } catch (e: Exception) {
        throw if (password != null) TavuArchivePasswordException(isMissing = false, e) else e
    }
    private val entries: Map<TavuArchiveEntry, SevenZArchiveEntry> = sevenZ.entries
        .filter { !it.isDirectory && !it.isAntiItem && !it.name.isNullOrEmpty() }
        .associateBy { TavuArchiveEntry(it.name.toArchivePath(), it.size) }

    override val files = entries.keys.toList()
    override val isWeaklyEncrypted = false

    override fun open(entry: TavuArchiveEntry): InputStream = sevenZ.getInputStream(entries.getValue(entry))

    override fun close() = sevenZ.close()
}

private class ZipReader(archive: File, private val password: CharArray?) : TavuArchiveReader {
    private val zip = ZipFile(archive, password)
    private val headers: Map<TavuArchiveEntry, FileHeader> = zip.fileHeaders
        .filter { !it.isDirectory }
        .associateBy { TavuArchiveEntry(it.fileName.toArchivePath(), it.uncompressedSize) }

    override val files = headers.keys.sortedByDescending { headers.getValue(it).isEncrypted }
    override val isWeaklyEncrypted = headers.values.any {
        it.isEncrypted && it.encryptionMethod != EncryptionMethod.AES
    }

    override fun open(entry: TavuArchiveEntry): InputStream {
        val header = headers.getValue(entry)
        if (header.isEncrypted && password == null) throw TavuArchivePasswordException(isMissing = true)
        return zip.getInputStream(header)
    }

    override fun close() = zip.close()
}

private fun String.toArchivePath() = replace('\\', '/').removePrefix("./").trimStart('/')

private const val BUFFER_SIZE = 64 * 1024
private const val MAX_CHECKED_BYTES = 1024 * 1024

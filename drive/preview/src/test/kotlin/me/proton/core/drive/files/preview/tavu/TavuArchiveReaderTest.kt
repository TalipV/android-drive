package me.proton.core.drive.files.preview.tavu

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

class TavuArchiveReaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `7z with encrypted file names`() = check(archive(HIDDEN_NAMES))

    @Test
    fun `7z with readable file names`() = check(archive(READABLE_NAMES))

    @Test
    fun `zip with AES`() = check(zip(EncryptionMethod.AES))

    @Test
    fun `zip with the old encryption is reported as weak`() = check(zip(EncryptionMethod.ZIP_STANDARD), isWeak = true)

    @Test
    fun `other files are rejected`() {
        val file = folder.newFile().apply { writeText("no archive") }
        assertThrows(TavuArchiveUnsupportedException::class.java) { openTavuArchive(file, null) }
    }

    @Test
    fun `folders come first and are not repeated`() {
        val files = listOf("b.txt", "A/x/1", "A/x/2", "a.txt").map { TavuArchiveEntry(it, 1) }
        assertEquals(listOf("A", "a.txt", "b.txt"), files.childrenOf("").map { it.name })
        assertEquals(listOf("A/x"), files.childrenOf("A").map { it.path })
    }

    private fun check(file: File, isWeak: Boolean = false) {
        assertTrue(passwordError(file, null).isMissing)
        assertFalse(passwordError(file, "wrong").isMissing)
        openTavuArchive(file, PASSWORD.toCharArray()).use { reader ->
            assertEquals(isWeak, reader.isWeaklyEncrypted)
            val entry = reader.files.childrenOf("Ordner").single().file!!
            assertEquals("Ordner/geheim.txt", entry.path)
            repeat(2) { assertEquals(TEXT, reader.open(entry).use { it.readBytes().decodeToString() }) }
        }
    }

    private fun passwordError(file: File, password: String?) =
        assertThrows(TavuArchivePasswordException::class.java) { openTavuArchive(file, password?.toCharArray()) }

    private fun archive(base64: String) = folder.newFile().apply { writeBytes(Base64.getDecoder().decode(base64)) }

    private fun zip(method: EncryptionMethod): File = File(folder.root, "test.zip").also { file ->
        ZipFile(file, PASSWORD.toCharArray()).use { zip ->
            zip.addStream(TEXT.byteInputStream(), ZipParameters().apply {
                fileNameInZip = "Ordner/geheim.txt"
                isEncryptFiles = true
                encryptionMethod = method
            })
        }
    }

    // Made with 7-Zip: a folder "Ordner" with the file "geheim.txt".
    private companion object {
        const val PASSWORD = "GutesPw1"
        const val TEXT = "Geheim äöü"
        const val HIDDEN_NAMES = "N3q8ryccAARbr2GGoAAAAAAAAAA9AAAAAAAAAAo1Cy5HSY6EzpEYWcVl0ij2nlR9NQseSXkullC1/OcyD9sIq9NHSq" +
        "LSxfn8YiwuhGGR9GV5p6yjQp4S0iB4KbB7DtGsaQiHesgVTMZn3LMi35JR3jbDnI7Dvyc2LjgmQepn72f71m3EpGmW" +
        "qVGZtCKOsK0qqq4oYQrgrgQcV1Bwzea5jSZHcbQZwo4xIubeb2z/F//ijwkBj711elMUw/K6S45fFwYgAQmAgAAHCw" +
        "EAAiQG8QcBElMPtHIXkqq7es4limBPxPiWOSMDAQEFXQAQAAABAAx7gJYKAXL+MlIAAA=="
        const val READABLE_NAMES = "N3q8ryccAARKzj9rmQAAAAAAAAAhAAAAAAAAADR1CmgauHrzx4U8HucsLUxHaB+SdTHZyVoUz2i8dl6nzZqPhwAAgT" +
        "MHrg/QDrA8nzkQnJ+m1TPasi6w6cRP8jrmf7qHTL9n8wBS2Fk2jODZHqNwXWOiESP5JQt+FiTXJT5/tzObx/FyT5qE" +
        "tIw67cGSTV4gwtxhnnA5moXQb0Fj47w5yTsqqIUuMXVuljcrkSZdpXPfI5lnsjU+AAAXBiABCXkABwsBAAEjAwEBBV" +
        "0AEAAADICWCgHl7g7HAAA="
    }
}

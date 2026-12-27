package fr.tzimmer.indexnotes.data.crypto

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class BackupStreamTest {
  private val password = "mot de passe solide"
  private val piece = 1024 * 1024

  private fun seal(data: ByteArray) =
    ByteArrayOutputStream()
      .also {
        BackupCrypto.seal(ByteArrayInputStream(data), it, password)
      }.toByteArray()

  private fun open(
    sealed: ByteArray,
    with: String = password,
  ): ByteArray? {
    val output = ByteArrayOutputStream()
    return if (BackupCrypto.open(ByteArrayInputStream(sealed), output, with)) output.toByteArray() else null
  }

  @Test
  fun `any size comes back the same, at the limits of the pieces too`() {
    for (size in listOf(0, 1, 1000, piece - 1, piece, piece + 1, 2 * piece, 2 * piece + 7)) {
      val data = Random(size).nextBytes(size)
      val sealed = seal(data)
      assertTrue(BackupCrypto.isEncrypted(sealed))
      assertArrayEquals(data, open(sealed), "size $size")
    }
  }

  @Test
  fun `a wrong password, a cut, a swap or a change is refused`() {
    val data = Random(1).nextBytes(2 * piece + 500)
    val sealed = seal(data)
    val header = sealed.indexOf('\n'.code.toByte()) + 1
    val sealedPiece = piece + 16

    assertFalse(open(sealed, "autre mot de passe") != null)
    // cut exactly between two pieces
    assertFalse(open(sealed.copyOf(header + 2 * sealedPiece)) != null)
    assertFalse(open(sealed.copyOf(sealed.size - 3)) != null)
    val swapped =
      sealed.copyOfRange(0, header) + sealed.copyOfRange(header + sealedPiece, header + 2 * sealedPiece) +
        sealed.copyOfRange(header, header + sealedPiece) + sealed.copyOfRange(header + 2 * sealedPiece, sealed.size)
    assertFalse(open(swapped) != null)
    val changed = sealed.copyOf().also { it[header + 10] = (it[header + 10] + 1).toByte() }
    assertFalse(open(changed) != null)
  }

  @Test
  fun `the backups of the earlier versions still open`() {
    val data = "PK une ancienne sauvegarde".toByteArray()
    assertArrayEquals(data, open(BackupCrypto.seal(data, password)))
  }
}

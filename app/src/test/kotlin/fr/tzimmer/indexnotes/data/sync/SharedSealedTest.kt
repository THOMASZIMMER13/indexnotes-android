package fr.tzimmer.indexnotes.data.sync

import fr.tzimmer.indexnotes.data.crypto.SharedCrypto
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SharedSealedTest {
  private val thomas = SharedCrypto.newKeyPair()
  private val camille = SharedCrypto.newKeyPair()
  private val stranger = SharedCrypto.newKeyPair()
  private val key = SharedCrypto.newFolderKey()

  private fun member(
    device: String,
    email: String,
    pair: fr.tzimmer.indexnotes.data.crypto.DeviceKeyPair,
  ) = SharedMember(device, email, SharedCrypto.encode(pair.publicKey))

  @Test
  fun `waiting devices of people with access receive the key, others nothing`() {
    val members =
      listOf(
        member("t1", "thomas@example.com", thomas).copy(wrapped = SharedCrypto.wrapFor(thomas.publicKey, key), keyVersion = 1),
        member("m1", "Camille@Example.com", camille),
        member("x1", "intrus@example.com", stranger),
      )

    val result = wrapWaiting(members, key, 1, setOf("thomas@example.com", "camille@example.com"))

    assertEquals(members[0], result[0])
    assertArrayEquals(key, SharedCrypto.unwrap(camille, requireNotNull(result[1].wrapped)))
    assertEquals(1, result[1].keyVersion)
    assertNull(result[2].wrapped)
  }

  @Test
  fun `after someone loses access, a new key goes to the others only`() {
    val newKey = SharedCrypto.newFolderKey()
    val members =
      listOf(
        member("t1", "thomas@example.com", thomas).copy(wrapped = "ancienne", keyVersion = 1),
        member("m1", "camille@example.com", camille).copy(wrapped = "ancienne", keyVersion = 1),
      )

    val result = rotateMembers(members, "CAMILLE@example.com", newKey, 2)

    assertEquals(listOf("t1"), result.map { it.device })
    assertEquals(2, result[0].keyVersion)
    assertArrayEquals(newKey, SharedCrypto.unwrap(thomas, requireNotNull(result[0].wrapped)))
  }

  @Test
  fun `an invalid public key does not keep the others from receiving theirs`() {
    // 32 zero bytes: accepted as a key, refused by the exchange
    val broken = SharedMember("b1", "camille@example.com", SharedCrypto.encode(ByteArray(SharedCrypto.KEY_BYTES)))
    val result = wrapWaiting(listOf(broken, member("m1", "camille@example.com", camille)), key, 1, setOf("camille@example.com"))

    assertNull(result[0].wrapped)
    assertArrayEquals(key, SharedCrypto.unwrap(camille, requireNotNull(result[1].wrapped)))
    assertNull(rotateMembers(listOf(broken.copy(wrapped = "x", keyVersion = 1)), "autre@example.com", key, 2)[0].wrapped)
  }
}

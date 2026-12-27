package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.JsonClass
import fr.tzimmer.indexnotes.data.crypto.SharedCrypto

/**
 * A device taking part in an encrypted shared folder: whose it is ([email]), its public key, and
 * the folder key wrapped for it ([wrapped], for the key of [keyVersion]); null while it waits.
 */
@JsonClass(generateAdapter = true)
data class SharedMember(
  val device: String,
  val email: String,
  val publicKey: String,
  val wrapped: String? = null,
  val keyVersion: Int = 0,
)

/** An encrypted shared folder: the devices with their wrapped keys, then the sealed content. */
@JsonClass(generateAdapter = true)
data class SharedSealedFile(
  val format: Int = ENVELOPE_FORMAT,
  val kind: String = SEALED_SHARE_KIND,
  val rootId: String,
  val keyVersion: Int,
  val members: List<SharedMember>,
  val payload: String,
)

const val SEALED_SHARE_KIND = "shared-sealed"

/** The member waits for the current key. */
fun SharedMember.waiting(keyVersion: Int) = wrapped == null || this.keyVersion != keyVersion

/**
 * The current folder key wrapped for every waiting device whose account is among the people the
 * folder is shared with ([allowed], addresses in lower case). A device of someone else, written
 * in the file by anyone, gets nothing.
 */
fun wrapWaiting(
  members: List<SharedMember>,
  key: ByteArray,
  keyVersion: Int,
  allowed: Set<String>,
): List<SharedMember> =
  members.map { member ->
    if (member.waiting(keyVersion).not() || member.email.lowercase() !in allowed) return@map member
    val publicKey = SharedCrypto.decode(member.publicKey)?.takeIf { it.size == SharedCrypto.KEY_BYTES } ?: return@map member
    // a key that no real device can have: this entry waits, the others are served
    val wrapped = SharedCrypto.wrapFor(publicKey, key) ?: return@map member
    member.copy(wrapped = wrapped, keyVersion = keyVersion)
  }

/**
 * A new folder key after someone lost access: their devices leave the file, every other device
 * receives the new key. Copies of the old file they may have kept do not open what comes next.
 */
fun rotateMembers(
  members: List<SharedMember>,
  removedEmail: String,
  newKey: ByteArray,
  newVersion: Int,
): List<SharedMember> =
  members
    .filterNot { it.email.equals(removedEmail, ignoreCase = true) }
    .map { member ->
      val publicKey = SharedCrypto.decode(member.publicKey)?.takeIf { it.size == SharedCrypto.KEY_BYTES }
      // a device never accepted (no key yet) stays waiting: it gets the key only once allowed
      val wrapped = if (member.wrapped == null || publicKey == null) null else SharedCrypto.wrapFor(publicKey, newKey)
      if (wrapped == null) member.copy(wrapped = null) else member.copy(wrapped = wrapped, keyVersion = newVersion)
    }

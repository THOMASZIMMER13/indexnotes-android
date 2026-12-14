package fr.tzimmer.indexnotes.data.sync

import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonEncodingException
import com.squareup.moshi.Moshi
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** The SHA-256 of a text, in hexadecimal, as Drive gives it for its files. */
fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

/** The format written when "Nouveau format Drive" is on. */
const val ENVELOPE_FORMAT = 2

/** A payload sealed with the vault key (AES-256-GCM, bound to the item id). */
const val VAULT_ALG = "A256GCM"
const val VAULT_KEY_ID = "vault"

/** How the encrypted payload of a format 2 file was sealed. */
@JsonClass(generateAdapter = true)
data class EnvelopeEncryption(
  val alg: String,
  val keyId: String,
)

/**
 * A file of format 2: a header that says what it holds, then the item itself ([payload]), as
 * JSON text or, when [enc] is set, encrypted. Format 1 files are the item JSON alone.
 */
@JsonClass(generateAdapter = true)
data class SyncEnvelope(
  val format: Int,
  val kind: String,
  val id: String,
  val updatedAt: Long,
  val sha256: String? = null,
  val enc: EnvelopeEncryption? = null,
  val payload: String,
)

/** Reads both formats: the app understands format 2 before it starts writing it (lot 4). */
@Singleton
class EnvelopeReader
  @Inject
  constructor(
    moshi: Moshi,
  ) {
    private val adapter = moshi.adapter(SyncEnvelope::class.java)

    /**
     * The item JSON of a file: the file itself in format 1, the payload in format 2. Null for a
     * newer format, an encrypted envelope (not readable yet) or a payload whose SHA-256 is wrong.
     */
    fun unwrap(
      file: String,
      decrypt: ((id: String, sealed: String) -> String?)? = null,
    ): String? {
      if (FORMAT_FIELD.containsMatchIn(file).not()) return file
      val envelope =
        try {
          adapter.fromJson(file)
        } catch (error: JsonDataException) {
          return file
        } catch (error: JsonEncodingException) {
          return file
        } ?: return file
      if (envelope.format > SUPPORTED) return null
      if (envelope.sha256 != null && envelope.sha256 != sha256Hex(envelope.payload)) return null
      val enc = envelope.enc ?: return envelope.payload
      // sealed with the vault key: opened only with it, for the item it was sealed for
      if (enc.alg != VAULT_ALG || enc.keyId != VAULT_KEY_ID || decrypt == null) return null
      return decrypt(envelope.id, envelope.payload)
    }

    /** A format 2 file whose payload is encrypted. */
    fun isSealed(file: String): Boolean =
      FORMAT_FIELD.containsMatchIn(file) &&
        runCatching { adapter.fromJson(file)?.enc != null }.getOrDefault(false)

    /** The text of a format 2 file. */
    fun write(envelope: SyncEnvelope): String = adapter.toJson(envelope)

    private companion object {
      const val SUPPORTED = 2
      val FORMAT_FIELD = Regex("\"format\"\\s*:\\s*\\d")
    }
  }

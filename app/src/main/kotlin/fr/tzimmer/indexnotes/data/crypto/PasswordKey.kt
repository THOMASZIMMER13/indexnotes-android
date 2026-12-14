package fr.tzimmer.indexnotes.data.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/**
 * A key made from a password or a recovery code with Argon2id: slow and memory-hungry on
 * purpose, so that trying passwords one after the other costs an attacker a lot.
 */
data class Argon2Settings(
  val memoryKiB: Int = MEMORY_KIB,
  val iterations: Int = ITERATIONS,
  val parallelism: Int = PARALLELISM,
) {
  /** "19456.2.1", written next to the salt so that the settings can change later. */
  fun encode(): String = "$memoryKiB.$iterations.$parallelism"

  companion object {
    // the minimum recommended by OWASP for Argon2id: 19 MiB, 2 passes, 1 lane
    const val MEMORY_KIB = 19_456
    const val ITERATIONS = 2
    const val PARALLELISM = 1

    // what a file may ask for: a damaged or forged file must not freeze the phone
    private const val MAX_MEMORY_KIB = 262_144
    private const val MAX_ITERATIONS = 10
    private const val MAX_PARALLELISM = 4

    fun decode(
      memory: String,
      iterations: String,
      parallelism: String,
    ): Argon2Settings? {
      val settings =
        Argon2Settings(
          memoryKiB = memory.toIntOrNull() ?: return null,
          iterations = iterations.toIntOrNull() ?: return null,
          parallelism = parallelism.toIntOrNull() ?: return null,
        )
      val sane =
        settings.memoryKiB in 8..MAX_MEMORY_KIB &&
          settings.iterations in 1..MAX_ITERATIONS &&
          settings.parallelism in 1..MAX_PARALLELISM
      return settings.takeIf { sane }
    }
  }
}

object PasswordKey {
  const val KEY_BYTES = 32

  fun derive(
    secret: String,
    salt: ByteArray,
    settings: Argon2Settings = Argon2Settings(),
  ): ByteArray {
    val parameters =
      Argon2Parameters
        .Builder(Argon2Parameters.ARGON2_id)
        .withVersion(Argon2Parameters.ARGON2_VERSION_13)
        .withMemoryAsKB(settings.memoryKiB)
        .withIterations(settings.iterations)
        .withParallelism(settings.parallelism)
        .withSalt(salt)
        .build()
    val generator = Argon2BytesGenerator().apply { init(parameters) }
    val key = ByteArray(KEY_BYTES)
    generator.generateBytes(secret.toByteArray(Charsets.UTF_8), key)
    return key
  }
}

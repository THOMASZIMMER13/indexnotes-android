package fr.tzimmer.indexnotes.data.whisper

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WhisperAudioTest {
  @Test
  fun `two channels are mixed into one, already at 16 kHz`() {
    val input = shortArrayOf(16_384, 0, -16_384, -16_384)

    val output = toWhisperInput(input, WHISPER_RATE, 2)

    assertEquals(2, output.size)
    assertEquals(0.25f, output[0], 0.0001f)
    assertEquals(-0.5f, output[1], 0.0001f)
  }

  @Test
  fun `48 kHz becomes 16 kHz, one sample in three`() {
    val input = ShortArray(48_000) { (it % 3 * 1000).toShort() }

    val output = toWhisperInput(input, 48_000, 1)

    assertEquals(16_000, output.size)
    assertEquals(0f, output[0], 0.0001f)
    assertEquals(0f, output[100], 0.0001f)
  }

  @Test
  fun `8 kHz becomes 16 kHz, a sample between each two`() {
    val output = toWhisperInput(shortArrayOf(0, 3_276), 8_000, 1)

    assertEquals(4, output.size)
    assertEquals(0.05f, output[1], 0.001f)
  }

  /** Loud everywhere, but silent for half a second at [silences] (in seconds). */
  private fun speech(
    rate: Int,
    seconds: Int,
    vararg silences: Double,
  ) = ShortArray(rate * seconds) { index ->
    val at = index.toDouble() / rate
    if (silences.any { at >= it && at < it + 0.5 }) {
      0
    } else if (index % 2 == 0) {
      8_000
    } else {
      -8_000
    }
  }

  @Test
  fun `a long sound is cut where nobody speaks, without losing anything`() {
    val rate = 16_000
    val blocks = SoundBlocks(rate, channels = 1, seconds = 20)
    val sizes = mutableListOf<Int>()
    for (sample in speech(rate, 50, 14.0, 33.0)) {
      blocks.add(sample)
      blocks.next()?.let { sizes += it.size }
    }
    blocks.rest()?.let { sizes += it.size }

    assertEquals(3, sizes.size)
    assertEquals(50 * rate, sizes.sum())
    assertEquals(14.25, sizes[0].toDouble() / rate, 0.2)
    assertEquals(33.25, (sizes[0] + sizes[1]).toDouble() / rate, 0.2)
    assertEquals(null, blocks.rest())
  }

  @Test
  fun `two channels are mixed as they come`() {
    val blocks = SoundBlocks(WHISPER_RATE, channels = 2, seconds = 1)
    listOf<Short>(16_384, 0, -16_384, -16_384).forEach { blocks.add(it) }

    assertEquals(listOf(0.25f, -0.5f), blocks.rest()?.toList())
  }

  @Test
  fun `a sound without any silence is still cut`() {
    val loud = ShortArray(1_000) { 5_000 }
    val cut = quietestCut(loud, loud.size, from = 500, window = 100)
    assertEquals(true, cut in 500..1_000)
  }
}

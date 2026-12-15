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
}

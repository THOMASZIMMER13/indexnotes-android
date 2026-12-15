package fr.tzimmer.indexnotes.data.whisper

/** Whisper listens to 16 000 samples a second, on one channel. */
const val WHISPER_RATE = 16_000

private const val SHORT_SCALE = 32_768f

/**
 * Decoded 16-bit samples ([channels] interleaved, at [rate] a second) made ready for Whisper:
 * the channels mixed into one, brought to 16 kHz (linear interpolation), between -1 and 1.
 */
fun toWhisperInput(
  samples: ShortArray,
  rate: Int,
  channels: Int,
): FloatArray {
  require(rate > 0 && channels > 0)
  val frames = samples.size / channels
  val mono =
    FloatArray(frames) { frame ->
      var sum = 0f
      for (channel in 0 until channels) sum += samples[frame * channels + channel]
      sum / channels / SHORT_SCALE
    }
  if (rate == WHISPER_RATE || frames == 0) return mono
  val length = (frames.toLong() * WHISPER_RATE / rate).toInt()
  val step = rate.toDouble() / WHISPER_RATE
  return FloatArray(length) { index ->
    val position = index * step
    val left = position.toInt().coerceAtMost(frames - 1)
    val right = (left + 1).coerceAtMost(frames - 1)
    val fraction = (position - left).toFloat()
    mono[left] + (mono[right] - mono[left]) * fraction
  }
}

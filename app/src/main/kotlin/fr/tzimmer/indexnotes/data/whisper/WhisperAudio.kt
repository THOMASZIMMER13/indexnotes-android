package fr.tzimmer.indexnotes.data.whisper

import kotlin.math.abs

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

/**
 * Samples gathered as they are decoded (channels mixed into one), given back in blocks of about
 * [seconds], each cut at the quietest moment of its last [SEARCH_SECONDS]: no word is cut in two.
 */
class SoundBlocks(
  private val rate: Int,
  private val channels: Int,
  seconds: Int,
) {
  private val limit = rate * seconds
  private var data = ShortArray(FIRST_SIZE)
  private var size = 0
  private var sum = 0
  private var channel = 0

  fun add(sample: Short) {
    sum += sample
    channel++
    if (channel < channels) return
    if (size == data.size) data = data.copyOf(size * 2)
    data[size++] = (sum / channels).toShort()
    sum = 0
    channel = 0
  }

  /** A whole block, or null while there is not enough sound yet. */
  fun next(): FloatArray? {
    if (size < limit) return null
    val cut = quietestCut(data, size, from = maxOf(0, size - rate * SEARCH_SECONDS), window = rate / WINDOWS_PER_SECOND)
    val block = toWhisperInput(data.copyOf(cut), rate, 1)
    data.copyInto(data, 0, cut, size)
    size -= cut
    return block
  }

  /** What remains at the end; null when there is nothing. */
  fun rest(): FloatArray? = if (size == 0) null else toWhisperInput(data.copyOf(size), rate, 1).also { size = 0 }

  private companion object {
    const val FIRST_SIZE = 1 shl 16
    const val SEARCH_SECONDS = 10
    const val WINDOWS_PER_SECOND = 5
  }
}

/** The middle of the quietest [window] of [samples], between [from] and [size]. */
fun quietestCut(
  samples: ShortArray,
  size: Int,
  from: Int,
  window: Int,
): Int {
  var best = size
  var lowest = Long.MAX_VALUE
  var start = from
  while (start + window <= size) {
    var energy = 0L
    for (index in start until start + window) energy += abs(samples[index].toInt())
    if (energy < lowest) {
      lowest = energy
      best = start + window / 2
    }
    start += maxOf(1, window / 2)
  }
  return best.coerceIn(1, size)
}

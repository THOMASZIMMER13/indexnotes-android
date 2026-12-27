package fr.tzimmer.indexnotes.data.whisper

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

private const val TIMEOUT_US = 10_000L
private const val ALL = 100

/**
 * The sound of a file (any audio format Android reads), ready for Whisper, given to [consume] in
 * pieces of about [seconds] with the percentage read so far.
 */
internal suspend fun readBlocks(
  audio: File,
  seconds: Int,
  consume: suspend (FloatArray, Int) -> Unit,
) {
  val extractor = MediaExtractor()
  try {
    extractor.setDataSource(audio.path)
    val track =
      (0 until extractor.trackCount).firstOrNull {
        extractor
          .getTrackFormat(it)
          .getString(MediaFormat.KEY_MIME)
          .orEmpty()
          .startsWith("audio/")
      } ?: throw IOException("No audio")
    extractor.selectTrack(track)
    val format = extractor.getTrackFormat(track)
    val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME).orEmpty())
    try {
      codec.configure(format, null, null, 0)
      codec.start()
      decode(extractor, codec, format, duration, seconds, consume)
    } finally {
      codec.release()
    }
  } finally {
    extractor.release()
  }
}

private suspend fun decode(
  extractor: MediaExtractor,
  codec: MediaCodec,
  format: MediaFormat,
  duration: Long,
  seconds: Int,
  consume: suspend (FloatArray, Int) -> Unit,
) {
  var blocks = SoundBlocks(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), seconds)
  val info = MediaCodec.BufferInfo()
  var inputDone = false
  var at = 0L
  while (true) {
    if (inputDone.not()) {
      val index = codec.dequeueInputBuffer(TIMEOUT_US)
      if (index >= 0) {
        val buffer = requireNotNull(codec.getInputBuffer(index))
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) {
          codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
          inputDone = true
        } else {
          codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
          extractor.advance()
        }
      }
    }
    val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)
    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
      val actual = codec.outputFormat
      // comes before the first samples: nothing has been gathered yet
      blocks = SoundBlocks(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE), actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT), seconds)
    } else if (out >= 0) {
      val buffer = requireNotNull(codec.getOutputBuffer(out))
      buffer.position(info.offset)
      buffer.limit(info.offset + info.size)
      val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
      while (shorts.hasRemaining()) blocks.add(shorts.get())
      at = info.presentationTimeUs
      codec.releaseOutputBuffer(out, false)
      while (true) {
        val block = blocks.next() ?: break
        consume(block, if (duration > 0) (at * ALL / duration).toInt().coerceIn(0, ALL - 1) else 0)
      }
      if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
    }
  }
  blocks.rest()?.let { consume(it, ALL) }
}

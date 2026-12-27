package fr.tzimmer.indexnotes.data.whisper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The same native functions as the app's WhisperNative, on the CI's computer: a real model writes
 * out a real recording through the bridge of the app (whisper_jni.c).
 */
public final class WhisperNative {
  private static final int WAV_HEADER = 44;

  public native long load(String path);

  public native byte[] transcribe(long handle, float[] samples, String language, int threads);

  public native void free(long handle);

  public native void cancel();

  public static void main(String[] args) throws IOException, InterruptedException {
    System.load(args[0]);
    WhisperNative whisper = new WhisperNative();
    long handle = whisper.load(args[1]);
    if (handle == 0) throw new IllegalStateException("Model not loaded");
    float[] samples = wav(Path.of(args[2]));

    for (String language : new String[] {"en", "auto"}) {
      String text = new String(whisper.transcribe(handle, samples, language, 2), StandardCharsets.UTF_8).toLowerCase();
      System.out.println(language + ": " + text);
      if (!text.contains("your country")) throw new IllegalStateException("Unexpected text");
    }

    // told to stop from another thread, it gives nothing back and can start again
    Thread stopper = new Thread(() -> {
      try {
        Thread.sleep(150);
      } catch (InterruptedException ignored) {
        return;
      }
      whisper.cancel();
    });
    stopper.start();
    byte[] stopped = whisper.transcribe(handle, samples, "en", 1);
    stopper.join();
    System.out.println("cancelled: " + (stopped == null));
    if (whisper.transcribe(handle, samples, "en", 2) == null) throw new IllegalStateException("Does not start again");
    whisper.free(handle);
  }

  private static float[] wav(Path path) throws IOException {
    ByteBuffer data = ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
    float[] samples = new float[(data.limit() - WAV_HEADER) / 2];
    for (int i = 0; i < samples.length; i++) samples[i] = data.getShort(WAV_HEADER + 2 * i) / 32768f;
    return samples;
  }
}

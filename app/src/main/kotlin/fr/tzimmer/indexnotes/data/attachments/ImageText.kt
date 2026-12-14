package fr.tzimmer.indexnotes.data.attachments

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The text of a photo (a letter, a label, a page), read on the phone itself by ML Kit: nothing
 * leaves the phone.
 */
@Singleton
class ImageText
  @Inject
  constructor(
    @ApplicationContext private val context: Context,
  ) {
    suspend fun read(image: File): String {
      val input = InputImage.fromFilePath(context, Uri.fromFile(image))
      val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
      return try {
        suspendCancellableCoroutine { continuation ->
          recognizer
            .process(input)
            .addOnSuccessListener { result -> continuation.resume(result.text) }
            .addOnFailureListener { error -> continuation.resumeWithException(error) }
        }
      } finally {
        recognizer.close()
      }
    }
  }

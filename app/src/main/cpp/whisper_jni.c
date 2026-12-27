// The bridge between IndexNotes (Kotlin) and whisper.cpp: load a model, transcribe 16 kHz mono
// samples, free the model. The text comes back as UTF-8 bytes, decoded on the Kotlin side.
#include <jni.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include "whisper.h"

// set from another thread to stop the transcription under way
static atomic_bool cancelled = false;

static bool must_stop(void *data) {
    (void) data;
    return atomic_load(&cancelled);
}

JNIEXPORT void JNICALL
Java_fr_tzimmer_indexnotes_data_whisper_WhisperNative_cancel(JNIEnv *env, jobject thiz) {
    atomic_store(&cancelled, true);
}

JNIEXPORT jlong JNICALL
Java_fr_tzimmer_indexnotes_data_whisper_WhisperNative_load(JNIEnv *env, jobject thiz, jstring path) {
    const char *model = (*env)->GetStringUTFChars(env, path, NULL);
    struct whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    struct whisper_context *context = whisper_init_from_file_with_params(model, params);
    (*env)->ReleaseStringUTFChars(env, path, model);
    return (jlong) context;
}

JNIEXPORT jbyteArray JNICALL
Java_fr_tzimmer_indexnotes_data_whisper_WhisperNative_transcribe(
        JNIEnv *env, jobject thiz, jlong handle, jfloatArray samples, jstring language, jint threads) {
    struct whisper_context *context = (struct whisper_context *) handle;
    if (context == NULL) return NULL;

    const char *lang = (*env)->GetStringUTFChars(env, language, NULL);
    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.language = lang;
    params.translate = false;
    params.no_timestamps = true;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.suppress_blank = true;
    atomic_store(&cancelled, false);
    params.abort_callback = must_stop;
    params.abort_callback_user_data = NULL;

    jsize count = (*env)->GetArrayLength(env, samples);
    jfloat *audio = (*env)->GetFloatArrayElements(env, samples, NULL);
    int failed = whisper_full(context, params, audio, count);
    (*env)->ReleaseFloatArrayElements(env, samples, audio, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, language, lang);
    if (failed != 0) return NULL;

    // every segment, one after the other
    int segments = whisper_full_n_segments(context);
    size_t total = 0;
    for (int i = 0; i < segments; i++) total += strlen(whisper_full_get_segment_text(context, i));
    char *text = malloc(total + 1);
    if (text == NULL) return NULL;
    text[0] = '\0';
    for (int i = 0; i < segments; i++) strcat(text, whisper_full_get_segment_text(context, i));

    jbyteArray result = (*env)->NewByteArray(env, (jsize) total);
    (*env)->SetByteArrayRegion(env, result, 0, (jsize) total, (const jbyte *) text);
    free(text);
    return result;
}

JNIEXPORT void JNICALL
Java_fr_tzimmer_indexnotes_data_whisper_WhisperNative_free(JNIEnv *env, jobject thiz, jlong handle) {
    struct whisper_context *context = (struct whisper_context *) handle;
    if (context != NULL) whisper_free(context);
}

#include <jni.h>

#include <atomic>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "whisper.h"

namespace {
struct Job {
  JNIEnv* env;
  jobject listener;
  jmethodID progress;  // boolean onProgress(int): false asks to stop
  std::atomic<bool> stop{false};
};
std::atomic<bool> loaded{false};
}  // namespace

#define NATIVE(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_androedit_media_NativeCaptions_##name

// Returns one line per word: start and end in milliseconds, then the text, separated by tabs.
NATIVE(jbyteArray, transcribe)(JNIEnv* env, jobject, jstring libraryDir, jstring modelPath, jfloatArray audio, jstring language, jboolean toEnglish, jint threads, jobject listener) {
  auto fail = [&](const char* message) -> jbyteArray {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
    return nullptr;
  };
  if (!loaded.exchange(true)) {
    const char* dir = env->GetStringUTFChars(libraryDir, nullptr);
    ggml_backend_load_all_from_path(dir);
    env->ReleaseStringUTFChars(libraryDir, dir);
  }
  const char* path = env->GetStringUTFChars(modelPath, nullptr);
  whisper_context_params cp = whisper_context_default_params();
  cp.use_gpu = false;
  whisper_context* ctx = whisper_init_from_file_with_params(path, cp);
  env->ReleaseStringUTFChars(modelPath, path);
  if (!ctx) return fail("The speech model couldn't be opened.");

  const char* lang = env->GetStringUTFChars(language, nullptr);
  std::string langCopy = lang;
  env->ReleaseStringUTFChars(language, lang);
  Job job{env, listener, env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(I)Z")};

  whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
  p.n_threads = threads;
  p.language = langCopy.c_str();
  p.translate = toEnglish;
  p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
  p.token_timestamps = true;  // word timings
  p.max_len = 1;
  p.split_on_word = true;
  p.no_context = true;        // avoids getting stuck repeating a line
  p.suppress_nst = true;
  p.progress_callback_user_data = &job;
  p.progress_callback = [](whisper_context*, whisper_state*, int percent, void* data) {
    Job* j = static_cast<Job*>(data);
    if (!j->env->CallBooleanMethod(j->listener, j->progress, percent)) j->stop = true;
  };
  p.abort_callback_user_data = &job;
  p.abort_callback = [](void* data) { return static_cast<Job*>(data)->stop.load(); };

  jsize n = env->GetArrayLength(audio);
  std::vector<float> pcm(static_cast<size_t>(n));
  env->GetFloatArrayRegion(audio, 0, n, pcm.data());
  int rc = whisper_full(ctx, p, pcm.data(), n);
  std::string out;
  if (rc == 0) {
    for (int i = 0; i < whisper_full_n_segments(ctx); i++) {
      std::string text = whisper_full_get_segment_text(ctx, i);
      for (char& c : text) if (c == '\t' || c == '\n') c = ' ';
      out += std::to_string(whisper_full_get_segment_t0(ctx, i) * 10) + '\t' + std::to_string(whisper_full_get_segment_t1(ctx, i) * 10) + '\t' + text + '\n';
    }
  }
  whisper_free(ctx);
  if (job.stop) return env->NewByteArray(0);
  if (rc != 0) return fail("Speech recognition stopped unexpectedly.");
  // Bytes rather than a Java string, because the text can hold characters outside JNI's modified UTF-8.
  jbyteArray result = env->NewByteArray(static_cast<jsize>(out.size()));
  env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
  return result;
}

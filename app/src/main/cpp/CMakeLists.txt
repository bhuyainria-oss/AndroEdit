cmake_minimum_required(VERSION 3.22.1)
project(androedit C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)
# ncnn (BSD 3-clause) runs the small picture model for Clean up. These are its own published builds.
FetchContent_Declare(ncnnpack
  URL https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android.zip
  URL_HASH SHA256=62a9edb493ceb42a5c9cbf2d3a79b3f44bff06c625134ffb64d183dcc42c25fc)
FetchContent_MakeAvailable(ncnnpack)
set(ncnn_DIR ${ncnnpack_SOURCE_DIR}/${ANDROID_ABI}/lib/cmake/ncnn)
find_package(ncnn REQUIRED CONFIG NO_CMAKE_FIND_ROOT_PATH)

add_library(regionfill SHARED region_fill.cpp mark.cpp jni.cpp)
# NaN marks unknown positions in the engine, so finite-math assumptions stay off.
target_compile_options(regionfill PRIVATE -O3 -ffast-math -fno-finite-math-only -Wall -Wextra)
target_link_libraries(regionfill ncnn android log)
# ncnn is built without exceptions; the bridge to Kotlin needs them.
set_source_files_properties(jni.cpp region_fill.cpp mark.cpp PROPERTIES COMPILE_OPTIONS "-fexceptions;-frtti")

# Photo tools.
add_library(photo SHARED photo.cpp photo_jni.cpp)
target_compile_options(photo PRIVATE -O3 -ffast-math -Wall -Wextra)
target_link_libraries(photo jnigraphics)

add_library(motion SHARED motion.cpp motion_jni.cpp)
target_compile_options(motion PRIVATE -O3 -ffast-math -Wall -Wextra)

# RNNoise 0.1 (BSD licence, see rnnoise/COPYING). This release carries its trained weights in the source.
file(GLOB RNNOISE_SOURCES rnnoise/*.c)
add_library(denoise SHARED ${RNNOISE_SOURCES} denoise_jni.cpp)
target_include_directories(denoise PRIVATE rnnoise)
target_compile_options(denoise PRIVATE -O3 -w)

# whisper.cpp (MIT licence) for captions. It has no 32-bit build with run-time CPU selection, so captions need a 64-bit phone.
if(NOT ANDROID_ABI STREQUAL "armeabi-v7a")
  set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
  set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
  set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
  set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
  # One library per processor generation, picked when the app starts.
  set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
  set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
  set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
  FetchContent_Declare(whisper
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG 96ec4d9823e9d0211944172da35f9f29134af990 # v1.9.6
    GIT_PROGRESS TRUE)
  FetchContent_MakeAvailable(whisper)
  add_library(captions SHARED captions_jni.cpp)
  target_compile_options(captions PRIVATE -O3)
  target_link_libraries(captions whisper ggml log)
endif()

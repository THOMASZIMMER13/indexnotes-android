# Whisper (whisper.cpp), to transcribe voice notes on the phone itself.
# The sources are fetched at build time, pinned to a release and checked by their SHA-256.
cmake_minimum_required(VERSION 3.22.1)
project(indexnotes_whisper C CXX)

include(FetchContent)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

FetchContent_Declare(
  whisper
  URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz
  URL_HASH SHA256=7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445
)
FetchContent_MakeAvailable(whisper)

add_library(whisperjni SHARED whisper_jni.c)
if(ANDROID)
  target_link_libraries(whisperjni PRIVATE whisper log)
  # Android 15 and later: native code aligned on 16 KB pages
  target_link_options(whisperjni PRIVATE "-Wl,-z,max-page-size=16384")
else()
  # tools/whisper-check: the same bridge tried on the CI's computer
  target_include_directories(whisperjni PRIVATE "${HOST_JAVA_HOME}/include" "${HOST_JAVA_HOME}/include/linux")
  target_link_libraries(whisperjni PRIVATE whisper)
endif()

cmake_minimum_required(VERSION 3.31.6)
project("nai_llama" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED true)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)

# llama.cpp, pinned. Same configuration as upstream examples/llama.android:
# all ARM CPU variants are built and the best one is chosen at runtime.
set(NAI_LLAMA_TAG "b12870")
set(NAI_LLAMA_SHA256 "419e5a353b0856d9d72d5cdecc6575db7cf35d059eaa331c9dc758f2fc4cee62")
set(NAI_LLAMA_SOURCE_DIR "" CACHE PATH "Optional local llama.cpp checkout (offline builds)")

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM")
    set(GGML_CPU_KLEIDIAI ON)
    set(GGML_OPENMP ON)
else()
    message(FATAL_ERROR "NAI Bridge Android only targets arm64-v8a (got ${ANDROID_ABI})")
endif()

if(NAI_LLAMA_SOURCE_DIR)
    set(LLAMA_SRC ${NAI_LLAMA_SOURCE_DIR})
    add_subdirectory(${LLAMA_SRC} build-llama)
else()
    include(FetchContent)
    FetchContent_Declare(llama_cpp
        URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/${NAI_LLAMA_TAG}.tar.gz
        URL_HASH SHA256=${NAI_LLAMA_SHA256}
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_SRC ${llama_cpp_SOURCE_DIR})
endif()

add_library(nai_llama SHARED nai_llama.cpp)
target_include_directories(nai_llama PRIVATE
    ${LLAMA_SRC} ${LLAMA_SRC}/common ${LLAMA_SRC}/include ${LLAMA_SRC}/ggml/include ${LLAMA_SRC}/ggml/src)
target_link_libraries(nai_llama llama llama-common android log)

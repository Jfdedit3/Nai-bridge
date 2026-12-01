cmake_minimum_required(VERSION 3.31.6)
project("nai_llama" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED true)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED true)

# llama.cpp, pinned. Conservative ARM baseline: a single -march=armv8-a backend,
# no KleidiAI (its kernels need dotprod/i8mm/sme and were compiled into every
# variant, including armv8.0), no OpenMP. Runtime selection of armv9/SME
# backends SIGILL'd on older phones when ggml_backend_load_all_from_path
# dlopened every variant to score it.
set(NAI_LLAMA_TAG "b12870")
set(NAI_LLAMA_SHA256 "419e5a353b0856d9d72d5cdecc6575db7cf35d059eaa331c9dc758f2fc4cee62")
set(NAI_LLAMA_SOURCE_DIR "" CACHE PATH "Optional local llama.cpp checkout (offline builds)")

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM")
    set(GGML_CPU_KLEIDIAI OFF)
    set(GGML_OPENMP OFF)
    set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "Conservative ARMv8-A, no dotprod/i8mm/sve/sme" FORCE)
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

# AGP does not always package libc++_shared.so when most .so files come from a
# FetchContent tree. llama.cpp and this JNI wrapper need it (std::__ndk1 symbols).
# Without it, System.loadLibrary("nai_llama") throws UnsatisfiedLinkError the first
# time the user tries to use a downloaded model.
if(ANDROID)
    set(_nai_ndk "${ANDROID_NDK}")
    if(NOT _nai_ndk AND DEFINED CMAKE_ANDROID_NDK)
        set(_nai_ndk "${CMAKE_ANDROID_NDK}")
    endif()
    set(_nai_libcxx "")
    if(_nai_ndk)
        file(GLOB _nai_libcxx_glob
            "${_nai_ndk}/toolchains/llvm/prebuilt/*/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so")
        if(_nai_libcxx_glob)
            list(GET _nai_libcxx_glob 0 _nai_libcxx)
        endif()
    endif()
    if(NOT _nai_libcxx OR NOT EXISTS "${_nai_libcxx}")
        message(FATAL_ERROR
            "libc++_shared.so introuvable dans le NDK (${_nai_ndk}). "
            "Sans ce fichier l'APK plante au premier chargement d'un modèle.")
    endif()
    add_custom_command(TARGET nai_llama POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E copy_if_different
            "${_nai_libcxx}" "$<TARGET_FILE_DIR:nai_llama>/libc++_shared.so"
        COMMENT "Packaging libc++_shared.so next to nai_llama")
    message(STATUS "libc++_shared.so will be packed from ${_nai_libcxx}")
endif()

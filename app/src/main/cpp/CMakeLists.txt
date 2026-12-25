cmake_minimum_required(VERSION 3.22.1)
project(sylora_llama LANGUAGES C CXX)

if(CMAKE_SIZEOF_VOID_P EQUAL 4)
    add_library(sylora_llama SHARED unsupported_abi.cpp)
    return()
endif()

add_subdirectory(avatar)

# One self-contained JNI library. Use the target ABI baseline, not the build host's CPU
# features, and ggml's own thread pool (no extra OpenMP or dynamically loaded backends).
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS OFF)
set(LLAMA_BUILD_COMMON OFF)
# Cross-compilation also sets ggml's INS_ENB default OFF (no AVX/FMA requirement on x86_64).
set(GGML_NATIVE OFF)
set(GGML_OPENMP OFF)
set(GGML_LLAMAFILE OFF)
set(GGML_CCACHE OFF)

include(FetchContent)
# ggml-org/llama.cpp b8200. No git checkout or model download is required.
FetchContent_Declare(llama_cpp
    URL https://github.com/ggml-org/llama.cpp/archive/541bf376229d6c5cb61e4eb59b3c7629755b8271.tar.gz
    URL_HASH SHA256=3bc78a549c56ba6452378a5828c6b92c1508696c809ec66eab91693c54e167e1
    TLS_VERIFY ON
)
FetchContent_MakeAvailable(llama_cpp)

# Keep the JNI bridge debuggable without running inference kernels at -O0 on devices.
foreach(runtime_target IN ITEMS llama ggml ggml-base ggml-cpu)
    target_compile_options(${runtime_target} PRIVATE "$<$<CONFIG:Debug>:-O2;-g1>")
endforeach()

add_library(sylora_llama SHARED llama_jni.cpp)
target_compile_features(sylora_llama PRIVATE cxx_std_17)
target_link_libraries(sylora_llama PRIVATE llama)
target_link_options(sylora_llama PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL")

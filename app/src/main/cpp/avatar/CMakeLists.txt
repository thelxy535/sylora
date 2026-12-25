include(FetchContent)
# Mochi2D Native 0.10.0. Only its in-memory runtime is linked, never the CLI or sample assets.
set(MOCHI2D_BUILD_TESTS OFF)
set(MOCHI2D_BUILD_CLI OFF)
set(MOCHI2D_SHARED OFF)
set(MOCHI2D_VULKAN OFF)
set(MOCHI2D_THREADS OFF)
FetchContent_Declare(mochi2d_native
    URL https://codeload.github.com/waifucave/Mochi2D-Native/tar.gz/b228dee50b104a4c1ff9f539c12a9ce3b70b9a75
    URL_HASH SHA256=39bfaf0a2704f455024bc9d437c911c180a77d00b1ea62f124d89149978511b0
    TLS_VERIFY ON
)
FetchContent_MakeAvailable(mochi2d_native)
foreach(target IN ITEMS mochi2d_core mochi2d_framework mochi2d_static mochi2d_libm32 mochi2d_render mochi2d_render_gl)
    target_compile_options(${target} PRIVATE "$<$<CONFIG:Debug>:-O2;-g1>")
endforeach()
add_library(sylora_avatar SHARED avatar_jni.cpp)
target_compile_features(sylora_avatar PRIVATE cxx_std_17)
target_link_libraries(sylora_avatar PRIVATE mochi2d_static jnigraphics)
target_link_options(sylora_avatar PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL")

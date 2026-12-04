cmake_minimum_required(VERSION 3.22.1)
project(embersx LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Core portátil (também compilado no PC pelos testes em tests/host).
add_library(ember_core STATIC
    core/bios.cpp
    core/demo_core.cpp
    core/disc.cpp
    core/display.cpp
    core/emulator.cpp
    core/memcard.cpp
    core/savestate.cpp
)
target_include_directories(ember_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(ember_core PRIVATE -Wall -Wextra -fno-strict-aliasing)
target_link_libraries(ember_core PUBLIC z log)

# Biblioteca carregada pelo app (System.loadLibrary("embersx")).
add_library(embersx SHARED
    jni/jni_bridge.cpp
    platform/aaudio_output.cpp
    platform/software_presenter.cpp
    platform/vulkan_presenter.cpp
)
target_compile_definitions(embersx PRIVATE VK_USE_PLATFORM_ANDROID_KHR)
# Structs Vulkan são inicializados como Vk...{sType}: o resto é zerado de propósito.
target_compile_options(embersx PRIVATE -Wall -Wextra -Wno-missing-field-initializers)
target_link_libraries(embersx PRIVATE ember_core android log vulkan aaudio z)

if(CMAKE_BUILD_TYPE STREQUAL "Release")
  target_compile_options(ember_core PRIVATE -O3)
  target_link_options(embersx PRIVATE -Wl,--gc-sections -s)
endif()

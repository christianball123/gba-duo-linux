# GBADuo for Linux: upstream's native library (mGBA, Lua, rcheevos, the slang shader chain and their JNI side), built for Linux.
# The sources are upstream's own (UPSTREAM_DIR, see scripts/fetch_upstream.sh); only <android/log.h> is replaced (shim/).
cmake_minimum_required(VERSION 3.22)
project(gbaduo_linux C CXX)
set(UPSTREAM_DIR "" CACHE PATH "GBADuo source tree")
if(NOT EXISTS "${UPSTREAM_DIR}/app/src/main/cpp/core.c")
    message(FATAL_ERROR "Set UPSTREAM_DIR to a GBADuo checkout (scripts/fetch_upstream.sh)")
endif()
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
find_package(JNI REQUIRED COMPONENTS JVM)

# Upstream's CMakeLists, with Android's GLESv3/android/log libraries swapped for Linux's.
set(SRC "${UPSTREAM_DIR}/app/src/main/cpp")
file(READ "${SRC}/CMakeLists.txt" UP)
string(REPLACE "\${CMAKE_CURRENT_SOURCE_DIR}" "${SRC}" UP "${UP}")
string(REPLACE "include(\"${SRC}/slang_toolchain.cmake\")" "include(\"${CMAKE_CURRENT_BINARY_DIR}/slang_toolchain.cmake\")" UP "${UP}")
string(REPLACE "add_library(gbaduo SHARED core.c script.c memwrite.c wide.c achievements.c layers.c
    slang_source.cpp slang_preset.cpp slang_translate.cpp slang_chain_plan.cpp slang_chain.cpp slang_jni.cpp)"
  "file(GLOB GBADUO_SOURCES \"${SRC}/*.c\" \"${SRC}/*.cpp\")
add_library(gbaduo SHARED \${GBADUO_SOURCES})" UP "${UP}")
string(REPLACE "GLESv3 android log" "GLESv2 m pthread" UP "${UP}")
string(REPLACE "cmake_minimum_required(VERSION 3.22.1)" "" UP "${UP}")
string(REPLACE "project(gbaduo C CXX)" "" UP "${UP}")
file(READ "${SRC}/slang_toolchain.cmake" TC)
string(REPLACE "\${CMAKE_CURRENT_LIST_DIR}" "${SRC}" TC "${TC}")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/slang_toolchain.cmake" "${TC}")
file(WRITE "${CMAKE_CURRENT_BINARY_DIR}/upstream.cmake" "${UP}")
include("${CMAKE_CURRENT_BINARY_DIR}/upstream.cmake")

target_include_directories(gbaduo BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/shim" ${JNI_INCLUDE_DIRS})
target_compile_options(gbaduo PRIVATE -O2 -fvisibility=default)
# The library is loaded by the JVM next to LWJGL's SDL3: keep its own copies of mGBA/Lua/glslang symbols private.
target_link_options(gbaduo PRIVATE -Wl,--exclude-libs,ALL -Wl,-z,defs)

# GBA DS's second screens (native/gbads/): the bridge stands in front of core.c's entry points; libgbads.so itself is built by
# scripts/build_gbads.sh and opened at run time.
target_sources(gbaduo PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/gbads/bridge.c")
target_include_directories(gbaduo PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/gbads")
set_source_files_properties("${SRC}/core.c" PROPERTIES COMPILE_OPTIONS "-include;${CMAKE_CURRENT_SOURCE_DIR}/gbads/rename.h")
target_link_libraries(gbaduo dl)

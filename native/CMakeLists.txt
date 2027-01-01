cmake_minimum_required(VERSION 3.20)
project(pocketpcx_core CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(CORE_SOURCES
    src/sha256.cpp
    src/pe_parser.cpp
    src/iso_inspector.cpp
    src/disk_image.cpp
    src/sys_metrics.cpp
    src/gpu_probe.cpp
)

if(ANDROID)
    add_library(pocketpcx_core SHARED ${CORE_SOURCES} src/jni_bridge.cpp)
    target_include_directories(pocketpcx_core PUBLIC include)
    target_compile_options(pocketpcx_core PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
    target_link_libraries(pocketpcx_core PRIVATE log dl)
else()
    add_library(pocketpcx_core_static STATIC ${CORE_SOURCES})
    target_include_directories(pocketpcx_core_static PUBLIC include)
    target_compile_options(pocketpcx_core_static PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter)
    target_link_libraries(pocketpcx_core_static PRIVATE dl pthread)

    add_executable(pocketpcx_core_tests ../tests/native/test_core.cpp)
    target_link_libraries(pocketpcx_core_tests PRIVATE pocketpcx_core_static)
endif()

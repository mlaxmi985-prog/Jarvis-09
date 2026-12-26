cmake_minimum_required(VERSION 3.22.1)
project("jarvis_native" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(
    jarvis_native
    SHARED
    jarvis_native.cpp
)

target_compile_options(jarvis_native PRIVATE -O2 -Wall)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(
    jarvis_native
    ${log-lib}
    ${android-lib}
)

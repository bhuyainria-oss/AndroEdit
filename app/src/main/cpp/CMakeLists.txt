cmake_minimum_required(VERSION 3.22.1)
project(regionfill CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
add_library(regionfill SHARED region_fill.cpp jni.cpp)
# NaN marks unknown positions in the engine, so finite-math assumptions stay off.
target_compile_options(regionfill PRIVATE -O3 -ffast-math -fno-finite-math-only -Wall -Wextra)
target_link_libraries(regionfill log)

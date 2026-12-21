cmake_minimum_required(VERSION 3.22.1)
project(geniex_mmap_bridge CXX)

add_library(geniex_mmap SHARED geniex_mmap_bridge.cpp)

target_compile_features(geniex_mmap PRIVATE cxx_std_17)
target_compile_options(geniex_mmap PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter -fvisibility=hidden)

# dlopen/dlsym 用于解析已加载的 libgeniex.so C API；log 可选
target_link_libraries(geniex_mmap dl log)

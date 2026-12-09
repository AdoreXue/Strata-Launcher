cmake_minimum_required(VERSION 3.22.1)

project(strata_jni CXX)

# Only the bridge is built here; libstrata.so ships with the runtime and is loaded by System.loadLibrary.
add_library(strata_jni SHARED strata_jni.cpp)

target_compile_features(strata_jni PRIVATE cxx_std_17)
target_include_directories(strata_jni PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_options(strata_jni PRIVATE -Wall -Wextra)

find_library(log_library log)
find_library(dl_library dl)

target_link_libraries(strata_jni PRIVATE ${log_library} ${dl_library})

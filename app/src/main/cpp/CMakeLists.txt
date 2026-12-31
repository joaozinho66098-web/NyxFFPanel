cmake_minimum_required(VERSION 3.22.1)

project("ffpanel")

add_library(
        ffpanel
        SHARED
        native-lib.cpp
        memory.cpp
        hook.cpp
)

find_library(log-lib log)

target_compile_features(ffpanel PRIVATE cxx_std_17)
target_compile_options(ffpanel PRIVATE -O2 -fvisibility=hidden -fexceptions -frtti)

target_link_libraries(
        ffpanel
        ${log-lib}
)

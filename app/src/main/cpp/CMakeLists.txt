cmake_minimum_required(VERSION 3.22)
project(g2audio LANGUAGES C)

# Google liblc3: pinned, unmodified C implementation; see notices/liblc3.txt
file(GLOB LC3_SRC CONFIGURE_DEPENDS liblc3/src/*.c)
add_library(g2audio SHARED audio.c ${LC3_SRC})
target_include_directories(g2audio PRIVATE liblc3/include liblc3/src)
target_compile_options(g2audio PRIVATE -O2 -ffast-math -ffunction-sections -fdata-sections)
target_link_options(g2audio PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384
        "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map")
target_link_libraries(g2audio PRIVATE m)

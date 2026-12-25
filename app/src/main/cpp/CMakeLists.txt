cmake_minimum_required(VERSION 3.22.1)
project(snesjunto C CXX)
set(S ${CMAKE_CURRENT_SOURCE_DIR}/snes9x)
set(L ${S}/libretro/libretro-common)

# Mesma lista de snes9x/libretro/Makefile.common no commit fixado do submódulo.
set(CORE_C c4emu msu1 zipfile srtc obc1 bsflash tile bsx spc7110 fxemu sdd1 seta sa1hw dsp filter/snes_ntsc)
set(CORE_CXX apu/apu apu/bapu/dsp/sdsp apu/bapu/smp/smp apu/bapu/smp/smp_state cheats2 clip controls cpu
    cpuexec cpuops crosshairs dma gfx globals loadzip memmap ppu sa1 sa1cpu snapshot sha256 bml fscompat
    libretro/libretro)
set(COMMON_C compat/compat_posix_string compat/compat_strcasestr compat/compat_snprintf compat/compat_strl
    compat/fopen_utf8 encodings/encoding_utf encodings/encoding_crc32 encodings/encoding_deflate
    features/features_cpu file/file_path file/file_path_io streams/file_stream streams/file_stream_transforms
    string/rstrtod string/stdstring time/rtime vfs/vfs_implementation vfs/vfs_hybrid file/retro_dirent)
list(TRANSFORM CORE_C REPLACE "(.+)" "${S}/\\1.c")
list(TRANSFORM CORE_CXX REPLACE "(.+)" "${S}/\\1.cpp")
list(TRANSFORM COMMON_C REPLACE "(.+)" "${L}/\\1.c")

add_library(retro STATIC ${CORE_C} ${CORE_CXX} ${COMMON_C})
target_include_directories(retro PUBLIC ${S}/libretro ${L}/include ${S} ${S}/apu ${S}/apu/bapu)
target_compile_definitions(retro PRIVATE ANDROID __LIBRETRO__ SKIP_STDIO_REDEFINES GIT_VERSION=" af870e0")
# Sem fusão de operações em ponto flutuante: o resultado precisa ser igual nos dois aparelhos.
target_compile_options(retro PRIVATE -w -ffp-contract=off)

find_package(oboe REQUIRED CONFIG)
add_library(snesjunto SHARED core_bridge.cpp audio_out.cpp)
target_link_libraries(snesjunto retro oboe::oboe log android)

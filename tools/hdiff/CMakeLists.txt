cmake_minimum_required(VERSION 3.22)
project(DiffEverythingHDiff LANGUAGES C CXX)
if(NOT ANDROID)
    message(FATAL_ERROR "This target requires the Android NDK")
endif()
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_compile_definitions(
    _LARGEFILE_SOURCE _FILE_OFFSET_BITS=64
    _IS_NEED_ALL_CompressPlugin=0 _IS_NEED_DEFAULT_CompressPlugin=0
    _IS_NEED_ALL_ChecksumPlugin=0 _IS_NEED_DEFAULT_ChecksumPlugin=0
    _IS_NEED_BSDIFF=0 _IS_NEED_VCDIFF=0 _IS_NEED_DIR_DIFF_PATCH=1
    _IS_USED_MULTITHREAD=0 Z7_ST
    _ChecksumPlugin_fadler64 _ChecksumPlugin_crc32 _ChecksumPlugin_md5
    _ChecksumPlugin_xxh3 _ChecksumPlugin_xxh128
    _CompressPlugin_zlib _CompressPlugin_bz2 _CompressPlugin_zstd
    _CompressPlugin_lzma _CompressPlugin_lzma2
    ZSTD_HAVE_WEAK_SYMBOLS=0 ZSTD_TRACE=0 ZSTD_DISABLE_ASM=1
    ZSTD_LIB_DEPRECATED=0 ZSTD_STRIP_ERROR_STRINGS=1
)
add_compile_options(-Os -ffunction-sections -fdata-sections -fvisibility=hidden)
add_link_options(-Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now -Wl,--strip-all)
set(H "${HDiffPatch}")
set(P "${H}/libHDiffPatch/HDiff/private_diff")
set(L "${lzma}/C")
set(Z "${zstd}/lib")
include_directories("${H}" "${libmd5}" "${bzip2}" "${xxHash}" "${L}" "${Z}" "${Z}/common" "${Z}/compress" "${Z}/decompress")

# Build CLI executables, not JNI wrappers. Android installs these as executable
# files inside nativeLibraryDir and only the pinned engine can invoke them.
file(GLOB dirpatch "${H}/dirDiffPatch/dir_patch/*.c")
file(GLOB dirdiff "${H}/dirDiffPatch/dir_diff/*.cpp")
file(GLOB zcommon "${Z}/common/*.c")
file(GLOB zdecode "${Z}/decompress/*.c")
file(GLOB zencode "${Z}/compress/*.c")
add_library(hpatch_common STATIC
    "${H}/libHDiffPatch/HPatch/patch.c" "${H}/file_for_patch.c"
    "${P}/limit_mem_diff/adler_roll.c" ${dirpatch}
    "${libmd5}/md5.c"
    "${bzip2}/blocksort.c" "${bzip2}/bzlib.c" "${bzip2}/compress.c"
    "${bzip2}/crctable.c" "${bzip2}/decompress.c" "${bzip2}/huffman.c" "${bzip2}/randtable.c"
    "${L}/LzmaDec.c" "${L}/Lzma2Dec.c" "${L}/7zStream.c" "${L}/CpuArch.c" "${L}/Alloc.c"
    ${zcommon} ${zdecode}
)
add_executable(hpatchz "${H}/hpatchz.c")
target_link_libraries(hpatchz PRIVATE hpatch_common z log)
add_executable(hdiffz
    "${H}/hdiffz.cpp" "${H}/hdiffz_import_patch.c" "${H}/libHDiffPatch/HPatchLite/hpatch_lite.c"
    "${H}/libHDiffPatch/HDiff/diff.cpp" "${P}/match_block.cpp" "${P}/bytes_rle.cpp"
    "${P}/suffix_string.cpp" "${P}/compress_detect.cpp"
    "${P}/limit_mem_diff/digest_matcher.cpp" "${P}/limit_mem_diff/stream_serialize.cpp"
    "${P}/libdivsufsort/divsufsort.cpp" "${P}/libdivsufsort/divsufsort64.cpp"
    "${P}/window_diff/window_matcher.cpp" "${P}/window_diff/covers_range.cpp"
    "${L}/LzFind.c" "${L}/LzFindOpt.c" "${L}/LzmaEnc.c" "${L}/Lzma2Enc.c"
    ${dirdiff} ${zencode}
)
target_link_libraries(hdiffz PRIVATE hpatch_common z log)

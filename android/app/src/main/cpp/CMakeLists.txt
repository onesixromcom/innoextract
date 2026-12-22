# Native build of innoextract for Android.
#
# Builds the upstream innoextract sources (../../../../../src) as a JNI shared library,
# together with the parts of Boost, bzip2 and liblzma (xz) that it needs.
# Dependency sources live in android/third_party.

cmake_minimum_required(VERSION 3.22)
project(innoextract_android C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

get_filename_component(INNO_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(THIRD_PARTY "${INNO_ROOT}/android/third_party")
set(BOOST_ROOT_DIR "${THIRD_PARTY}/boost_1_87_0")
set(BZIP2_DIR "${THIRD_PARTY}/bzip2-1.0.8")
set(XZ_DIR "${THIRD_PARTY}/xz-5.6.4")

foreach(dir IN ITEMS "${INNO_ROOT}/src" "${BOOST_ROOT_DIR}" "${BZIP2_DIR}" "${XZ_DIR}")
	if(NOT EXISTS "${dir}")
		message(FATAL_ERROR "Missing source directory: ${dir}\nRun android/fetch-third-party.sh first.")
	endif()
endforeach()

# ---------------------------------------------------------------- bzip2

add_library(bz2 STATIC
	${BZIP2_DIR}/blocksort.c
	${BZIP2_DIR}/huffman.c
	${BZIP2_DIR}/crctable.c
	${BZIP2_DIR}/randtable.c
	${BZIP2_DIR}/compress.c
	${BZIP2_DIR}/decompress.c
	${BZIP2_DIR}/bzlib.c
)
target_include_directories(bz2 PUBLIC ${BZIP2_DIR})
target_compile_options(bz2 PRIVATE -w)

# ---------------------------------------------------------------- liblzma (xz)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(XZ_NLS OFF CACHE BOOL "" FORCE)
set(XZ_DOC OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_XZ OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_XZDEC OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_LZMADEC OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_LZMAINFO OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SCRIPTS OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SYMLINKS OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SYMLINKS_LZMA OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
add_subdirectory(${XZ_DIR} xz EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------- Boost (compiled parts)

set(BOOST_DEFS
	BOOST_ALL_NO_LIB
	BOOST_SYSTEM_DISABLE_THREADS
	BOOST_FILESYSTEM_NO_DEPRECATED
)

file(GLOB BOOST_FS_SOURCES ${BOOST_ROOT_DIR}/libs/filesystem/src/*.cpp)
list(FILTER BOOST_FS_SOURCES EXCLUDE REGEX "windows_file_codecvt\\.cpp$")

add_library(boost_compiled STATIC
	${BOOST_FS_SOURCES}
	${BOOST_ROOT_DIR}/libs/iostreams/src/file_descriptor.cpp
	${BOOST_ROOT_DIR}/libs/iostreams/src/mapped_file.cpp
	${BOOST_ROOT_DIR}/libs/iostreams/src/zlib.cpp
	${BOOST_ROOT_DIR}/libs/iostreams/src/gzip.cpp
	${BOOST_ROOT_DIR}/libs/iostreams/src/bzip2.cpp
)
target_include_directories(boost_compiled SYSTEM PUBLIC ${BOOST_ROOT_DIR})
target_include_directories(boost_compiled PRIVATE ${BOOST_ROOT_DIR}/libs/filesystem/src)
target_compile_definitions(boost_compiled
	PUBLIC ${BOOST_DEFS}
	PRIVATE BOOST_FILESYSTEM_SOURCE BOOST_IOSTREAMS_SOURCE BOOST_FILESYSTEM_STATIC_LINK=1
	        BOOST_FILESYSTEM_NO_CXX20_ATOMIC_REF  # libc++ lacks std::atomic_ref in C++17 mode
)
target_compile_options(boost_compiled PRIVATE -w)
target_link_libraries(boost_compiled PUBLIC bz2 z)

# ---------------------------------------------------------------- innoextract

file(GLOB_RECURSE INNO_SOURCES ${INNO_ROOT}/src/*.cpp)
list(FILTER INNO_SOURCES EXCLUDE REGEX "/src/cli/main\\.cpp$")   # replaced by the JNI bridge
list(FILTER INNO_SOURCES EXCLUDE REGEX "/src/cli/debug\\.cpp$")  # DEBUG builds only
list(FILTER INNO_SOURCES EXCLUDE REGEX "/src/util/windows\\.cpp$")
list(FILTER INNO_SOURCES EXCLUDE REGEX "/src/util/test\\.cpp$")      # unit test harness
list(FILTER INNO_SOURCES EXCLUDE REGEX "_test\\.cpp$")                # unit tests

# release.cpp (innoextract version, supported Inno Setup versions, license) is generated from
# VERSION and LICENSE by upstream's own script, exactly like the desktop build.
# The app's version lives only in app/build.gradle.kts (versionName).
include(${INNO_ROOT}/cmake/VersionString.cmake)
set(RELEASE_FILE "${CMAKE_CURRENT_BINARY_DIR}/release.cpp")
version_file("${INNO_ROOT}/src/release.cpp.in" "${RELEASE_FILE}"
	"VERSION;${INNO_ROOT}/VERSION;LICENSE;${INNO_ROOT}/LICENSE" "${INNO_ROOT}/.git")

add_library(innoextract SHARED
	${INNO_SOURCES}
	${RELEASE_FILE}
	${CMAKE_CURRENT_SOURCE_DIR}/innoextract_jni.cpp
)
target_include_directories(innoextract PRIVATE
	${CMAKE_CURRENT_SOURCE_DIR}/generated   # configure.hpp
	${INNO_ROOT}/src
	${XZ_DIR}/src/liblzma/api               # xz only exports its include dir on install
)
target_compile_definitions(innoextract PRIVATE LZMA_API_STATIC)
target_compile_options(innoextract PRIVATE -Wno-deprecated-declarations -Wno-unused-parameter)
target_link_libraries(innoextract PRIVATE boost_compiled liblzma bz2 z log)
target_link_options(innoextract PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)

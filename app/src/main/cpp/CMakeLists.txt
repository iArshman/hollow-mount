cmake_minimum_required(VERSION 3.22.1)
project("hollow_dm" C)

add_executable(hollow_dm hollow_dm.c)

# Package as libhollow_dm.so inside jniLibs/<abi>/ so Android extracts it to nativeLibraryDir
set_target_properties(hollow_dm PROPERTIES
    PREFIX "lib"
    SUFFIX ".so"
)

target_compile_options(hollow_dm PRIVATE -O2 -Wall -Wextra -fPIE)
target_link_options(hollow_dm PRIVATE -pie)

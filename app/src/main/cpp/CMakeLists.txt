cmake_minimum_required(VERSION 3.22.1)
project("hollow_native" C)

# Existing dm-crypt ioctl + native namespace/mount helper executable (packaged as libhollow_dm.so)
add_executable(hollow_dm hollow_dm.c hollow_ns.c)
set_target_properties(hollow_dm PROPERTIES
    PREFIX "lib"
    SUFFIX ".so"
)
target_compile_options(hollow_dm PRIVATE -O2 -Wall -Wextra -fPIE)
target_link_options(hollow_dm PRIVATE -pie)

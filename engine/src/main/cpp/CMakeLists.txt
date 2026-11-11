cmake_minimum_required(VERSION 3.22.1)
project(krkr_native)

# The bundled VN-SR shader (third_party/vnsr, MIT) is compiled in as a string literal.
set(VNSR_SHADER ${CMAKE_CURRENT_SOURCE_DIR}/third_party/vnsr/vnsr-c08-x2.glsl)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${VNSR_SHADER})
file(READ ${VNSR_SHADER} VNSR_SOURCE)
file(WRITE ${CMAKE_CURRENT_BINARY_DIR}/generated/vnsr_c08_x2.inc "R\"vnsr(${VNSR_SOURCE})vnsr\"\n")

add_library(krkr_bridge SHARED krkr_bridge.cpp kirei_upscale.cpp)
target_include_directories(krkr_bridge PRIVATE ${CMAKE_CURRENT_BINARY_DIR}/generated)

find_library(log-lib log)
find_library(dl-lib dl)

target_link_libraries(krkr_bridge ${log-lib} ${dl-lib} EGL GLESv3)

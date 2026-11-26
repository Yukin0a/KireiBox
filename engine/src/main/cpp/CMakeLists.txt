cmake_minimum_required(VERSION 3.22.1)
project(krkr_native)


add_library(krkr_bridge SHARED krkr_bridge.cpp kirei_upscale.cpp kirei_screen_fit.cpp)

find_library(log-lib log)
find_library(dl-lib dl)

target_link_libraries(krkr_bridge ${log-lib} ${dl-lib} EGL GLESv3)

# Super resolution for ONScripter (separate process, no KRKR bridge there).
add_library(kirei_screen_sr SHARED kirei_screen_sr.cpp kirei_upscale.cpp kirei_screen_fit.cpp)
target_link_libraries(kirei_screen_sr ${log-lib} ${dl-lib} EGL GLESv3)

# SiglusEngine (siglus_rs) and FVP (rfvp): dlopens the engine library and forwards its C ABI.
add_library(kirei_vn_bridge SHARED kirei_vn_bridge.cpp)
target_link_libraries(kirei_vn_bridge ${log-lib} ${dl-lib} android)

# Mouse mode for Artemis: hooks the engine's NDK input calls (loaded in the Artemis process only).
add_library(kirei_cursor SHARED kirei_cursor.cpp)
target_link_libraries(kirei_cursor ${log-lib} ${dl-lib} android)

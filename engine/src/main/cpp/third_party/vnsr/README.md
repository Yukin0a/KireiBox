# VN-SR shader (bundled)

`vnsr-c08-x2.glsl` is the unmodified GLES build of the VN-SR C08 2× model from
[AAAA1111-Lab/VN-SR](https://github.com/AAAA1111-Lab/VN-SR), path `shaders/gles/vnsr-c08-x2.glsl`
at revision `014d9145b935b1ead465f795b91b7bdf68176fcf`. It is licensed under the MIT License in
`LICENSE` next to this file.

`engine/src/main/cpp/kirei_upscale.cpp` embeds it at build time (see `CMakeLists.txt`) and runs its
passes with KireiBox's own GLES 3 host.

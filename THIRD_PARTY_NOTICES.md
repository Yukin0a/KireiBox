# Third-party notices

KireiBox contains source code, assets, and prebuilt Native libraries derived from third-party projects. KireiBox's root `LICENSE` applies to KireiBox's own GPL-3.0-covered work; it does not replace or erase the copyright notices and licenses of bundled third-party components.

## Primary upstream projects

| Component | Upstream / provenance | License note |
| --- | --- | --- |
| YukiHub core and imported engine integration | [YukiHub](https://gitcode.com/xm486/YukiHub), with the public GPL-3.0 snapshot in [RinneMobile](https://github.com/Weiss-UltimateSavior/RinneMobile) | GPL-3.0; retained source modifications are distributed under the same terms |
| KRKR / Kirikiri runtime | [Kirikiroid2Yuri](https://github.com/YuriSizuku/Kirikiroid2Yuri) | The repository is a combined work containing GPL and separately licensed components; retain and follow its upstream notices |
| ONScripter runtime | [OnscripterYuri](https://github.com/YuriSizuku/OnscripterYuri) | GPL-2.0 and licenses of bundled SDL, Lua, JPEG, bzip2 and font components |
| Tyrano launch integration | [RinneMobile engine snapshot](https://github.com/Weiss-UltimateSavior/RinneMobile/tree/main/engine) | Retains the upstream project notices and the licenses of any game/runtime content it loads |
| Artemis launch integration | [RinneMobile engine snapshot](https://github.com/Weiss-UltimateSavior/RinneMobile/tree/main/engine) | Distributed as an upstream-derived binary snapshot; KireiBox does not claim authorship |
| FFmpeg / IJKPlayer binaries | Bundled through the [RinneMobile Native snapshot](https://github.com/Weiss-UltimateSavior/RinneMobile/tree/main/engine/src/main/jniLibs/arm64-v8a) | FFmpeg, IJKPlayer and their linked components retain their respective LGPL/GPL-compatible notices |
| SiglusEngine, RealLive, AVG32 and UK2 runtimes | [xmoezzz/siglus_rs](https://github.com/xmoezzz/siglus_rs), revision `d34d98021bec19ce4c9fa533df507f37079454bd` | MPL-2.0. Built from source for Android arm64 only (`game_launcher` crate, which links `siglus_scene_vm`, `reallive`, `avg32` and `uk2`, as upstream's own Android app does) as `libsiglus.so` by `tools/build_vn_engines.sh`; KireiBox's modifications are in `tools/patches/siglus_rs-localized-scene.patch` and `tools/patches/siglus_rs-android-system-font.patch` (MPL-2.0, source form of the modified files). On Android it embeds no font; it maps the device's Noto Sans CJK JP (RealLive/AVG32/UK2 get the same system font through `game_add_font_file`). KireiBox's `kirei_vn_bridge.cpp` drives RealLive/AVG32/UK2 through the exported `game_fb_*` C ABI with its own code. No source of other platforms is included |
| FVP runtime | [xmoezzz/rfvp](https://github.com/xmoezzz/rfvp), revision `fa53713017da3efb936404c82bc673367b9b608b` | MPL-2.0. Built from source for Android arm64 only (`rfvp` crate) as `librfvp.so` by `tools/build_vn_engines.sh`; KireiBox's modification is in `tools/patches/rfvp-android-system-font.patch` (MPL-2.0, source form of the modified file): on Android the upstream's four embedded MS Gothic/Mincho faces are not compiled in, and the device's Noto Sans/Serif CJK JP are mapped instead. No source of other platforms is included |
| DroidSansFallback font | Android Open Source Project-derived font bundled by the upstream engine (`engine/src/main/assets/DroidSansFallback.ttf`) | Retains its upstream Apache-2.0/font notices. Required by the KRKR runtime (`libgame.so` / `libgame134.so` load it from the APK assets as their fallback font; without it every KRKR launch stops with `Not supported media type ""`) |

The Native files under `engine/src/main/jniLibs/arm64-v8a` match the public RinneMobile engine snapshot except `libgame.so`, `libsiglus.so` and `librfvp.so` (the latter two are built from siglus_rs / rfvp, see above). `libgame.so`: that file is the stock KRKR 1.3.9 runtime from Kirikiroid2Yuri. The ONS runtime files under `engine/src/main/assets/libs/Yuri_0.7.6` originate from OnscripterYuri as integrated by RinneMobile/YukiHub.

`libBugly.so` and the unused `sf.sf2` asset are intentionally excluded from this repository and from builds.

## Graphics, super resolution and engine-interface references

Projects consulted or used for the in-game menu and the super resolution (超分辨率) feature. "Used in code" means KireiBox source follows the project's published algorithm or interface; nothing listed as "reference only" was copied into this repository. Bundled upstream shaders keep their license text next to the shader files and be added to this table with their exact revision.

| Project | Upstream / revision | License | How KireiBox uses it |
| --- | --- | --- | --- |
| VN-SR | [AAAA1111-Lab/VN-SR](https://github.com/AAAA1111-Lab/VN-SR), revision `014d9145b935b1ead465f795b91b7bdf68176fcf` | MIT, Copyright (c) 2026 VN-SR contributors | Evaluated: its C08 network was bundled for a while in 0.5.0-alpha.20 as the super resolution; removed (too heavy on phones, hardened anti-aliased lines into pixel stairs when shown below 2x), no longer in the source |
| AMD FidelityFX Super Resolution 1 (EASU, RCAS) | [GPUOpen-Effects/FidelityFX-FSR](https://github.com/GPUOpen-Effects/FidelityFX-FSR) | MIT, Copyright (c) 2021 Advanced Micro Devices, Inc. | Reimplemented: `engine/src/main/cpp/kirei_upscale.cpp` writes its own GLSL ES 3 shaders after FSR 1's published EASU (edge-adaptive upscale) and RCAS (robust contrast-adaptive sharpening) math; no FSR source files are copied |
| Anime4K (Upscale CNN x2 M / S) | [bloc97/Anime4K](https://github.com/bloc97/Anime4K) | MIT, Copyright (c) 2019-2021 bloc97 | Converted and in use: `tools/gen_anime4k.py` turns the upstream mpv GLSL into GLES 3 passes in `engine/src/main/cpp/kirei_anime4k_shaders.h` (network weights unchanged, MIT notice kept in the header); the depth-to-space pass in `kirei_upscale.cpp` follows the upstream one; the S network powers the 「高清」 super resolution tier, the M network the 「动漫」 tier |
| mpv (`ewa_lanczossharp` scaler) | [mpv-player/mpv](https://github.com/mpv-player/mpv) | GPL-2.0-or-later / LGPL-2.1-or-later | Consulted: only the published filter parameters (jinc radius 3.2383154841662362, blur 0.9812505644269356, window first zero 1.2196698912665045) and the anti-ringing idea; the EWA shader and the jinc table were KireiBox's own code, no mpv source was copied; the EWA 「高清」 tier was replaced by Anime4K S later in 0.5.0-alpha.20 and is no longer in the source |
| AMD FidelityFX Contrast Adaptive Sharpening | [GPUOpen-Effects/FidelityFX-CAS](https://github.com/GPUOpen-Effects/FidelityFX-CAS) | MIT, Copyright (c) 2020 Advanced Micro Devices, Inc. | Evaluated as an extra sharpening step after the upscale; not used |
| Anime4K | [bloc97/Anime4K](https://github.com/bloc97/Anime4K) | MIT, Copyright (c) 2019-2021 bloc97 | Evaluated: Restore / Upscale CNN shaders as super resolution modes; not used (thickens and darkens line art) |
| Tyranor Next | [Weiss-UltimateSavior/Tyranor-Next](https://github.com/Weiss-UltimateSavior/Tyranor-Next) | GPL-2.0 | Reference only: design of its quality filter chain (raw stage frame as input, ordered filters, mild default sharpening). No code copied |
| Tyranor v2.3.4 | Release APK, inspected locally | Proprietary | Reference only: confirmed it has no KR super resolution (its sharpness option is ONS-only). No code or assets used |
| siglus_rs / rfvp Android hosts | `platform/android` of [siglus_rs](https://github.com/xmoezzz/siglus_rs) and [rfvp](https://github.com/xmoezzz/rfvp) at the revisions above | MPL-2.0 | Interface reference only: their `siglus_jni.cpp` / `rfvp_jni.cpp` and game activities show the exported C ABI (`*_android_create/step/resize/set_surface/touch/key/...`), the surface lifecycle and the message box callback; `include/siglus.h` documents the `game_fb_*` frame API (RealLive/AVG32/UK2: open, step, RGBA frame, pointer/key input) and `engine-detect` the folder layouts these engines use, which KireiBox's file-name detection follows. KireiBox's `engine/src/main/cpp/kirei_vn_bridge.cpp` and `com.yuki.engine.vn` are its own code; no upstream host code copied |
| KiriKiri Z XP3 archive format | [krkrz/krkrz](https://github.com/krkrz/krkrz) `src/core/base/XP3Archive.cpp` | MIT | Format reference only: the archive mark, the chained index (zlib/raw, continue flag 0x80, the empty "cushion" link) and the `File`/`info` chunk layout that `Xp3StartupProbe` reads to find which archive holds `startup.tjs`. KireiBox's reader is its own code; no upstream code copied |
| Kirikiroid2 source | [zeas2/Kirikiroid2](https://github.com/zeas2/Kirikiroid2) | Combined work, see upstream | Used in code as an interface reference: `GameMainMenu.cpp`, `InGameMenuForm.cpp`, `MenuItemIntf.h`, `MenuItemImpl.h`, `MainScene.cpp` and the TJS2 headers describe the engine's menu, window layer and object layouts that `engine/src/main/cpp/krkr_bridge.cpp` reads from the bundled engine binaries. No upstream code copied |
| Kirikiroid2Yuri source | [YuriSizuku/Kirikiroid2Yuri](https://github.com/YuriSizuku/Kirikiroid2Yuri) | Combined work, see upstream | Interface reference only: `MainScene.cpp` (`TVPDrawSceneOnce`, virtual mouse cursor node, `TVPWindowLayer`) and `android/AndroidUtils.cpp` (`TVPForceSwapBuffer`) show which frames the engine presents itself and in what order it draws the game picture and cursor; `krkr_bridge.cpp` hooks those GL/EGL calls accordingly. No upstream code copied |

## Home shelf references

Projects used or consulted for the 书架 home (`app/src/main/java/com/kireibox/ui/home/Shelf*.kt`). Earlier builds had three shelf homes (书架1 / 书架2 / 书架3); only 书架 (formerly 书架1) remains. No source from these projects was copied into this repository.

| Project | Upstream | License | How KireiBox uses it |
| --- | --- | --- | --- |
| Filament (filament-android, filamat-android 1.56.0) | [google/filament](https://github.com/google/filament) | Apache-2.0, Copyright (C) 2015-2024 The Android Open Source Project | No longer a dependency. Earlier builds used it for the experimental 书架3 home (since removed), building book meshes, lights and two small materials with the public Java API; its studio lighting is what the Canvas shelf's per-pixel material was matched to. No Filament source was copied |
| AndroidX Palette | [androidx/palette](https://developer.android.com/jetpack/androidx/releases/palette) | Apache-2.0 | Reference only: the idea of six target swatches (vibrant / muted × dark / normal / light) with saturation and lightness targets. `ShelfPalette.kt` is KireiBox's own bucketing and scoring; the library is not a dependency and no source is copied |
| Wenku8_Flutter | [mikufoxxx/Wenku8_Flutter](https://github.com/mikufoxxx/Wenku8_Flutter) | GPL-3.0 | Design reference only: its README screenshots (light, airy 3D bookshelf with editorial labels) were looked at as an example of the mood the user finds acceptable for the shelf home. No code, assets, layout values or artwork were taken, and KireiBox deliberately uses its own visual style |
| Japanese bunko spine and obi conventions (電撃文庫, MF文庫J, 新潮文庫, 岩波文庫) | Printed books, observed | — | Reference only for the label layout (publisher mark, vertical title, catalogue number, obi band). No artwork, logos or text from these imprints are used |

## Tutorial screenshots

The first-use Winlator tutorial (`app/src/main/java/com/kireibox/ui/library/WinlatorGuide.kt`) shows annotated screenshots in `app/src/main/res/drawable-nodpi/winlator_guide_*.webp`, taken on an Android emulator with a throw-away container and a placeholder game. They only show other programs' user interfaces; no code or other assets of those programs are included.

| Screenshot | Shows | License note |
| --- | --- | --- |
| `winlator_guide_installing`, `_add`, `_form`, `_confirm`, `_done` | The [winlator-cn](https://github.com/hostei33/winlator-cn) app (release v0.4.11.2, `WinlatorCN-261005-2.0.4.11.2.apk`, SHA-256 `632aaca1eae204a828b66f4a3ab21f3e6b284746c1d0f8701950fd7f480ef70b`, installed on the emulator only): the first-run system file install, the container list, the new container form | LGPL-2.1 (as declared by the repository; it descends from [brunodev85/winlator](https://github.com/brunodev85/winlator), also LGPL-2.1). The APK was downloaded to test with and is not redistributed |
| `winlator_guide_download` | The GitHub release page of winlator-cn in a mobile browser, with the `.apk` asset marked | GitHub page layout; the asset list is the one the in-app 「下载 Winlator-CN」 button leads to |
| `winlator_guide_launch` | KireiBox's own home card (generated placeholder cover and title, no game artwork) | KireiBox |

## Native binary inventory

The following SHA-256 values identify every committed prebuilt `.so` file. Sizes are decimal bytes.

| Repository path | Size | SHA-256 |
| --- | ---: | --- |
| `engine/src/main/jniLibs/arm64-v8a/libandroidx.graphics.path.so` | 10096 | `41e9a793c43a0f4fddb19e33f346bace464f30f888ba7b9eaf96294ea115bfb6` |
| `engine/src/main/jniLibs/arm64-v8a/libartemis.so` | 9292144 | `cb2b58d8080b29529b27a8453f602646ab5f13ae5d4acc59b673c27c27e2d9cc` |
| `engine/src/main/jniLibs/arm64-v8a/libartemis-compatible.so` | 7506728 | `48e72b81092d30144af4a8362eb47f04c71d2e5f03539a9c5b39030d4f72b8ee` |
| `engine/src/main/jniLibs/arm64-v8a/libartemis-compatible-v2.so` | 9304328 | `75ffde0ad3a8c58fd82a3f797131686eb66ed7468a7db6452be7932718c44b35` |
| `engine/src/main/jniLibs/arm64-v8a/libbytehook.so` | 324440 | `b9e411557b38142d847681fd879b15bb84b038e4339fc8cd5ca2621d252ef429` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libbz2.so` | 69248 | `22aabe3cb98a6e073571b372558e17a07d0ced8cd198cdca1bfc13e2b1a3da04` |
| `engine/src/main/jniLibs/arm64-v8a/libffmpeg.so` | 10412024 | `bd89c37d6a20f313febaed24dc1b9713ded76cef7ea2395800f765ea6782849a` |
| `engine/src/main/jniLibs/arm64-v8a/libgame.so` | 27929688 | `ded611b9018cfca425e97d5f8aaaa5dff809c4bacefb66ba77806372ddb52b38` |
| `engine/src/main/jniLibs/arm64-v8a/libgame134.so` | 27375912 | `71f616c68db94caa7afccc60a20ba7ea48cbb562c762dbd91dd533593b5de238` |
| `engine/src/main/jniLibs/arm64-v8a/libijkffmpeg.so` | 11971808 | `6c1560dcd8fe81f9348d14f719c49e8e9d8b23c2bd4d142b2e4f23de71445972` |
| `engine/src/main/jniLibs/arm64-v8a/libijkplayer.so` | 364944 | `64c47d1d1d3a820524f33214238b11c2a6d40a9b25036624f07a71a0abf80666` |
| `engine/src/main/jniLibs/arm64-v8a/libijksdl.so` | 481352 | `b469d1fca009d52774d93c348a95ed5929d5ddd3c09bc95c6fd7b11af9e13d3e` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libjpeg.so` | 252296 | `58209b9e097facf39c0ba2630a8f1a05fdc489ea724e466ad111c181e8c4ff3e` |
| `engine/src/main/assets/libs/Yuri_0.7.6/liblua.so` | 286280 | `250c1dfc14a5315e91dd702af23412ef6a05f0a054e8de59899c151809bd4ecf` |
| `engine/src/main/jniLibs/arm64-v8a/libmmkv.so` | 597000 | `3850acf55b2c29bd3a3714ac84b7ab6ef402fedc61d9646209dd273d604d1bd1` |
| `engine/src/main/jniLibs/arm64-v8a/libONSPatch.so` | 6216064 | `ab99923f0be7a69c1ffd52dcc526d6ab80c88481a2a9ca2bac1574aeb103cfe1` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libonsyuri.so` | 745280 | `16edab5ddfcdc0e32c85e73fc51a1d81762f7965cafbb456dde131a5b1aca7fa` |
| `engine/src/main/jniLibs/arm64-v8a/librfvp.so` | 11508184 | `f6eef4d9d1fa4ce696defbf84efe14ea9238d44415ad8e6e6cdd60985f4f0dd9` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libSDL2.so` | 1411840 | `3d1358ef74d5079bf69ce4f3926a7f489b80b583694aa209189b9dbe42a11508` |
| `engine/src/main/jniLibs/arm64-v8a/libSDL2.so` | 1138192 | `4138eaf40d578e4e4146c07df9ec8dca218c375d395f10b6093aad9b06553903` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libSDL2_image.so` | 171184 | `240e0a0668adfafdced09c839b884f06a13b45f10d47a968a5cb8a1fbeb5e28c` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libSDL2_mixer.so` | 216792 | `fa1ca8dcbb06654485a10a40f90a6ecc7287471a597f9e58acd78baf1a2ef2bb` |
| `engine/src/main/assets/libs/Yuri_0.7.6/libSDL2_ttf.so` | 749512 | `4dd8dfa46bd77b294a5bdc2ed26ee238068c232d7b555e44ccfd7639972dee19` |
| `engine/src/main/jniLibs/arm64-v8a/libshadowhook.so` | 79464 | `5afb272443eafb5c6ccabf4bb019e49840aa0a22698930164a8ac0fd25de684a` |
| `engine/src/main/jniLibs/arm64-v8a/libshadowhook_nothing.so` | 1112 | `f2cc6a6f94d7361be915daafff1d25b7b3af34972e7308ac540982cfd608bd32` |
| `engine/src/main/jniLibs/arm64-v8a/libsiglus.so` | 17283576 | `7a5c6d2caaf8c4968f87eaddc19c4d3d93b8299bd6e4a0a994dee1129f0a531d` |

Inventory total: 26 files, 183,212,152 bytes (174.72 MiB).

## Dependency metadata

Java/Kotlin dependencies and their exact versions are declared in `gradle/libs.versions.toml`. Their own license terms continue to apply. Downstream redistributors should review the complete dependency graph and preserve any required notices when producing binaries.

If a provenance or license statement here is incomplete, please open an issue with the affected file path and supporting upstream information so it can be corrected without removing the original notice.

## Account authorization and metadata services

- [AppAuth for Android](https://github.com/openid/AppAuth-Android), Apache-2.0, is used for browser authorization and PKCE. KireiBox registers its own public clients.
- [NextMoe / 鲲Galgame](https://developer.nextmoe.dev/) provides aggregated catalog references and cover choices. Cover source, size, and content rating are preserved in the local metadata cache.
- The in-game walkthrough sheet reads NextMoe's public walkthrough charts and character pictures at run time; nothing is bundled. NextMoe derives the charts from [誠也の部屋](https://seiya-saiga.com/) and sagaoz (foolmaker) walkthrough pages, which keep their own rights; the sheet names the source page and date, and only pictures NextMoe rates safe are shown.
- [Bangumi](https://bangumi.tv/), [Hikarinagi](https://www.hikarinagi.org/), and [VNDB](https://vndb.org/) retain ownership and terms for their catalog data and images. Connecting an account does not transfer credentials to image hosts.

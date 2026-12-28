<div align="center">

<img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="FNative">

# FNative

**The real Factorio, running natively on your Android phone.**

[![Release](https://img.shields.io/github/v/release/Fagarester/factory?label=release&color=e39827)](../../releases/latest)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3ddc84)](#requirements)
[![ARM64](https://img.shields.io/badge/CPU-ARM64-blue)](#requirements)
[![License: MIT](https://img.shields.io/badge/license-MIT-lightgrey)](LICENSE)

[Download](../../releases/latest) · [Features](#features) · [Getting started](#getting-started) · [How it works](#how-it-works) · [Credits](#credits)

</div>

---

FNative runs **your own copy of the official Factorio for Linux ARM64** on a phone or tablet. There is no emulator, no
Linux environment and no X server: the game's own program runs on the phone's CPU, inside the app's process, and draws
straight through the phone's graphics driver.

> **You need to own Factorio.** The app contains no game files. FNative is an unofficial fan project: free,
> non-commercial, not affiliated with or endorsed by Wube Software. Factorio is a trademark of Wube Software.

## Features

**Graphics**
- Two renderers: OpenGL ES 3.2 and a native Vulkan renderer written for this game
- Native BC textures where the GPU has them, ASTC or ETC2 with an on-disk cache where it does not
- Resolution scale with Snapdragon GSR upscaling, changeable while playing
- Custom Vulkan drivers such as Turnip on Adreno GPUs

**Frame generation** (Vulkan renderer)
- Shows a new frame between every two of the game's: 60 become 120, and up to 240 on a screen that can show them
- *Native*: the frame between is drawn anew from the game's own sprites, each half way. The best picture, the most work
- *Standard*: the finished pictures are moved by the known ways of the camera and of each sprite
- *Light*: only the camera's movement becomes smoother, for very little work
- *Neural network*: a small network of our own finds the movement from two frames, on the NPU of recent Snapdragon chips
- Menus, map and text are not touched, so they stay sharp. The speed of the factory (UPS) does not change

**Controls**
- Touch controls made for Factorio: stick, multi-function keys, themes, a tutorial
- A layout editor over the running game, with profiles you can save and share
- Your own buttons in Lua
- Gamepad, mouse and keyboard; vibration; a keyboard in the game's style
- A quick bar panel with the game's own items and counts

**Playing together**
- Play over the internet without a server: one phone hosts, the others scan its QR invite
- End-to-end encrypted, with chat and a walkie-talkie

**Performance**
- HUD with FPS (the game's own and what the screen shows), UPS, watts, CPU, GPU, RAM and ping
- Keeps running in the background if you want it, with both renderers
- FPS limit that saves battery and leaves the speed of the factory alone; with frame generation, 30 can be shown as 60
- Sounds kept in memory at 32, 16 or 8 bits, switched while playing
- Optional compression of the game's textures and sounds to save storage
- A performance test on the first start that picks the graphics settings

**Steam and factorio.com**
- Download the game you own from Steam, choose its version, add or remove Space Age
- The build from factorio.com updates itself in its own menu, or becomes the Steam version with one button
- Saves synchronised with Steam Cloud, with a copy of every save that gets replaced
- Your Steam achievements with their progress, the base game's and Space Age's; new ones earned on the phone can go to your
  Steam account (can be switched off)
- Sign-in with a password or a QR code. The password is not stored; the sign-in key is encrypted by Android Keystore
- The key to factorio.com is kept inside the app, not in the game folder

The interface is available in 14 languages.

## Requirements

| | |
|---|---|
| **System** | Android 10 or newer, 64-bit ARM |
| **Graphics** | OpenGL ES 3.2; Vulkan is optional, frame generation needs it |
| **Neural network** | Optional: Android 12 and one of the Snapdragon chips [below](#which-file) |
| **Game** | Factorio for Linux ARM64, 2.1.19 or newer |
| **Storage** | About 2.5 GB for the base game, more with Space Age |

## Getting started

1. Download the APK [for your chip](#which-file) from [Releases](../../releases/latest) and install it.
2. Start it and allow access to files: the game runs from its folder on the phone's storage.
3. Choose the game: a folder, or the `.tar.xz` archive of the Linux ARM64 build from
   [factorio.com](https://www.factorio.com/download), or sign in to Steam and download it there. To look first, download the free demo from the app.
4. Play. The gear on the screen opens controls, graphics, performance, network, chat and Steam.

### Which file

The files differ only in the part for the NPU, that is the neural network of the frame generator. Everything else, the other three kinds
of frame generation included, is in each of them. With a file for another chip the game works too, only without the neural network.

| File | Chip | Neural network (NPU) |
|---|---|---|
| `FNative-<version>-V81.apk` | Snapdragon 8 Elite Gen 5 (SM8850), 8 Gen 5 (SM8845) | yes, experimental |
| `FNative-<version>-V79.apk` | Snapdragon 8 Elite (SM8750) | yes |
| `FNative-<version>-V75.apk` | Snapdragon 8 Gen 3 (SM8650) | yes, experimental |
| `FNative-<version>-V73.apk` | Snapdragon 8 Gen 2 (SM8550), 8s Gen 3 (SM8635), 7+ Gen 3 (SM7675) | yes, experimental |
| `FNative-<version>-V69.apk` | Snapdragon 8+ Gen 1 (SM8475), 8 Gen 1 (SM8450) | yes, experimental |
| `FNative-<version>-V68.apk` | Snapdragon 888 (SM8350) | yes, experimental |
| `FNative-<version>.apk` | every other chip: MediaTek, Exynos, Tensor, other Snapdragons; or when in doubt | no |

"Experimental" means that the network gives the right answers for that NPU, but its speed inside the game is not measured there. When an
NPU is too slow, the light kind works instead. The app's own update check offers the file for your chip.

## Achievements on Steam

"Отправлять достижения в Steam" (Send achievements to Steam) on the Steam page is on by default. An achievement the game gives
appears in your Steam account within seconds; the counters of the others follow with your saves, every five minutes and when you
leave the game. The game's own rules apply: with mods nothing counts. What an old save gives right after it is loaded is not sent
by itself, the app asks first. Sending is FNative's own feature, built on the open JavaSteam library. An achievement stays in your
account once it is there.

## How it works

```
 Factorio (official Linux ARM64 program)
      │  C library, threads, TLS             │  SDL3, desktop OpenGL
      ▼                                      ▼
 loader/  glibc → Android bionic        fnsdl/  OpenGL → OpenGL ES 3.2 or Vulkan
      │                                      │
      └──────────────► Android ◄─────────────┘
```

| Part | What it does |
|---|---|
| [`loader/`](loader) | ELF loader for the game: glibc to bionic, TLS, small hooks for the app (UPS, quick bar, game state, ping), mimalloc |
| [`fnsdl/`](fnsdl) | SDL3 layer, OpenGL to OpenGL ES, texture formats and caches, upscaling, the Vulkan renderer, frame generation |
| [`android/`](android) | The app: first start, on-screen controls, gear menu, multiplayer, Steam |
| [`fntex/`](fntex), [`fnxz/`](fnxz) | Texture and sound compression; fast unpacking of the game's archive |
| [`common/`](common) | Log categories shared by the native parts |

Further reading: [controls and Lua](docs/CONTROLS.md) · [layout profiles](docs/PADS.md) · [network](docs/NETWORK.md) ·
[Vulkan renderer](docs/NVK.md) · [Steam](docs/STEAM.md) · [logs](docs/LOGS.md). Some of these are in Russian.

## Building

The scripts in [`tools/`](tools) build each native part with the Android NDK; `tools/build-apk.sh` puts the APK together.
[`third_party/README`](third_party/README) lists the sources that are fetched separately. Without Qualcomm's library, which is not part
of this repository, the build has no neural network and all the rest. The scripts expect an ARM64
Linux host and may need their paths adjusted.

## Credits

Thanks to **[Wube Software](https://www.factorio.com)** for Factorio and for its official Linux ARM64 build.

FNative stands on the work of these projects:

| Project | Used for | License |
|---|---|---|
| [SDL3](https://github.com/libsdl-org/SDL) | window, input, sound | zlib |
| [mimalloc](https://github.com/microsoft/mimalloc) | memory allocation | MIT |
| [Snapdragon GSR](https://github.com/SnapdragonStudios/snapdragon-gsr) | upscaling | BSD-3-Clause |
| [volk](https://github.com/zeux/volk) | loading Vulkan | MIT |
| [glslang](https://github.com/KhronosGroup/glslang) | shaders of the Vulkan renderer | BSD-3-Clause and others |
| [libadrenotools, linkernsbypass](https://github.com/bylaws/libadrenotools) | custom Vulkan drivers | BSD-2-Clause |
| [astcenc](https://github.com/ARM-software/astc-encoder) | ASTC textures | Apache-2.0 |
| [Lua](https://www.lua.org) | your own controls | MIT |
| [Opus, Ogg, Vorbis](https://xiph.org) | walkie-talkie, sound compression | BSD-3-Clause |
| [XZ Utils](https://tukaani.org/xz/), XZ for Java | unpacking the game's archive | 0BSD / public domain |
| [ZXing](https://github.com/zxing/zxing) | QR codes | Apache-2.0 |
| [JavaSteam](https://github.com/Longi94/JavaSteam) | Steam's protocol | MIT |
| [OkHttp](https://github.com/square/okhttp), [Kotlin](https://github.com/JetBrains/kotlin) and its coroutines | network, needed by JavaSteam | Apache-2.0 |
| [Protocol Buffers](https://github.com/protocolbuffers/protobuf) | needed by JavaSteam | BSD-3-Clause |
| [Bouncy Castle](https://www.bouncycastle.org) | cryptography | Bouncy Castle (MIT-style) |
| [Zstandard](https://github.com/facebook/zstd), [zstd-jni](https://github.com/luben/zstd-jni) | unpacking Steam downloads | BSD |
| [Qualcomm AI Runtime](https://www.qualcomm.com/developer/software/qualcomm-ai-engine-direct-sdk) | running the neural network on the NPU; only inside the APKs named after an NPU | Qualcomm's own; its text and notices are in those APKs |

Thanks also to **[Winlator](https://github.com/brunodev85/winlator)**, whose on-screen controls inspired the layout
profiles, and to the **[Mesa](https://www.mesa3d.org)** developers for Turnip, which can be used as a custom driver.
No code of either is included here.

FNative is written by Claude (Anthropic's AI) under Fagarester's direction.

## License

[MIT](LICENSE). The projects above keep their own licenses.

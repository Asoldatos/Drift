# Drift - notes for whoever works on this next

3D photos and live wallpapers for Android. The owner is not a developer: explain in plain words.

## Layout
- `core/`  plain Kotlin, no Android: scene building, file format, tilt maths, renderer (via the small `Gl` interface). All tests are here.
- `tools/` desktop debug tool (`tools loop <out> <scene>...` renders the movement frames for `docs/`). `./debug.sh photos/x.jpg` runs the same builder and renderer in software OpenGL and writes images to `debug-out/`. `SHIFT=0.07 ./debug.sh ...` exaggerates the movement.
- `app/`   the Android app: Compose UI, wallpaper service, export.

## Decisions
- **Depth: Depth Anything V2 Small, 8-bit, ONNX Runtime on the CPU.** The brief preferred Depth Anything 3 Small. Compared on 6 photos: the published LiteRT file only takes 504x896 portrait input, so other shapes are squashed; it lost hair strands and misread sky. V2 takes any shape and is half the size. `DepthKind.DISTANCE` is kept and tested in case V3 returns.
- **Fill: MI-GAN (MIT).** Compared with LaMa-Dilated on 5 photos: cleaner next to outlines, 3x faster, 6x smaller. It invents objects deep inside large holes, so only a band is painted and `sane()` limits it.
- CPU only: same result on every phone, no GPU driver surprises, inside the time budget. 
- Sheets are stored as premultiplied `photo - (1 - a) * background`, so stacking them returns the photo exactly. `least()` gives soft hair edges for free.
- The photo is peeled from the front, up to 3 sheets. The cut is a smooth surface through the middle of every depth step, so continuous ground never shows a seam.
- Scene file: own lossless format with CRC per strip; written to a temp file and renamed.
- The paint behind a subject may only use colours typical of the visible background nearby (average and spread, not extremes).
- The 6% border around the photo is mirrored, but only as far as the depth stays the same, so a head near the edge does not appear twice.
- New scenes start framed on the subject (`Framing.suggest`), because a wide photo on a tall phone would otherwise cut it.
- A picture is flat (one sheet, tiny movement) when the raw depth range is under .76 or its short side is under 24 px.
- "Remove animations" stops everything that moves by itself. Tilt still works because it follows the hand.
- ONNX Runtime's manifest asks for internet access. Ours removes it. Keep it that way: the About screen promises it.
- No home screen widget: Android widgets can't play smooth motion without constant updates, which costs battery.

## Wallpaper
- Android only lets the person confirm a live wallpaper. We store the chosen scene as `Screens.pending`, open the system preview, and the new engine claims it in `onCreate` (not every system calls `onApplyWallpaper`). If Android keeps the old engine, `MainActivity` hands the scene over after 6 s.
- Once Drift runs on a screen, scenes are swapped directly without the system preview.
- A deleted scene that is still on a screen only leaves the library; its files go when no screen uses it.

## Building
- `./gradlew :core:test :app:assembleRelease`. Release signing needs `signing.properties` and `drift.keystore` (not in git). Without that same key, phones refuse updates over an installed copy.
- `-Pabis=x86_64` for an emulator. `-PdepthArea=20000` gives the depth model a tiny picture so a software-only emulator can finish. Never ship that.
- Emulator without KVM: `ANDROID_I_WANT_MY_TCG=yes emulator -accel off -gpu swangle`, then as root before the framework starts: `setprop ro.hw_timeout_multiplier 20` and `setprop debug.hwui.drawing_enabled 1`. Tilt: `adb emu sensor set gyroscope-uncalibrated 0:0.35:0:0:0:0`.
- `PHONE=1` makes the desktop tool also write ready scene folders to `debug-out/phone/`, to push into the app's `files/scenes`.

## Known problems
- Never measured on a real phone: frame rate, battery use, creation time, tilt feel, lock screen on Nothing OS.
- Very loose hair can leave faint ghosts at the far end of the tilt. Busy group photos are held to a small movement so nothing stretches.
- Android drops a live wallpaper when its app is force-stopped (checked on Android 16). Restart of the Android system, updates and a killed process are fine.
- Builds with a tiny `depthArea` also use a simple smooth fill instead of MI-GAN (`Creator.kt`), because MI-GAN never finished in software emulation. So MI-GAN and the full-size depth model have run on the desktop with the same code and model files, but not yet to the end on Android.

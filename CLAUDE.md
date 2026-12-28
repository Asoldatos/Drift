# Drift - notes for whoever works on this next

3D photos and live wallpapers for Android. The owner is not a developer: explain in plain words.

## Layout
- `core/`  plain Kotlin, no Android: scene building, file format, tilt maths, renderer (via the small `Gl` interface). All tests are here.
- `tools/` desktop debug tool. `./debug.sh photos/x.jpg` runs the same builder and renderer in software OpenGL and writes images to `debug-out/`. `SHIFT=0.07 ./debug.sh ...` exaggerates the movement.
- `app/`   the Android app: Compose UI, wallpaper service, export.

## Decisions
- **Depth: Depth Anything V2 Small, 8-bit, ONNX Runtime on the CPU.** The brief preferred Depth Anything 3 Small. Compared on 6 photos: the published LiteRT file only takes 504x896 portrait input, so other shapes are squashed; it lost hair strands and misread sky. V2 takes any shape and is half the size. `DepthKind.DISTANCE` is kept and tested in case V3 returns.
- **Fill: MI-GAN (MIT).** Compared with LaMa-Dilated on 5 photos: cleaner next to outlines, 3x faster, 6x smaller. It invents objects deep inside large holes, so only a band is painted and `sane()` limits it.
- CPU only: same result on every phone, no GPU driver surprises, inside the time budget. 
- Sheets are stored as premultiplied `photo - (1 - a) * background`, so stacking them returns the photo exactly. `least()` gives soft hair edges for free.
- The photo is peeled from the front, up to 3 sheets. The cut is a smooth surface through the middle of every depth step, so continuous ground never shows a seam.
- Scene file: own lossless format with CRC per strip; written to a temp file and renamed.

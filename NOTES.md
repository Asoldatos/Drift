# Notes on how Drift is built

This is the "why is it like this?" file. If something in the code looks odd, the reason is probably here.

## Finding your way around

- **`core/`** is where the interesting part lives: building scenes, the file format, the tilt maths and the renderer. It's plain Kotlin with no Android in it, so it runs and gets tested on a normal computer.
- **`app/`** is the Android side: the screens, the wallpaper service and the exports.
- **`tools/`** renders scenes on a desktop. Run `./debug.sh photos/x.jpg` and look in `debug-out/`. It's the quickest way to see what a change does to an edge. Put `SHIFT=0.07` in front to exaggerate the movement and make mistakes easier to spot.

`tools loop <out> <scene>...` makes the moving pictures for the README.

## Picking the models

**Depth Anything V2 Small finds the depth.** Version 3 looked like the obvious choice, but the ready-made mobile file only accepts one portrait shape, so every other photo got squashed. It also lost strands of hair and misread skies. V2 takes any shape and is half the size. The code can still handle V3's kind of depth, in case a better file turns up.

**MI-GAN paints what was hidden.** Next to LaMa it gave cleaner edges, ran about three times faster and was six times smaller. Its bad habit is inventing objects in the middle of big holes. So it only paints a band near the edge, and its colours have to match the background around it.

Both run on the processor, not the graphics chip. It's less exciting, but it avoids a whole family of driver bugs that only show up on certain phones.

## How a scene is put together

The photo is peeled from the front into at most three layers. Each cut runs through the middle of a jump in depth, so ground that slopes away smoothly never gets a visible seam.

The layers are stored so that stacking them gives back the original photo. That's why a scene at rest looks just like the picture you took. Soft hair edges come out of the same trick.

A few smaller rules, each added because a real photo went wrong:

- The border is mirrored to give the picture room to move, but only as far as the depth stays the same. Without that, a head near the top got a second one above it.
- New scenes start centred on the subject. Otherwise a wide photo on a tall phone cuts people in half.
- Photos with almost no depth, like a wall or a screenshot, stay in one layer and barely move. Faking depth there looks awful.

Scene files are checked for damage when they load. They're written to a temporary file first, so a crash can't leave half a scene behind.

## Living with Android's wallpaper rules

An app can't set a live wallpaper by itself. The person has to confirm it in Android's own preview. So Drift remembers the chosen scene, opens the preview, and the wallpaper picks the scene up when it starts. Once Drift is on a screen, changing scenes is instant.

Force stopping the app makes Android throw the wallpaper away. Nothing in Drift can prevent that. App updates are fine, and so was restarting the Android system on the emulator.

A deleted scene that's still on a screen disappears from the library, but its files stay until nothing uses them.

## Promises to keep

- **No internet permission.** ONNX Runtime quietly asks for it, and the app's manifest takes it out again. Check this whenever that library is updated.
- **Nothing moves by itself when "Remove animations" is on.** Tilt still works, because it follows your hand.
- **No widget for now.** Smooth motion in a widget means constant updates, and that costs too much battery.

## Building it

```
./gradlew :core:test :app:assembleRelease
```

A signed release needs `signing.properties` and `drift.keystore`, which are not in the repository. Lose that key and nobody can update the app they already have, so keep a backup.

For an emulator, add `-Pabis=x86_64`. If it's painfully slow, `-PdepthArea=20000` shrinks the depth step and swaps MI-GAN for a simple blur. That's for testing only. Never release a build made with it.

<details>
<summary>Running an emulator on a machine without hardware acceleration</summary>

<br>

Start it with `ANDROID_I_WANT_MY_TCG=yes emulator -accel off -gpu swangle`. Then, as root and before Android's interface starts:

```
setprop ro.hw_timeout_multiplier 20
setprop debug.hwui.drawing_enabled 1
```

To fake a tilt: `adb emu sensor set gyroscope-uncalibrated 0:0.35:0:0:0:0`

With `PHONE=1`, the desktop tool also writes finished scenes to `debug-out/phone/`. Copy them into the app's `files/scenes` to skip the slow part.

</details>

## Still on the list

- Measure frame rate, battery use and creation time on real phones.
- Very loose hair can leave faint ghosts at full tilt.
- Busy group photos are held to a small movement so nobody gets stretched. It's safe, but could be bolder.

## The website

`site/` is plain HTML, CSS and JavaScript. There is no build step: Vercel serves the folder as it is and updates on every push to `main`.

- `drift.js` is the app's renderer and tilt tracker rewritten for WebGL. If the maths in `core/` changes, change it there too.
- `main.js` runs the page. Only what's on screen gets drawn.
- `export.py` turns finished scenes into the small files in `site/scenes/`. The steps are at the top of the file.
- The download buttons point straight at the 1.0 APK, so update both links in `index.html` with each release.

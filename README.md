# Drift

**Turn any photo into a 3D scene, and live with it as your wallpaper.**

Tilt your phone and the photo opens up like a window: the subject stays almost still while the background slides behind it. Everything happens on your phone.

<p>
  <img src="docs/drift.gif" width="250" alt="A portrait moving gently in 3D">
  <img src="docs/library.jpg" width="250" alt="The Drift library">
  <img src="docs/scene.jpg" width="250" alt="A finished scene in full screen">
</p>

## Download

Get the APK from the [latest release](../../releases/latest) and follow [INSTALL.md](INSTALL.md). It needs Android 10 or newer.

## What it does

- Makes a 3D scene from any photo, picked in the app or shared from your gallery
- Live wallpaper for the home screen, the lock screen or both (some brands limit the lock screen)
- Depth, focus point, motion, zoom and position controls
- A clock that sits behind your subject on the home screen
- Shuffles scenes on every unlock, every hour or every day
- Exports a looping video or a left and right image pair
- English and Greek

## Private by design

No account, no ads, no analytics. Drift does not even ask for internet permission.

## Good to know

This is version 1.0. It has mostly been tested on an emulated Android 16 phone. Battery use and frame rate have not been measured yet, and very loose hair can show faint ghosts at full tilt. If a photo goes wrong, please open an issue with a screenshot.

## Build it

```
./gradlew :core:test :app:assembleRelease
```

You need JDK 21, the Android SDK, and your own `drift.keystore` and `signing.properties` for a signed release. [CLAUDE.md](CLAUDE.md) explains the design decisions.

## Built with

Depth Anything V2 Small (Apache-2.0), MI-GAN (MIT), ONNX Runtime (MIT), Commissioner (SIL OFL 1.1), Kotlin and Jetpack Compose (Apache-2.0). Full texts are in the app and in `app/src/main/assets/licences`. Photos in the screenshots are from Unsplash.

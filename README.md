<p align="center">
  <img src="docs/hero.webp" width="100%" alt="Drift. Three phones showing a mountain, a dog and a portrait, each moving gently in 3D">
</p>

<p align="center">
  <a href="https://github.com/Asoldatos/Drift/releases/latest"><img src="docs/download.png" height="58" alt="Download for Android"></a>
</p>

<p align="center">
  <a href="https://drift-wallpaper.vercel.app"><b>Try it in your browser</b></a>
</p>

<p align="center">
  Android 10 or newer &nbsp;·&nbsp; English and Greek &nbsp;·&nbsp; No ads, no account, no internet permission
</p>

Tilt your phone and an ordinary photo opens up like a window. The subject stays almost still, the background slides behind it, and when you stop, it looks just like the photo you took. Set it as your wallpaper and it does that every time you pick up your phone.

## How it works

<img src="docs/how.webp" width="100%" alt="A photo of a dog, the depth Drift finds in it, and the finished scene seen from the side">

All of this happens on your phone. The AI models come inside the app, so it works in airplane mode.

## A look inside

<img src="docs/screens.webp" width="100%" alt="Five screens: the start screen, the library, the clock behind a dog, the adjustments and the wallpaper choices">

- **Live wallpaper** for your home screen, lock screen or both. A few phone brands don't allow live wallpapers on the lock screen.
- **Clock behind your subject** on the home screen.
- **Your own touch:** depth, tilt sensitivity, focus point, zoom and position.
- **Shuffle** between scenes on every unlock, every hour or every day.
- **Share it** as a looping video, or as a left and right image pair.
- **Easy on the battery by design:** nothing is drawn while the wallpaper is hidden, and it rests in battery saver.

## Get Drift

1. Download the APK from the [latest release](https://github.com/Asoldatos/Drift/releases/latest).
2. Open it on your phone and allow the install.
3. Tap **Choose a photo**, then **Set as wallpaper**.

Play Protect may warn you because Drift isn't on the Play Store. The [install guide](INSTALL.md) covers that and a few tips.

## Your photos stay yours

Drift doesn't ask Android for internet permission, so it can't upload anything. There is no account, no analytics and no ads.

## Still early

This is version 1.0. It runs on a Nothing Phone (3a) Pro, and most testing was done on an emulated Android 16 phone. Battery use and frame rate haven't been measured yet, and very loose hair can leave faint ghosts at full tilt.

Did a photo come out wrong, or does it run well on your phone? [Open an issue](https://github.com/Asoldatos/Drift/issues) with your phone model and a screenshot. It really helps.

<details>
<summary><b>For developers</b></summary>

<br>

Kotlin, Jetpack Compose and OpenGL ES. The photo is split into up to three layers along its depth steps, the hidden parts are painted in, and a small renderer moves the layers against each other.

| Folder | What's in it |
| --- | --- |
| `core/` | Scene building, file format, tilt maths and renderer in plain Kotlin, with the tests |
| `app/` | The Android app, wallpaper service and export |
| `tools/` | A desktop tool that renders scenes without a phone |
| `site/` | The website, plain HTML and JavaScript with the same renderer in WebGL |

```
./gradlew :core:test :app:assembleRelease
```

You need JDK 21, the Android SDK, and your own `drift.keystore` and `signing.properties`. [NOTES.md](NOTES.md) explains why things are the way they are.

</details>

## Thanks to

[Depth Anything V2 Small](https://github.com/DepthAnything/Depth-Anything-V2) (Apache-2.0), [MI-GAN](https://github.com/Picsart-AI-Research/MI-GAN) (MIT), [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT), the [Commissioner](https://github.com/kosbarts/Commissioner) typeface (SIL OFL 1.1), and the photographers of [Unsplash](https://unsplash.com), whose photos appear in the pictures above.

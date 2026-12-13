<p align="center">
  <img src="docs/framed.jpg" alt="Framed" width="100%">
</p>

<p align="center">
  <strong>A camera and film editor for Android</strong><br>
  Get framing guidance as you shoot, find a second composition in the same photo, and finish it with a film look.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-29292D?style=flat-square&amp;logo=android&amp;logoColor=F4CD54&amp;labelColor=161619" alt="Android 8.0 and up">
  <img src="https://img.shields.io/badge/Kotlin-2.3.20-29292D?style=flat-square&amp;logo=kotlin&amp;logoColor=F4CD54&amp;labelColor=161619" alt="Kotlin 2.3.20">
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-29292D?style=flat-square&amp;logo=jetpackcompose&amp;logoColor=F4CD54&amp;labelColor=161619" alt="Jetpack Compose">
  <a href="https://github.com/Hexvoid-zero/Framed/stargazers"><img src="https://img.shields.io/github/stars/Hexvoid-zero/Framed?style=flat-square&amp;logo=github&amp;logoColor=F4CD54&amp;labelColor=161619&amp;color=F4CD54&amp;label=Stars" alt="GitHub stars"></a>
</p>

<p align="center">
  <a href="https://github.com/Hexvoid-zero/Framed/releases/latest/download/Framed.apk"><img src="docs/download.svg" width="236" height="52" alt="Download the latest signed Framed APK"></a><br>
  <sub>Android 8.0+ &nbsp;·&nbsp; <a href="#install">Install guide</a> &nbsp;·&nbsp; <a href="https://github.com/Hexvoid-zero/Framed/releases/latest">Release notes and checksum</a></sub>
</p>

<p align="center">
  <a href="#camera-modes">Camera modes</a> &nbsp;·&nbsp;
  <a href="#film-lab">Film Lab</a> &nbsp;·&nbsp;
  <a href="#build-and-run">Build and run</a> &nbsp;·&nbsp;
  <a href="#privacy">Privacy</a> &nbsp;·&nbsp;
  <a href="#star-history">Star history</a>
</p>

<p align="center">
  <a href="https://raw.githubusercontent.com/Hexvoid-zero/Framed/main/docs/Framed.mp4">
    <img src="docs/showcase.webp" alt="Framed in motion. See Auto and Pro, a Hidden Shot crop of a hiker on a ridge, film looks and export controls." width="860">
  </a>
</p>

<p align="center">
  <a href="https://raw.githubusercontent.com/Hexvoid-zero/Framed/main/docs/Framed.mp4"><strong>▶ Full showcase with sound</strong></a>
  &nbsp; <sub>24 seconds &nbsp;·&nbsp; 1080p &nbsp;·&nbsp; MP4 &nbsp;·&nbsp; 15 MB</sub>
</p>

## Install

1. [Download Framed.apk](https://github.com/Hexvoid-zero/Framed/releases/latest/download/Framed.apk) on your Android phone.
2. Open the file. If Android asks, allow your browser or file manager to install apps from this source, then tap **Install**. You can turn that permission off afterward.
3. Open **Framed** and grant camera access. No account or API key is required.

> **Switching from a debug build?** Android cannot update an app signed with a different key. Export any photos and edits you want to keep before uninstalling the debug build. Uninstalling clears private app data.

## Camera modes

| Mode | When to use it | How it works |
| :--- | :--- | :--- |
| **Auto** | Your subject is moving. | Tracks the subject and guides your position, tilt and zoom in the viewfinder. |
| **Pro** | You have time to line up a shot. | Evaluates framing and zoom, then meters on the subject using a supported rear camera. |
| **Hidden Shot** | You spot a small detail in a wide scene. | Searches the captured image for up to three alternate compositions. Compare them in **Frames** or return to the original. |
| **Night** | The light is fading. | Aligns and combines a burst of exposures to reduce noise. |
| **Panorama** | The scene stretches beyond the viewfinder. | Stitches overlapping exposures as you pan across the scene. |

## Film Lab

<img src="docs/film-lab.jpg" alt="The same mountain ridge with four Framed looks, from left to right — Alpine, Honey, Graphite and Indigo." width="100%">

Start with **Original**, try one of **34 film looks**, or use a suggested color grade. Adjust light and curves, tune individual colors, then refine texture, clarity and noise reduction. Leave the photo edge to edge or add a print border with capture details.

### Export sizes

Every mode supports **4K** (3,840 pixels on the long edge) and **8K** (7,680 pixels). Framed renders the JPEG in tiles, keeps the aspect ratio and counts any border in the final size.

The available lenses, sensor resolutions and RAW support depend on what the phone exposes through Camera2. If a crop has fewer pixels than the selected export size, Framed upscales it. For the most detail, start with a high-resolution capture and leave room for a modest crop.

## Build and run

Use Android Studio, JDK 17, Android SDK 36 and a camera-equipped device running Android 8.0 or later.

1. Clone the project and open the `Framed` directory in Android Studio.

   ```sh
   git clone https://github.com/Hexvoid-zero/Framed.git
   cd Framed
   ```

2. Sync Gradle, select your phone and run the **app** configuration.
3. Grant camera access. Try **Auto** first, then open a capture in **Film Lab**.

<details>
<summary><strong>Run the unit tests and build a debug APK</strong></summary>

On Windows, run

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

On macOS or Linux, run

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Check camera sessions, image quality and GPU rendering on a physical device.

</details>

<details>
<summary><strong>Explore the source</strong></summary>

| Area | Entry points |
| :--- | :--- |
| Capture | [Camera selection](app/src/main/java/app/framed/camera/camera/BestCameraSelector.kt) · [Camera2 sessions](app/src/main/java/app/framed/camera/camera/Camera2Controller.kt) |
| Composition | [Crop search](app/src/main/java/app/framed/camera/coaching/CompositionSearch.kt) · [Subject tracking](app/src/main/java/app/framed/camera/coaching/LiveSubjectTracker.kt) |
| Editing | [Film presets](app/src/main/java/app/framed/camera/presets/FilmLookPresets.kt) · [Suggested grades](app/src/main/java/app/framed/camera/editing/AiProGradeEngine.kt) |
| Rendering | [OpenGL ES shaders](app/src/main/java/app/framed/camera/gl/FilmLabShaders.kt) · [Offscreen renderer](app/src/main/java/app/framed/camera/gl/OffscreenFilmRenderer.kt) |
| Tests | [JVM test suite](app/src/test/java/app/framed/camera) |

</details>

## Privacy

**Framed starts with on-device analysis.** Hidden Shot crop selection and live subject tracking run locally.

To enable optional Gemini suggestions, enter your own API key in **Settings**. With a key configured, Auto and Pro can send a preview to Google for composition guidance. Opening the editor or regenerating grades can also send a resized image for color suggestions. Clear the key to return to local processing. Keep keys out of commits and distributed builds.

## Star history

<p align="center">
  <a href="https://www.star-history.com/#Hexvoid-zero/Framed&amp;Date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=Hexvoid-zero/Framed&amp;type=Date&amp;theme=dark">
      <img src="https://api.star-history.com/svg?repos=Hexvoid-zero/Framed&amp;type=Date" alt="GitHub stars for Hexvoid-zero/Framed over time" width="680">
    </picture>
  </a>
</p>

---

<p align="center">
  <sub>Showcase footage combines Framed controls captured with Artemis, sample photography and illustrative crops.<br>
  Film comparisons use Framed’s own color tables. Original music and sound design for Framed.</sub>
</p>

<p align="center">
  <sub>Photography by
  <a href="https://unsplash.com/photos/a-person-stands-on-a-mountain-peak-surrounded-by-clouds-hfbreSmE3D8">Joshua Earle</a>,
  <a href="https://unsplash.com/photos/a-lone-figure-stands-on-a-mountain-ridge-in-fog-og_pMXUWgfk">Tim Mudd</a> and
  <a href="https://unsplash.com/photos/person-standing-on-mountain-cliff-_Pf7qLg057k">William Poulos</a> on Unsplash.</sub>
</p>

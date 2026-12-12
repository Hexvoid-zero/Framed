# Framed

An Android camera and film editor for finding a photograph inside a wider scene. Built with Kotlin, Jetpack Compose, Camera2 and OpenGL ES 3.

## Shoot

| Mode | What happens |
| --- | --- |
| Auto | Scan the viewfinder, follow a subject and get live guidance on position, zoom and tilt. |
| Pro | Look for a strong composition, meter on the subject and capture using a supported rear camera. |
| Hidden Shot | Search the captured photo for details. Compare up to three crops in **Frames** or restore the full photo. |
| Night | Align and combine a burst to reduce noise. |
| Panorama | Pan across a scene to stitch overlapping captures. |

## Develop

Choose from 34 film looks or keep the original. Adjust light, individual colors, curves, clarity, texture and noise reduction. The editor offers suggested grades, reversible crops and optional print borders.

Select **4K** or **8K** to save or share a JPEG with a 3,840 or 7,680 pixel long edge, including any border. Framed preserves the aspect ratio and renders in tiles. The camera hardware and its Android driver determine native detail, available lenses and RAW support. Small crops are upscaled. A large export cannot recover missing detail.

## Run locally

Use Android Studio with JDK 17 or a compatible newer JDK, Android SDK 36 and a camera-equipped Android device running Android 8.0 or later. Open the repository root, sync Gradle and run the `app` configuration. Grant camera access to use the viewfinder.

On macOS or Linux, build and run the JVM tests with

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows, use

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Camera sessions, image quality and GPU rendering should also be checked on physical hardware.

## Optional Gemini assistance

The app starts with local analysis. To enable Gemini suggestions, enter your own key in Settings. Auto and Pro can send a preview to Google for composition guidance. With a key configured, opening the editor or regenerating grades can also send a resized image for color suggestions. Hidden Shot crop selection and live tracking run on device. Clear the key to return to local processing.

Keep personal API keys out of commits, screenshots and distributed builds.


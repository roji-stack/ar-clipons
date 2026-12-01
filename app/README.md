# Android app

Kotlin, OpenGL ES 3, ARCore (Stage 0). C++/NDK and the OpenVINS port arrive in Stage 3.

## Stage 0: phone-only (current)

World-pinned virtual windows on the phone, using ARCore as a stand-in for the clip-on's VIO.

| Mode | What you see |
|---|---|
| **Mono** | Camera passthrough with windows pinned in the room (normal phone AR) |
| **SBS** | Side-by-side stereo on black, the exact frame the glasses will get (black = transparent on birdbath optics). 63 mm IPD, 24° vertical FOV per eye |

Controls (the screen is the touchpad; the window under the centre of view is highlighted cyan):

- **Tap** empty space: new window, 1.5 m ahead (cycles Status → Clock → Help)
- **Press and hold** a highlighted window: it turns orange and follows your head; **drag up/down** while holding to push/pull (0.4–6 m)
- **Double tap** a highlighted window: close it
- **Mode** button: mono ↔ SBS

A Status window spawns automatically once tracking starts.

### Build and run

```bash
./gradlew installDebug     # Pixel 9a connected with USB debugging on
```
or open `app/` in Android Studio and press Run. Google Play Services for AR must be installed (it prompts on first launch).

### Code layout (`phone/src/main/java/io/github/rojistack/arclipons/`)

| File | Role |
|---|---|
| `pose/PoseProvider.kt` | `HeadPose` + `PoseProvider` interface. Stage 2/3 add IMU and VIO implementations |
| `pose/ArCorePoseProvider.kt` | ARCore session, display-oriented camera pose, passthrough |
| `display/DisplayTarget.kt` | `MonoPhoneTarget`, `SbsStereoTarget` (per-eye view/projection + viewport) |
| `windows/WindowManager.kt` | Window list, gaze pick, grab/carry, upright-facing orientation |
| `windows/WindowContent.kt` | Canvas-drawn content (clock, status, notes) + frame stats |
| `SceneRenderer.kt` | Frame loop: pose → windows → draw per eye |
| `MainActivity.kt` | Lifecycle, permissions, touch → GL thread |

### Next (Stage 1)

Render `SbsStereoTarget` to the glasses as a secondary display (`DisplayManager` + `Presentation`, 3840×1080 Full SBS or 1920×1080 Half SBS) while the phone screen becomes a plain touchpad.

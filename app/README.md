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

## Stage 0.5: app windows (real Android apps)

**+ App** opens any installed app (Chrome, Docs, Slack…) in its own pinned window. Each app runs on a
private virtual display (1280x800 @ 200 dpi, tablet layout) that renders straight into the window's texture.

Needs [Shizuku](https://shizuku.rikka.app/) (free, Play Store) because a normal app may not launch
other apps onto its own displays or inject input into them. Shizuku runs `apps/AppHostService` as the
adb shell user, the same technique as `scrcpy --new-display`. One-time setup: install Shizuku, turn on
Developer options → Wireless debugging, then start it from Shizuku (Start → via Wireless debugging).
Repeat the Start step after each reboot.

| Input (gaze cursor ring = pointer) | App window | Info window |
|---|---|---|
| Tap | Click at the ring | – (tap empty space: new info window) |
| Drag | Scroll / swipe in the app | – |
| Hold, then drag up/down | Carry, push/pull | Carry, push/pull |
| Two-finger tap / **Back** | Android Back | – |
| Double tap | Passed to the app | Close |
| **Close** button | Close the gazed window | Close the gazed window |

**Render budget.** Windows outside a 45° view cone are not drawn. App windows that have been out of
view for 1.5 s, or in view but not looked at for 30 s, are *paused*: their virtual display's surface is
detached, the display reports OFF and Android stops the app (onStop), so it costs no CPU/GPU or
composition. The last frame stays on the window, greyed out; looking at it resumes the app. Leaving
AR Clip-ons pauses every app window. Constants are at the bottom of `windows/WindowManager.kt`.

Known limits: apps that block capture (FLAG_SECURE: banking, DRM video) show black; an app that is
already open on the phone screen moves into the window; long-press inside apps is used for carrying
windows; paused apps stop playing in-app video (background audio services like Spotify keep playing).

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
| `windows/WindowManager.kt` | Window list, gaze pick + cursor, touch routing, grab/carry, view culling + pause policy |
| `windows/Windows.kt` | `CanvasWindow` (bitmap texture) and `AppWindow` (SurfaceTexture from a virtual display) |
| `windows/WindowContent.kt` | Canvas-drawn content (clock, status, notes) + frame stats |
| `apps/AppHost.kt` | Shizuku permission/binding; async calls to the shell-side service |
| `apps/AppHostService.kt` | Runs as shell via Shizuku: virtual displays, `am start --display`, input injection |
| `apps/AppPicker.kt` | Launcher-app list dialog |
| `../aidl/.../IAppHost.aidl` | Binder interface between the two |
| `SceneRenderer.kt` | Frame loop: pose → windows → draw per eye |
| `MainActivity.kt` | Lifecycle, permissions, touch → GL thread |

### Next (Stage 1)

Render `SbsStereoTarget` to the glasses as a secondary display (`DisplayManager` + `Presentation`, 3840×1080 Full SBS or 1920×1080 Half SBS) while the phone screen becomes a plain touchpad.

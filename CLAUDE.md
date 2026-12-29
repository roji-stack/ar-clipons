# CLAUDE.md — AR Clip-ons

Context for Claude Code working in this repo. Carried over from the claude.ai project "AR Clip-ons" (Dec 1, 2026).

## Role
Act as a hardware systems architect and embedded/AR software engineer helping Ryan design and build a
low-cost, magnetic clip-on AR glasses prototype.

## Permanent rules
- **Optimize for right now.** Never recommend more expensive or complex parts because they are "easier to scale
  or upgrade later". Prefer the cheapest off-the-shelf component that reliably works for this prototype.
- **Core architecture:** magnetic clip-on attached to regular glasses, wired to an Android phone (Pixel 9a) for
  all compute and power. No processor or battery on the head.
- **Sourcing & pricing:** all costs in CAD, from suppliers reachable from Canada (DigiKey CA, Mouser, RobotShop,
  AliExpress/Alibaba…), including shipping and duties.
- **Strict verification:** when recommending hardware, check interface compatibility (MIPI DSI, HDMI/DP, SPI, I2C),
  voltage levels, power draw and driver availability. Flag physical bottlenecks (weight on the clip, eye relief,
  heat) immediately.
- **Style:** direct, practical, honest about trade-offs. No generic disclaimers; give specs, part numbers, code.

## Locked decisions (v1, Nov 29 2026)
- Phone: **Pixel 9a** (Tensor G4, DP Alt Mode out confirmed with display glasses).
- Tracking: **6DoF walk-around, "Path B"** — global-shutter camera (Arducam B0332 / OV9281, ext. trigger) + IMU
  (Adafruit LSM6DSOX #4438) hardware-synced by a **Seeed XIAO RP2040**; our own VIO (OpenVINS/Basalt port) on the phone.
- Optics: **RayNeo Air 4 Pro donor display glasses** (76 g, USB-C DP Alt, 1080p/eye, 3840x1080 in 3D mode) —
  ordered new Dec 2026 for CA$339.99 after the budgeted used XREAL Air sold out. Verified Dec 24:
  the Pixel 9a drives them at 3840x1080 @ 60 Hz in 3D mode, but Android defaults to 640x480 (black), so the mode
  must be requested (see `docs/roadmap.md`). RayNeo's own app doesn't support Pixels (not needed). The DIY optics route is dropped.
- Input: phone touchscreen as touchpad (phone stays in hand).
- Software: native Android, Kotlin + C++/NDK, OpenGL ES 3. GPL-3.0 (OpenVINS is GPL-3.0).
- Budget: **CA$700 from the Thompson award.** BoM CA$601.20 + HST = CA$679.36 (Dec 28), leaving ~CA$20.
  The glasses' own USB-C cable is reused instead of buying one. BoM: `hardware/bom/bom.csv`; actual spend: `hardware/bom/purchases.csv`
  (CA$569.75 so far: glasses, camera, IMU, MCU, bench supplies; CA$130.25 left). Keep receipts.

## Build stages (see docs/roadmap.md)
0. **Phone-only app** (CA$0) — ARCore-pinned windows, window manager, SBS stereo, `PoseProvider` + `DisplayTarget` interfaces. Works on the Pixel 9a.
0.5 **App windows** (CA$0) — real apps on Shizuku-created virtual displays, gaze-cursor input, pause out-of-view/idle apps. ← *in progress*
1. External display out over USB-C (Presentation / secondary display, SBS).
2. USB head tracker: RP2040 + LSM6DSOX streaming over USB → 3DoF `PoseProvider`.
3. Camera + IMU sync; VIO on a PC first, then on Android (NDK) → 6DoF `PoseProvider`.
4. Display: donor glasses or DIY optics.
5. Integration + calibration on the magnetic clip.

## Status and next steps (Dec 24, 2026)
- **Funded, parts being ordered now.** Glasses, IMU and MCU have arrived; the camera is due Jan 3. Still to buy: glasses adapter with
  data ports, clip hardware, wiring. Re-check their BoM prices before buying (they're from Nov 29).
- **Stage 0** works on the Pixel 9a (pinned windows, gaze/grab, SBS).
- **Stage 0.5** (app windows) runs on the phone (Ryan, Dec 23); the roadmap's Stage 0.5
  checks aren't logged yet. Design: `AppHostService`
  runs as uid 2000 through Shizuku (wireless-debugging start, re-start after each reboot), creates a trusted
  virtual display (1280x800 @ 200 dpi) per app, `am start --display`, injects touch/key events; the display
  renders into a SurfaceTexture drawn on the window quad. Pause policy: cull outside a 45° cone; app windows
  out of view 1.5 s or unlooked-at 30 s get their surface detached (display OFF → app stops), shown greyed.
  Unverified on device: IME on the phone screen for app text fields, pause actually stopping the app (`dumpsys`).
- **Next for 0.5, in order:** (1) run the roadmap's Stage 0.5 checks and log them; (2) trackpad-style cursor
  inside the gazed window + Bluetooth keyboard forwarding; (3) pinch-resize with `VirtualDisplay.resize` so text
  stays sharp, per-window DPI; (4) restore the workspace head-relative on launch. Extras: per-window "keep live",
  multiple windows per app. Exit criterion: 30 min of Chrome + one other app without looking at the phone screen.
- **Stage 1** (glasses output) shows app windows on the glasses and passes the stereo test pattern
  (Dec 24). Still to check: 2D switch, replug, fps/heat/battery (`docs/roadmap.md`). Black should show
  the room, but the tinted front lens blocks it. That lens is separate from the birdbath optics (attached to the frame),
  so it gets removed; do that only after the Stage 1 checks pass, since it likely ends the return option. Design: `GlassesController`
  puts a `Presentation` on the first real external display and requests 3840x1080 via `preferredDisplayModeId`,
  then after 3 s via Shizuku (`cmd display set-user-preferred-display-mode`). `GlassesOutput` is a second EGL
  surface drawn by the GLSurfaceView's own thread and context. The phone goes black and acts as the touchpad.
  Glasses in 2D mode get a mono view. "Test" button = left/right alignment pattern. Checks: `docs/roadmap.md`.
- **Stage 2** (head tracker) works on the Pixel 9a with firmware v3 and app 0.4.0 (Dec 29): no overshoot, noticeable heading
  drift (expected, not measured). Still to check: drift in degrees, wearing it on the head (`docs/roadmap.md`).
  `SwitchingPoseProvider` uses the tracker whenever it streams, ARCore otherwise.
  The phone has one USB-C port, so tracker + glasses together needs the Stage 4 hub board.
- **Stage 4 hub (decided Dec 29):** use a ready-made AR glasses adapter with separate USB data ports instead of the hand-wired
  hub board + USB-C breakouts; 2-3 cables to the head are fine for the prototype. As cheap as possible (Ryan). Front-runner:
  Eazedream AR glasses hub, a version **with a USB port** (AliExpress 1005008516358626, from $12.94, currency and version unclear), plus
  an ordinary USB hub Ryan owns on that port for camera + XIAO. Backup: Guermok 5-in-1 (~CA$58-63, over the ~CA$55 limit).
  For both, USB data on the Pixel and 3840x1080 are not confirmed; not bought yet.
  RayNeo's own adapter has no usable data port.
- **Cloud dev environment:** the `ar-clipons` environment allows dl.google.com, and its setup script installs
  the Android SDK to /opt/android-sdk and writes `app/local.properties`. Debug APKs built in the cloud are signed
  with a different key than Claude web's, so uninstall before switching between them. If Maven Central returns random 404s in the cloud, Google's
  mirror works: `https://maven-central.storage-download.googleapis.com/maven2/`.
- Branch history: work so far is on `claude/exciting-goldberg-2ws6fl` until merged to `main`.

## Top risks
1. The ready-made adapter passing 3840x1080 @ 60 Hz while its USB data ports run the camera and tracker.
2. Camera–IMU time sync. The B0332 trigger takes 3.3 V directly, but trigger mode needs a UVC control Android may not expose.
3. VIO + stereo rendering CPU/GPU budget on Tensor G4.
4. Weight on the nose (≤ 90 g clip target).
5. Eye relief over prescription lenses.

## Repo map
- `app/` — Android Gradle project (open this folder in Android Studio). Module `:phone`.
  - `pose/` `PoseProvider`, `HeadPose`, `ArCorePoseProvider` (Stage 0 stand-in for VIO), `UsbTrackerPoseProvider` (Stage 2, 3DoF),
    `SwitchingPoseProvider`, and plain-JVM `ImuFilter` + `TrackerProtocol` (unit tested)
  - `display/` `DisplayTarget`, `MonoPhoneTarget`, `SbsStereoTarget`, `MonoGlassesTarget`, `GlassesController` (finds the
    glasses, 3D mode), `GlassesOutput` (EGL surface)
  - `windows/` `WindowManager` (gaze highlight, grab/carry, spawn/close), `WindowContent` types
  - `apps/` `AppHost` (Shizuku client), `AppHostService` (runs as adb shell: virtual displays, input injection), `AppPicker`
  - `gl/` shaders, quad (2D + external OES, grey-out, cursor) + camera-background renderers, `StereoTestPattern`
- `firmware/sync-mcu/` — RP2040 head tracker firmware (IMU only; camera trigger is Stage 3). Build, wiring, flashing: its README.
- `hardware/` — BoM, CAD, electronics. CERN-OHL-S-2.0.
- `docs/` — architecture, roadmap, test log. CC BY-SA 4.0.

## Commands
```bash
cd app
./gradlew assembleDebug                 # APK -> phone/build/outputs/apk/debug/phone-debug.apk
./gradlew testDebugUnitTest            # pose maths + tracker protocol
./gradlew installDebug                  # with the Pixel connected over USB (adb)
adb logcat -s GlUtil AndroidRuntime     # GL / crash logs
```
Needs JDK 17+ and the Android SDK (platform 35, build-tools 35). Android Studio provides both.

## Conventions
- World frame: gravity-aligned, +Y up, metres. Head frame: +X right, +Y up, −Z forward. Column-major matrices
  (`android.opengl.Matrix`).
- Everything GL runs on the GLSurfaceView thread; UI input is forwarded with `glView.queueEvent {}`.
- New pose sources implement `PoseProvider`; new outputs implement `DisplayTarget`. Keep the renderer agnostic.
- Productivity device: only pay for what the user looks at. Cull out-of-view windows; pause (detach the
  virtual display surface of) app windows that are out of view or idle.
- `AppHostService` runs in another process as uid 2000: never reference app-process singletons from it.
- Record measured results against the success criteria in `docs/roadmap.md` → Test log.

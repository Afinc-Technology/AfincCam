<p align="right"><a href="README.md">PT-BR</a> · <b>EN</b></p>

<p align="center"><img src="docs/img/logo.png" width="112" alt="Afinc Cam logo"></p>

# Afinc Cam

Turns an Android phone into a recording and streaming camera for OBS, with low latency and professional camera
controls. Made by [Afinc Technology](https://www.afinc.com.br/).

**100% free, and it always will be. No ads.** The code is open source, under the MIT license.

```
Phone                                                     PC
Camera2 → OpenGL → H.264 (hardware) → :8080  ── USB ──►  OBS (Browser source + control dock)
          │                                              Afinc Cam for Windows ("Afinc Cam" camera + panel)
          ├ on-screen monitor, with the tools
          └ local MP4 recording (up to 4K, H.264 or H.265)
```

The phone does the heavy lifting: it captures, applies color and blur, encodes in hardware and records. The
computer only receives the finished video, over a USB cable.

## Why it exists

Afinc Cam came out of two things that met.

The first was a need: at Afinc Technology, we needed a good camera to record, stream and do the marketing for
[OrquestraShop](https://www.orquestrashop.com.br), our product for e-commerce sellers.

The second was an old phone that no longer received updates from its manufacturer but had great cameras. Instead
of retiring it and buying a camera, the idea was to give powers to the ones it already had: real manual control,
monitoring tools and a low-latency link to OBS.

If you have a phone like that sitting in a drawer, it probably shoots better than your computer's webcam. Afinc Cam
is for putting it to use.

## What it looks like

In the images below, the checkerboard is the app's test pattern, shown in place of the camera image.

The phone screen, with the readouts at the top, the tools at the bottom and the adjustment wheel on the right
(here, the ISO wheel):

![Phone screen with the controls and the ISO wheel](docs/img/phone-controls-en.jpg)

With the scopes on: histogram and audio meter on the left, waveform and vectorscope on the right:

![Phone screen with histogram, waveform and vectorscope](docs/img/phone-scopes-en.jpg)

The Afinc Cam for Windows panel (the same one that goes into OBS as a dock), with the preview of the transmitted
video:

<img src="docs/img/panel-en.jpg" width="380" alt="Control panel with the preview of the transmitted video">

## What you need

- **Phone:** Android 10 or newer, with USB debugging turned on. Tested on one device (POCO F4, Android 14).
- **Computer:** Windows 11 for the application and the "Afinc Cam" camera. With OBS only, any system where OBS and
  `adb` run.
- **OBS** 28 or newer, if you are going to stream or record with it.

## Install and use

Download `AfincCam-Setup.exe` and `AfincCam.apk` from the [releases](../../releases) page.

The interface starts in Portuguese. To switch to English: on the phone, press and hold the image and tap
**IDIOMA: PT-BR (EN)**; in the panel, click **EN** at the top; in the Windows tray menu, choose **Idioma → EN**.
The steps below use the English labels.

### With Afinc Cam for Windows (recommended)

1. Run `AfincCam-Setup.exe`. The installer is not signed yet, so Windows warns you: choose "More info" → "Run
   anyway". It installs the application, registers the **Afinc Cam** camera and downloads .NET 10 if the computer
   does not have it.
2. Install the app on the phone: from the tray icon menu (**Install the app on the phone**, with the cable connected) or by copying `AfincCam.apk` to the device.
3. Open Afinc Cam on the phone, allow camera and microphone, and connect the USB cable. The first time, the phone
   asks whether to allow USB debugging for that computer.
4. The tray icon now shows "camera ready". The **Afinc Cam** camera appears in any program, and
   the control panel opens from the icon.
5. For OBS: turn on its WebSocket server (**Tools → WebSocket Server Settings**, port 4455, no authentication) and
   use **Add the camera to OBS** in the tray menu. To have the controls inside OBS:
   **Docks → Custom Browser Docks** → `http://127.0.0.1:8080/dock`.

### With OBS only, nothing installed on the computer

1. Install the APK on the phone and open the app.
2. With USB debugging on, run `adb forward tcp:8080 tcp:8080`.
3. In OBS, add a **Browser** source with the URL `http://127.0.0.1:8080/receiver` and check **Control audio via
   OBS**. Or run `node tools/obs-setup.mjs`, which creates the "Afinc Cam" source in the current scene.
4. For the controls: **Docks → Custom Browser Docks** → `http://127.0.0.1:8080/dock`.

To avoid repeating step 2 on every connection, leave `node tools/cam-helper.mjs` running: it redoes the USB tunnel,
opens the app on the phone, reloads the source when the camera comes back and adjusts its size when the phone
rotates.

## Features

### Image and exposure
- Manual ISO and shutter (speed, angle or 50/60 Hz anti-flicker presets), exposure compensation, and exposure and
  white balance locks. A warning when ISO goes past the sensor's analog gain.
- White balance in Kelvin with tint, or measured from a gray or white card.
- Flat picture profile (log curve) and 3D LUTs: a built-in Rec.709 and imported `.cube` files. The LUT shows on the
  monitor and, if you ask, also on the stream and the recording.
- Camera noise reduction and sharpening in three levels; electronic stabilization.
- Background blur done on the phone, with a lens look: disc-shaped blur, stronger the farther from the person, with
  the edge following the outline in the picture. It is simulated (the phone does not measure distance): the person
  is cut out by a model, which may include the back of the chair.
- Lenses discovered at run time (main, ultrawide, tele, macro, front), including ones the manufacturer does not
  advertise. Zoom by pinch or with the wheel.
- The image follows the phone's orientation: upright streams vertical, sideways streams horizontal.

### Focus
- Tap to focus, with lock; double tap returns to continuous focus.
- Manual focus with a distance scale in meters and centimeters.
- Focus pull between two marked points, in 1, 2 or 4 seconds.
- Focus that follows a face.

### Monitoring
- Histogram, waveform, vectorscope (with the skin tone line), zebra with adjustable level, false color and focus
  peaking.
- Focus magnifier (3× around the focus point).
- Rule-of-thirds grid, aspect guides (16:9, 9:16, 1:1, 4:5, 2.39:1), safe areas and horizon level.
- Header with timecode, free space (and the recording time it holds), temperature and battery.

### Recording on the phone
- MP4 in `Movies/AfincCam`, in H.264 or H.265. It can be the same video as the stream or have its own quality
  (720p, 1080p or 4K, with a separate bitrate), while OBS keeps receiving the light stream.
- Pre-record (keeps 3, 5 or 10 s from before you press record), timelapse and a photo of the current frame.
- Slate: scene and take go into the file name (`AfincCam_C02_T03_…`) and the take advances by itself.
- Recordings and photos listed in the panel, to download to the computer or delete.

### Audio
- The phone's microphone in the recording and, optionally, in the stream to OBS, in sync with the video.
- Gain from −12 to +24 dB, limiter and input choice (device microphone, USB, wired headset).
- On-screen audio meter.

### Operating the phone
- Each control opens a wheel at the edge of the screen, with a vibration at every value.
- Camera presets saved on the phone, and a reset of the image controls.
- Configurable volume keys: record, continuous zoom or continuous focus.
- Pressing and holding the screen opens a menu to turn the camera on or off, lock focus, turn the screen off and
  set the automatic standby.
- Touch lock and monitor-off for long sessions.
- Diagnostics: "Copy diagnostics" in the press-and-hold menu, in the panel and in the Windows tray menu gathers the
  device, the version, what the camera offers, the settings and the latest events into one text. That is what to
  send when something does not work on your phone. The text carries no pairing code, keys or file names.
- Portuguese (the default) and English. Switch with the PT-BR / EN button at the top of the panel or in the
  press-and-hold menu on the phone; the choice is remembered. The Windows application has the same option in the
  tray menu (**Idioma → EN**).
- Automatic standby: with nobody watching the image, recording or touching anything for a while (10 minutes by
  default), the camera turns itself off to save battery and comes back by itself. An OBS source that is off scene
  counts as "nobody watching".

### In OBS
- Video with no buffering at any stage, with live latency measurement.
- A dock with all the controls, plus the preview of the transmitted video or the clickable mirror of the phone
  screen.
- Test pattern: a checkerboard in place of the camera image (on screen, on the stream and on the recording), to
  set up a scene without exposing what the camera sees. Turned on in the panel; turns itself off when the app is
  reopened.
- With the camera off or the phone absent, the source shows a waiting animation (`?wait=0` in the URL goes back to
  a transparent background).

### With Afinc Cam for Windows
- **Afinc Cam** camera in any program, at 1280×720 and 1920×1080, 30 fps. Two upright formats (576×1024 and
  1152×2048) can be turned on in the tray menu.
- Control panel in its own window, with the phone's temperature and battery, and buttons to turn the device's
  camera and screen on and off.
- Tally: the phone shows "ON AIR" when the camera is on the OBS program output.
- Preset per scene: when you change scenes in OBS, the preset with the same name as the scene is applied.
- Keyboard shortcuts that work in any program: Ctrl+Alt+Shift+R records, +C turns the camera on/off, +L changes
  lens, +F takes a photo, +1 to +4 apply the first four presets. They are changed in
  `%LOCALAPPDATA%\AfincCam\config.json`.
- The OBS source follows the size of the stream (upright or sideways).
- Phone sound on Windows: plays the phone's microphone on a sound output of your choice. Pointed at a virtual audio
  cable (for example VB-CABLE), the other end becomes a microphone in other programs.
- The tray icon shows the format in use and how many frames per second the camera is delivering.

### Automation
Commands by URL, for external buttons (Stream Deck and the like):

```
http://127.0.0.1:8080/do?t=rec_toggle
http://127.0.0.1:8080/do?t=cam_toggle
http://127.0.0.1:8080/do?t=lens_next
http://127.0.0.1:8080/do?t=photo
http://127.0.0.1:8080/do?t=preset_index&n=1
http://127.0.0.1:8080/do?t=preset_load&name=Interview
http://127.0.0.1:8080/do?t=set&k=zoom&v=2
```

## Network (optional)

By default only the USB cable connects, and the phone does not answer on the network. To use it over Wi-Fi, with
Afinc Cam for Windows:

1. On the phone: **CONNECTION → WI-FI OFF** (it changes to "WI-FI ON").
2. On Windows: check **Also connect over Wi-Fi** in the tray menu.
3. With both on the same network, the application finds the phone and asks, once, for the 6-digit code it shows.

Over the network, only paired computers get in, and the conversation with the Windows application is encrypted. The
details and the limits of that protection are in [SECURITY.md](SECURITY.md) (in Portuguese). In short: use it on
networks you own.

## Latency

Measured on a POCO F4 (Snapdragon 870) connected by USB, at 30 fps:

| Stage | Time |
|---|---|
| sensor → phone GPU (camera pipeline) | ~75 ms |
| encode | ~10 ms |
| USB to the PC | ~8 ms |
| decode in OBS | ~6 ms |
| paint | ~15 ms |
| **total to paint** | **~105–130 ms** at 720p, ~140 ms at 1080p |

These numbers are with an idle computer. On a loaded laptop (integrated graphics and CPU above 70%), the measured
total was between 135 and 180 ms at 1080p. The last stage is the browser's own estimate, not a camera-to-screen
measurement, and the OBS preview adds its own delay. Most of the time is spent inside the phone.

To measure on your equipment: `node tools/cam.mjs watch 10`.

## Known limitations

**Device**
- Tested on **one** device (POCO F4, Android 14). Lens discovery and the manual controls depend on what each
  manufacturer exposes; reports from other models are welcome.
- 10-bit/HDR and 120 fps do not work on the POCO F4: its camera offers no dynamic range profiles, and 120 fps only
  exists in a mode that does not accept the manual controls.
- White balance in Kelvin depends on the color calibration the sensor publishes; without it, the app uses a
  relative adjustment (cooler/warmer).
- Not verified yet: flash, face focus with a face looking at the camera, and long sessions (heat).

**Recording**
- Pre-record only works when the recording is the same video as the stream, and it has no sound in the part before
  you press record. Timelapse records without sound.
- The photo comes out at the video size (1080p, or 4K when recording in 4K), not at the sensor's full resolution.

**Streaming and OBS**
- A high bitrate raises latency when OBS decodes in software: in one 720p test, 27 Mb/s led to ~470 ms with dropped
  frames, against ~160 ms at 6–12 Mb/s. For live use, stay at 6–12 Mb/s.
- If OBS turns off browser acceleration for your graphics card, decoding falls to the CPU, and 1080p can be heavy.
- Audio in OBS depends on the Browser source having **Control audio via OBS** checked; without it, the sound comes
  out of the computer's speakers.
- For live streaming, set the automatic standby to "Never": if the camera sleeps while its scene is off
  air, the waiting animation shows for 1 to 2 seconds when you cut to it.
- The OBS source and the panel only work through the local address (`http://127.0.0.1:8080`): the browser only
  enables the video decoder on that address. That is why Wi-Fi depends on the Windows application, which brings the
  phone to the local address.

**Afinc Cam for Windows**
- Windows 11 only. The camera is video only, at 30 fps.
- Afinc Cam does not install its own microphone: Windows only accepts audio drivers signed by Microsoft. The phone's
  sound needs a virtual audio cable to become a microphone.
- The upright formats have unusual widths on purpose: at 720 and 1080 wide, the image comes out skewed in programs
  that read the camera through DirectShow, such as OBS.
- The first instants after opening the camera (about a quarter of a second) come out black.
- When you turn the screen on from the computer, the phone comes back on the lock screen (on Xiaomi, the app's
  "Show on lock screen" permission avoids this).
- The Windows installer is not signed yet. The APK is signed with the project key since 1.6.1; if you have a version
  up to 1.6.0, uninstall the app from the phone once to install the new one (presets and pairing are lost;
  recordings and photos stay).

## For developers

```
protocol.json             ports, message types and command names (the reference for every side)
app/                      Android app (Kotlin, Camera2, OpenGL, MediaCodec)
  src/main/assets/        pages served by the phone: OBS receiver, panel and pairing
windows/AfincCam.App/     Windows application (panel, decoder, link to the phone and to OBS)
windows/AfincCam.Source/  "Afinc Cam" camera driver (Media Foundation)
windows/instalador/       installer script (Inno Setup)
tools/                    build scripts and scripts for use without the Windows application
```

Code comments and commit messages are in Portuguese.

### Building the Android app

Requirements: JDK 17 and Android SDK 34. On Windows, `tools\setup-toolchain.ps1` installs both without Android
Studio.

```
./gradlew assembleDebug          # produces app/build/outputs/apk/debug/app-debug.apk
tools\build.ps1                  # Windows: build only
tools\build-deploy.ps1           # Windows: build, install over USB and open the app
```

On Xiaomi/HyperOS devices, installing over USB only works with the screen unlocked and the **Install via USB**
option turned on in the developer options.

### Building Afinc Cam for Windows

Requirements: .NET 10 SDK, Inno Setup 6, `adb` (Android platform-tools) and the APK already built.

```
windows\montar-instalador.cmd -Versao 1.6.1     # produces windows\dist\AfincCam-Setup.exe
```

The driver runs inside the Windows camera service and has to be registered as administrator; that is why the normal
way to test is to install the Setup you built.

### Tests

```
tools\test.ps1                   # runs everything: the app tests (Gradle) and the page and protocol tests (Node)
```

They cover the logic that does not depend on the phone: translation, origin checks on requests, commands by URL,
the network channel cipher, the Windows camera image scaling and the protocol. Ports, message types and command
names live in [protocol.json](protocol.json); a test checks that the phone, the Windows application, the pages and
the scripts agree with it. Camera, encoding and interface are still tested by hand.

### Tools (`tools/`)

| File | What for |
|---|---|
| `build.ps1`, `build-deploy.ps1`, `setup-toolchain.ps1` | build and environment on Windows |
| `test.ps1`, `test/` | automated tests |
| `cam.mjs` | `state`, `watch [s]`, `set <key> <value>` from the command line |
| `cam-helper.mjs` | for OBS-only use: keeps the USB tunnel, the app and the OBS source up |
| `obs-setup.mjs` | creates the source in OBS; `--substituir "Name"` takes the place of another source |
| `dev-serve.mjs` | serves the pages locally, to edit without rebuilding |

Environment variables for the scripts: `AFINCCAM_SOURCE` (name of the source in OBS), `AFINCCAM_OBS`,
`AFINCCAM_PORT`.

What was left for later is in [BACKLOG.md](BACKLOG.md) (in Portuguese).

## License

[MIT](LICENSE).

Third-party components:

| Component | Where it is used | License |
|---|---|---|
| [VCamNetSample](https://github.com/smourier/VCamNetSample), by Simon Mourier | base of the Windows camera driver | MIT ([copy](windows/THIRD-PARTY-VCamNetSample-LICENSE.txt)) |
| [DirectN](https://github.com/smourier/DirectN) (DirectNCore) | Windows driver and application | MIT |
| [NAudio](https://github.com/naudio/NAudio) | phone sound on Windows | MIT |
| [Microsoft WebView2](https://developer.microsoft.com/microsoft-edge/webview2/) | panel and decoder on Windows | Microsoft's terms for the WebView2 SDK |
| Google ML Kit (Selfie Segmentation) | background blur on the phone | ML Kit terms (not open source) |

The Windows installer also carries `adb` (Android platform-tools), which is not part of this repository and follows
the Android SDK terms.

To report a security issue, see [SECURITY.md](SECURITY.md) (in Portuguese).

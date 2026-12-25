# Fluids (Fluidia)

A calm, touch-sensitive fluid motion and particle simulation app for **Android** (Java + OpenGL ES 3.0) with an offline **iOS / Web PWA** companion.

## Features

- **Dual-Mode Engine:** Switch between **Fluid Only**, **Particles Only**, and **Fluid + Particles (Hybrid)**.
- **Touch & Multi-Touch Physics:** Particles spawn right under your finger on tap/drag and follow swipe velocity. Supports `Swirl`, `Dye`, `Pull`, `Push`, `Spin`, `Wall`, `Erase`, and `Place` modes.
- **CPU/VBO Particle Engine:** Up to 6,000 particles (`Dot`, `Streak`, `Bubble`, `Diamond`, `Star`, `Triangle`) with curl-noise drift, wall/text bounce, symmetry mirrors (`X`, `Y`, `Quad`, `6x Kaleido`), and automatic fallback from `GL_RGBA16F` to `GL_RGBA8` to VBO-only particles.
- **Walls & Field Objects:** Draw freehand walls, lines, circles, rectangles, custom text obstacles, or a pinball arena. Place up to 16 field objects (Emitter, Fan, Vortex CW/CCW, Attractor, Repulsor, Black Hole).
- **Zen Home & Timer:** Responsive floating river-stone menu with critically damped spring physics, haptics, and subtle ambient halo, plus a centered **Timer / Stopwatch** watch-face dial with breathing guides (`4-4-4-4`, `4-7-8`, `5-5`), echo ripples, intention label, Dim vignette, Chime toggle, Quiet mode, and Stopwatch lap card.
- **Customization:** Background/fluid/particle/wall color pickers, brightness & opacity sliders, viscosity, vorticity, diffusion, pressure, buoyancy, gravity, turbulence, built-in and custom presets, screenshots, Zen mode, and mic audio-reactive mode.
- **Android Live Wallpaper:** Interactive live wallpaper sharing your active preset, with multi-touch particle spawning and tilt/shake support.

## Controls

- **Tune menu:** Tap **Tune** to open the 7-tab sheet (`Looks`, `Color`, `Depth`, `Fluid`, `Particles`, `Objects`, `More`). Swipe down on the handle, tap the handle, tap **Done**, tap outside the sheet, or press **Back** to close.
- **Zen / Hide UI:** Tap **Hide** in the top bar. Double-tap anywhere or tap the **UI** dot in the top-right to restore controls.

## Build (Android)

Requires JDK 17+ and Android SDK Build-Tools `35.0.0` + Platform `android-35` (no Gradle wrapper required):

```bash
cd FluidMotionApp
# Optional: set ANDROID_HOME if your SDK is not at /opt/android-sdk
bash build_apk.sh
```

Debug GL / shader / FBO logs on a connected device:

```bash
adb logcat -s FluidiaGL
```

## iOS / Web PWA

Host `Fluidia-iOS-Web/` on any `https://` static host (e.g. GitHub Pages or Netlify Drop), open it in Safari, and tap **Share → Add to Home Screen** for offline use.

> Note: The Android edition uses OpenGL ES 3.0 Navier-Stokes fluid shaders; the Web/iOS edition uses a lightweight 2D canvas approximation while sharing the same UI layout and color system.

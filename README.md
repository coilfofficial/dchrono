# dChrono

> Note: This project is vibe-coded.

Android chronometer application built with Kotlin and Jetpack Compose, ported from the Python `chrono.py` module for `coilfofficial/dchrono`.

## Package and Configuration

- App name: `dChrono`
- Package / Application ID: `dchrono.coilfoundation`
- Compile / Target SDK: 35
- Minimum SDK: 24
- Orientation support: Portrait and landscape (`configChanges` enabled)

## Features

- Millisecond chronometer using `SystemClock.elapsedRealtime()`
- Round transparent Liquid Glass icon buttons for Start/Pause, Lap, and Reset, plus top Save, Load, and Exit controls
- Local encrypted save and load pipeline under `saves/records/<dd-MM-yyyy>/<HH-mm>.json` using `PBKDF2WithHmacSHA256`, `Deflater`/`Inflater` (zlib-compatible), XOR, `HMAC-SHA256`, and Base64
- Optional `SoundPool` audio hooks (`click`, `tick`, `up` in `app/src/main/res/raw/`)
- Launcher icon assets generated from `dChrono.png` across `mipmap-*` densities

## Build with GitHub Actions

1. Push the project files to the `main` or `master` branch of `https://github.com/coilfofficial/dchrono`.
2. Open the **Actions** tab and wait for **Build dChrono APK** to finish (or trigger it manually with **workflow_dispatch**).
3. Download the `dChrono-debug-apk` artifact and extract `app-debug.apk`.

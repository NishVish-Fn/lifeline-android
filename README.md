# LIFELINE Android Crash-Detection Sensor (`com.lifeline.dispatch.app`)

Native Kotlin Android application with a clean USWDS-inspired UI that monitors 50 Hz IMU sensors (`TYPE_ACCELEROMETER`, `TYPE_GYROSCOPE`) and GPS location, runs a 10-second verification countdown, and transmits crash telemetry directly to the [LIFELINE Dispatch](https://github.com/NishVish-Fn/lifeline-dispatch) website over HTTP/HTTPS with zero third-party accounts required.

> **SIMULATION ONLY**: Transmits test telemetry only to your configured LIFELINE Dispatch website. Never contacts 112 or any real emergency service.

## Direct APK Download (In Repo File Explorer)
- **File Explorer:** [`apk/app-debug.apk`](https://github.com/NishVish-Fn/lifeline-android/blob/master/apk/app-debug.apk)
- **Direct Download:** [`Download app-debug.apk`](https://github.com/NishVish-Fn/lifeline-android/raw/master/apk/app-debug.apk)

## Prerequisites to Build, Debug & Modify
- **JDK 17** (`JAVA_HOME` pointing to JDK 17)
- **Android SDK** with `compileSdk = 35`, `minSdk = 26`, `targetSdk = 35`, and Platform-Tools (`adb`)
- Android Studio Ladybug+ **or** command-line Gradle via the included `./gradlew` / `gradlew.bat`

## Quick Start (Build, Test, Debug)
```bash
# 1. Run JVM unit tests (CrashDetector & NotifyClient JSON contract)
./gradlew testDebugUnitTest

# 2. Build installable debug APK -> app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug

# 3. Install on a connected phone or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows PowerShell:
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Connecting Phone to Local Website (`lifeline-dispatch`)
Start the web control room from `lifeline-dispatch` (`npm run dev`, listening on port `5173`):
- **Same Wi-Fi / LAN:** Leave the app URL as `http://<YOUR_PC_LAN_IP>:5173` and tap **Save & Test Server Connection** (`GET /health` -> `200 OK`).
- **USB Cable (no Wi-Fi issues):** Run `adb reverse tcp:5173 tcp:5173` on your PC and set the app URL to `http://127.0.0.1:5173`.
- **Cloudflare Worker Production:** Set the URL to `https://<your-worker>.workers.dev`.

## Project Structure (Where to Modify)
- `app/src/main/java/com/lifeline/dispatch/app/CrashDetector.kt` — Two-stage Stage-A/B impact & jerk detector, sensitivity profiles (`Desk Test 2.4 g` vs `Road Mode 3.8 g`), synthetic 5.2 g test trace.
- `app/src/main/java/com/lifeline/dispatch/app/NotifyClient.kt` — URL normalizer and `POST /notify` / `GET /health` HTTP client.
- `app/src/main/java/com/lifeline/dispatch/app/MainActivity.kt` — 50 Hz `SensorManager`, `LocationManager`, 10 s verification countdown, `I AM SAFE` stand-down, and live transmission log.
- `app/src/main/res/layout/activity_main.xml` & `app/src/main/res/values/colors.xml` — USWDS color tokens and UI layout (`usesCleartextTraffic="true"` in `AndroidManifest.xml`).
- `app/src/test/java/com/lifeline/dispatch/app/CrashDetectorTest.kt` — JUnit 4 tests for thresholds and `/notify` JSON serialization.

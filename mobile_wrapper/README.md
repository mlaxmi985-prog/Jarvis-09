# JARVIS Mobile Wrapper (Android WebView Starter)

Lightweight Kotlin Android WebView shell tailored for the mobile-responsive `PROJECT JARVIS` Streamlit dashboard (`127.0.0.1:8501`).

## Local USB / Emulator Preview
1. Start the local JARVIS dashboard on your computer:
   ```bash
   python -m streamlit run app.py
   ```
2. **Android Emulator:** Connects to host `127.0.0.1:8501` via `http://10.0.2.2:8501` (pre-configured in `MainActivity.kt`).
3. **Physical Android Phone (USB Debugging):** Forward loopback safely over USB:
   ```bash
   adb reverse tcp:8501 tcp:8501
   ```
   and update `jarvisUrl` to `http://127.0.0.1:8501`.

## Building an APK
- Locally inside `mobile_wrapper/` (with Android SDK + Gradle 8.x):
  ```bash
  gradle assembleDebug
  ```
- In GitHub Actions: see the APK build note in root [README.md](../README.md).

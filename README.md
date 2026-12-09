# ReadView — Offline Android Document Viewer

ReadView is a read-only Android file viewer built in native Kotlin and Jetpack Compose for **Android 10 (API 29)** through **Android 16 (API 36)**, with zero network/internet permissions and 16 KB page-size alignment.

## How to Use with GitHub Actions

1. Unzip the archive so the project root (`settings.gradle.kts`, `app/`, `.github/`, etc.) is at the top level of your repository.
2. Push to `main` or `master` (or trigger **Build ReadView Debug APK** manually under **Actions**).
3. Once the workflow finishes, download **`ReadView-debug-apk`** from **Artifacts** and install `app-debug.apk` on your Android 10 and Android 16 devices.

# ShrinkWise PDF

ShrinkWise PDF is an offline Android PDF compressor built in Kotlin with Jetpack Compose. It has no ads, no sign-in, and no cloud upload path for user documents. It uses the shared Android toolchain in `C:\Codex\Android` and keeps SDK, JDK, Gradle, and dependency caches outside the project.

## Build

From `C:\Codex\AndroidPDF`:

```powershell
$env:ANDROID_HOME='C:\Codex\Android\sdk'
$env:ANDROID_SDK_ROOT='C:\Codex\Android\sdk'
$env:GRADLE_USER_HOME='C:\Codex\Android\gradle-cache'
$env:JAVA_HOME='C:\Codex\Android\jdk'
$env:Path="C:\Codex\Android\jdk\bin;C:\Codex\Android\sdk\platform-tools;C:\Codex\Android\sdk\cmdline-tools\latest\bin;C:\Codex\Android\gradle\current\bin;$env:Path"
.\gradlew.bat --no-daemon testDebugUnitTest assembleDebug assembleRelease
```

The wrapper uses `file:///C:/Codex/Android/gradle/distributions/gradle-9.3.1-bin.zip` and `GRADLE_USER_HOME=C:\Codex\Android\gradle-cache`.

## Architecture

- UI: Jetpack Compose, Material 3, light/dark theme.
- State: MVVM with `AndroidViewModel`, `StateFlow`, and coroutines.
- Storage: Android Storage Access Framework for selecting one or more PDFs and choosing an output folder.
- Processing: background PDF work on `Dispatchers.IO`, sequential batch processing, progress reporting, cancellation support, and output validation before success.
- Privacy posture: offline-first processing, no advertising surface, no account requirement, and original files preserved by default.
- Development validation: `DevCompressionActivity` can be launched by ADB against app-specific external folders, making repeatable two-device tests possible without manual file-picker automation.

## Compression Pipeline

True PDF optimization modes use `PdfBox-Android`:

- Metadata cleanup from the document catalog and pages.
- Safe full-document rewrite.
- Embedded image inspection through page and form XObject resources.
- Optional downsampling of oversized embedded images based on target DPI.
- Optional JPEG recompression and conversion only for images without transparency.
- Preservation of page count and page order, with optional removal of bookmarks, links, annotations, and forms only when the user disables preservation.
- Output validation by reopening the resulting PDF and checking page count.
- If the optimized candidate is larger than the original, ShrinkWise writes the smaller original bytes to the output copy and warns the user.

Extreme raster mode is intentionally separate and warning-heavy:

- It renders each page with Android `PdfRenderer`.
- It rebuilds a new PDF with one JPEG image per page.
- It may shrink scanned PDFs aggressively.
- It can lose selectable text, links, forms, bookmarks, accessibility structure, and vector sharpness.

## Known Limitations

- Web linearization is not enabled because this Android-first stack cannot safely produce linearized PDFs.
- Page-range compression is not enabled; all pages are preserved in order.
- Password-protected/encrypted PDFs fail with a clear error.
- JPX/JPEG2000 image support depends on optional Android-compatible codecs and is not bundled.
- This project does not include a production signing key. Use the debug APK for device validation and configure signing separately for store release.
- Desktop-grade object deduplication and full font subsetting are not claimed.

## Development PDF Folders

- Original PDFs: `C:\Codex\AndroidPDF\pdf original`
- Compressed validation outputs: `C:\Codex\AndroidPDF\pdf compressed`
- Final APK copies: `C:\Codex\apk`

For device validation, push test PDFs to the app-specific external folder on each device, run `DevCompressionActivity`, then pull output files back to `C:\Codex\AndroidPDF\pdf compressed`.

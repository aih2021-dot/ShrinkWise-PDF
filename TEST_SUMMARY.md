# Test Summary

Validation date: 2026-04-07

## Build And Static Checks

| Check | Result |
| --- | --- |
| `testDebugUnitTest` | Passed, 2 tests |
| `assembleDebug` | Passed |
| `assembleRelease` | Passed, unsigned release APK |
| `lintDebug` | Passed after fixing property escaping and Compose configuration read |
| `connectedDebugAndroidTest` | Passed on both connected phones |

Final APK copies:

| APK | Path | Notes |
| --- | --- | --- |
| Debug | `C:\Codex\apk\ShrinkWisePDF-debug.apk` | Debug-signed and installable for validation |
| Release | `C:\Codex\apk\ShrinkWisePDF-release-unsigned.apk` | Needs production signing before distribution |

## Devices

| Serial | Device | Android | Result |
| --- | --- | --- | --- |
| `R9TMC02570J` | Samsung SM-A207F | 10 | Installed, launched, UI inspected, batch compression passed, instrumentation passed |
| `e1cf1cf` | Redmi Note 7 | 9 | Installed, launched, UI inspected, batch compression passed, instrumentation passed |

The final debug APK was reinstalled after the connected test runner removed the target package, and `MainActivity` launch was confirmed on both phones.

## UI And Localization

| Scenario | Result |
| --- | --- |
| System language on Samsung | Passed, UI displayed Russian from device locale |
| System language on Redmi | Passed, UI displayed English from device locale |
| Manual language switching | Passed on Redmi for German, Turkish, Russian, and back to System |
| Orientation/lifecycle | Passed during landscape UI dumps and repeated activity launches |
| Screenshots | Saved under `C:\Codex\AndroidPDF\validation\screenshots` |

## True-PDF Batch Compression

Input corpus: 7 PDFs from `C:\Codex\AndroidPDF\pdf original`.

Device output folders:

| Device | Output folder | Files |
| --- | --- | --- |
| Samsung | `C:\Codex\AndroidPDF\pdf compressed\samsung-sm-a207f` | 28 PDFs + `dev-results.json` |
| Redmi | `C:\Codex\AndroidPDF\pdf compressed\redmi-note-7` | 28 PDFs + `dev-results.json` |

Both devices produced identical output sizes and 28/28 successful true-PDF compression results.

Aggregate true-PDF results from Redmi, identical to Samsung:

| Preset | Files | Original total | Final total | Total reduction | Larger-candidate fallback count |
| --- | ---: | ---: | ---: | ---: | ---: |
| Lossless / Safe | 7 | 27.61 MB | 27.59 MB | 0.1% | 4 |
| Balanced | 7 | 27.61 MB | 27.34 MB | 1.0% | 3 |
| Strong | 7 | 27.61 MB | 26.34 MB | 4.6% | 2 |
| Maximum | 7 | 27.61 MB | 24.24 MB | 12.2% | 0 |

Selected per-file results:

| File | Preset | Original | Final | Reduction | Pages | Images |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| `Презентация 1. Операционные системы. Операционные системы.pdf` | Maximum | 1.44 MB | 0.74 MB | 48% | 51 | 73 |
| `Презентация 1. Операционные системы. Операционные системы.pdf` | Strong | 1.44 MB | 0.99 MB | 31% | 51 | 73 |
| `Презентация 1..pdf` | Maximum | 0.98 MB | 0.62 MB | 36% | 70 | 93 |
| `Презентация 2. Ядро операционной системы.pdf` | Maximum | 1.65 MB | 1.14 MB | 30% | 47 | 71 |
| `Методичка 2. Ядро операционной системы.pdf` | Maximum | 3.58 MB | 2.76 MB | 22% | 35 | 29 |
| `Методичка 1. Введение в Unix. Знакомство и установка.pdf` | Maximum | 8.24 MB | 8.24 MB | 0% | 110 | 114 |

The 110-page Unix manual was treated as already optimized for all presets: the app tried image recompression in Strong/Maximum, detected the output candidate would be larger, and kept the original bytes for the output copy.

## Extreme Raster Fallback

Extreme mode was validated separately on both devices using `Asher 2.pdf`.

| Device | Preset | Original | Final | Reduction | Pages | Result |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| Samsung | Maximum + Smallest Extreme | 2.46 MB | 215 KB | 91% | 3 | Passed |
| Redmi | Maximum + Smallest Extreme | 2.46 MB | 215 KB | 91% | 3 | Passed |

The output warning was recorded as expected: raster mode may lose text search, links, forms, bookmarks, accessibility, and vector sharpness.

## Validation Coverage

| Requirement | Result |
| --- | --- |
| Text-heavy / already optimized PDF | Passed with Unix manual; no larger output written |
| Image-heavy / mixed PDFs | Passed with OS manuals and presentation decks |
| Scanned or raster-heavy PDF | Passed with `Asher 2.pdf`, including Extreme fallback |
| Small and large PDFs | Passed across 0.98 MB to 9.37 MB inputs |
| Batch compression | Passed, 7 files x 4 presets on both phones |
| Output saving | Passed to app-specific external output folders, then pulled to `pdf compressed` |
| Unicode filenames | Passed with Russian filenames on both phones and Windows output folders |
| Size metrics | Passed via JSON result files and UI result model |
| Page count preservation | Passed via output PDF reopen validation for every result |
| Original preservation | Passed; originals in `pdf original` remained unchanged, and larger candidates were rejected |
| Long processing stability | Passed; full batch completed on both devices without ANR or crash |
| Device consistency | Passed; Samsung and Redmi true-PDF outputs had identical final sizes |
| Crash log scan | Passed; no `FATAL EXCEPTION`, `AndroidRuntime`, `ANR`, `OutOfMemory`, or recycled-bitmap findings after fix |

Not fully automated:

| Area | Notes |
| --- | --- |
| Manual SAF picker folder selection | UI control is present; compression output writing was exercised through the app-specific development output destination because native document picker automation is device/OEM dependent |
| UI cancellation | Cancel button and coroutine cancellation path are implemented; the long batch was allowed to complete so result files could be measured |
| Low-storage simulation | Not forced on physical phones to avoid destabilizing shared test devices |
| Bookmarks/forms/links preservation | Default preservation code paths are implemented, but the supplied sample corpus did not provide a known form/bookmark/link-heavy fixture for destructive comparison |

# Lemmio for Android

[Русский](README.md) · [Architecture](docs/ARCHITECTURE.md) · [Roadmap](ROADMAP.md) · [Changelog](CHANGELOG.md)

An offline tablet notebook built for handwritten mathematics. Version 0.1.1 is a development build. The public release and production signing key are pending approval. Keep an independent backup of essential lecture material.

[Changes and device checklist (Russian)](docs/v0.1.1-dev.ru.md)

![Editor](docs/images/editor.png)

| Library | Paper | Lecture |
| --- | --- | --- |
| ![Library](docs/images/library.png) | ![Paper](docs/images/paper.png) | ![Lecture](docs/images/lecture.png) |

[Portrait layout](docs/images/portrait.png) · [Verification](docs/TESTING.md)

These are software-rendered captures of the Android activity with test data under Robolectric. Pen latency and hardware gestures require a physical tablet.

## Install

Choose one APK for Android 10 or newer on ARM64 or x86-64. Both builds use dev.inkpad.notes. Verify its SHA-256 before opening it with the system installer. Grant install permission only to a trusted file manager and revoke it afterward. A computer with Android platform tools can use `adb install -r path/to/notes.apk`.

- Standard supports importing the original [Russian Vosk ZIP](https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip) from Settings. Keep the file zipped.
- Offline bundles this model and extracts it locally when recognition first starts.

If an existing package is signed with a different key, Android rejects an in-place upgrade. Make and verify external backups before removing anything. Uninstalling deletes local notebooks. Debug signing certificates may differ between builds produced by separate machines and CI.

## Write and organize

- Group books by subject, semester, nested folder paths and tags. Search titles, tags, typed notes and transcripts. Handwriting search is outside the current scope.
- Choose Focus, Paper or Lecture in Settings. Language and dark mode have separate controls. Use the notebook menu for continuous scrolling, single pages or free canvas. Tap the layout indicator to fit the sheet.
- Write with the pen. Pan with one finger and pinch to zoom. Tap the active pen again to set width, opacity, RGB, pressure and favorites. The shapes button opens all tools. The toolbar scrolls horizontally on narrow screens.
- Select with the lasso, then drag inside the frame, resize, duplicate or delete. Select text or image and tap the target with the pen. Tap existing text with the text tool to edit a line.
- Load a personal TTF in Settings. Insert editable text, trace glyph outlines, or write and lasso a letter to save a personal sample. The sample mode uses one example per character and font outlines for missing samples. Vector conversion is limited to 1,500 characters per insertion.
- Import a PDF as a notebook or open an imported copy beside another notebook. Each supports annotations. PDF backgrounds are rasterized on export. Links and the original text layer are lost. Free canvas export tiles occupied areas by paper size without a preview.
- Record only with consent. Use Lecture to capture sound or import Android-decodable files. Tap a segment for approximate playback, then edit before inserting its text. The model transcribes Russian only. Mathematical terms require proofreading. Re-running recognition starts at the beginning.

## Backup and privacy

No internet permission is requested. WAV files use 16 kHz mono PCM16, about 192 MB for 100 minutes. Audio, attachments and used fonts are included in unencrypted notebook archives. Personal stroke samples, preferences and the model stay local. Choose trusted folders and import only trusted files.

Export a single book from its menu or select a daily backup folder under Backups & sync. Android may defer scheduled work. Restoring a ZIP adds a separate notebook. For exchange, select a second directory on each device managed by an external sync client that supports file renames. Run exchange on both sides. Concurrent edits fork into separate copies, and deletions stay local. Each changed book creates a complete archive at the next exchange. Clean up old snapshots manually. Unreferenced media may remain in private storage.

## Build and test

Use Android Studio supporting AGP 9.5 with JDK 21, SDK Platform 36, Platform Tools and Build Tools 36.0.0. Open the root containing settings.gradle.kts. Sync Gradle, select standardDebug or offlineDebug and run on a connected tablet. The first build requires network access.

```bash
./gradlew testStandardDebugUnitTest assembleStandardDebug
./scripts/model.sh
./gradlew assembleOfflineDebug
./gradlew connectedOfflineDebugAndroidTest
```

The last command needs a device or emulator. On Windows use gradlew.bat and place the original model at `app/src/offline/assets/ru.zip`. The build verifies the archive digest. Look under `app/build/outputs/apk/{standard,offline}/debug/` for outputs. Use separate test hardware without personal notes for instrumentation.

## Implementation and remaining checks

Kotlin and Compose host a dedicated MotionEvent drawing view. Hardware rendering caches page display lists with RenderNode. SQLite transactions persist vector edits through one writer. A process kill can lose an active stroke and queued changes. Undo history is session-local. First-time rendering of large attachments may stall.

The Xiaomi Focus Pen Pro advertises gesture shortcuts in Mi Canvas. This app listens for standard Android primary stylus events. Availability of a double tap, concurrent fingers and pen, pressure, tilt and palm rejection on HyperOS must be tested. Use the [physical device checklist](docs/PEN-CHECKLIST.ru.md) before relying on it for an 80–100 minute lecture.

Original code is licensed under [GPL-3.0-only](LICENSE). See [NOTICE](NOTICE) and the packaged license files for dependencies.

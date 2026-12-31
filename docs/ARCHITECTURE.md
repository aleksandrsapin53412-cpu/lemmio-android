# Architecture

The app is organized by responsibility inside one Android module. The two APK flavors share the same schema and package. The only flavor-specific input is the Russian speech archive. Replacing one APK with another requires the same signing certificate.

## Input and rendering

Compose owns controls and library navigation. AndroidView embeds Board, a custom View that reads MotionEvent pointer IDs, historical samples, stylus type, pressure and tilt. A finger changes the viewport. A pen contributes page-local points. Each pointer is tracked independently. ACTION_CANCEL and the cancelled pointer-up flag discard provisional ink.

Board records the visible pages into RenderNode display lists on hardware canvases and draws provisional strokes on top. For software tests and infinite canvases Drawing uses Canvas directly. Dirty pages are rebuilt after each edit. The free canvas culls by bounding boxes. Dense sheets, PDF decoding and large lassos still need hardware profiling. There is no front-buffer prediction. Geometry.kt defines variable-width vectors, polygon selection, analytic stroke splitting and bounded in-memory undo per page. The stored pressure channel contains the scaled width factor used when the stroke was captured. It is not a raw sensor recording.

## Durability

Store uses SQLiteOpenHelper, foreign keys, WAL and transactions. The editor enqueues immutable additions and removals on one writer. Undo and redo generate edits through the same path. A revision and its data change in a single transaction. The activity waits for queued writes on pause. An unfinished gesture or edit that has not reached commit can be lost if the process dies. The app does not promise recovery from device loss without an external backup.

Each mark stores a version, point count and big-endian float coordinates, pressure factor, tilt, and integer time offset. PDFs, photos, fonts and WAVs use random local media IDs. Deleting a notebook removes its database records. Unreferenced media may persist in app storage until a future cleanup or uninstall.

## Document exchange

Archives exports one notebook and the referenced assets to a versioned ZIP. A trailing completion entry rejects interrupted app writes. Import constrains counts, uses fresh asset IDs, and rolls back on failure. Only open files from trusted sources. Handwriting training samples, app preferences and model files are device-local. Manual restore gives the book a new identity. Exchange uses the Storage Access Framework, stages a .part file and requires rename support. It skips seen versions, fast-forwards known ancestors and forks on divergence. Each revision stores at most 1,000 ancestor IDs. Deletion is local. The external tool propagates files, while the user triggers exchange in Lemmio. Automatic backup uses JobScheduler and is subject to Android battery restrictions. Backups are unencrypted and have no automatic retention limit.

## Speech

Recorder is a foreground microphone service. At 16 kHz mono PCM16 the capture rate is 32,000 bytes per second. It refreshes the WAV header periodically. Speech uses a separate thread to read from the recorded file, so slow Vosk decoding need not block capture. It validates the model archive digest before extraction. Standard can import the same ZIP used by Offline. No internet permission is requested. Approximate transcript times are segment boundaries. Vosk is a speech engine, with no mathematical notation parser. importAudio uses platform audio codecs and a simple mono resampler for PCM16. Restart transcription manually after an interrupted recognition pass.

## References

- [Android stylus input](https://developer.android.com/develop/ui/views/touch-and-input/stylus-input/advanced-stylus-features)
- [Display lists](https://developer.android.com/reference/android/graphics/RenderNode)
- [SQLite](https://developer.android.com/reference/android/database/sqlite/SQLiteOpenHelper)
- [PDF rendering](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer)
- [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
- [Foreground microphone services](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone)
- [Vosk models](https://alphacephei.com/vosk/models)
- [Xiaomi Focus Pen Pro](https://www.mi.com/global/product/xiaomi-focus-pen-pro/)

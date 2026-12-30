# Verification

## Automated checks

Run the host suite with `./gradlew testStandardDebugUnitTest`. JUnit exercises segment intersections, erasing, pressure and tilt response, selection, transforms, undo branching, binary vector round trips and a WAV duration header representing 100 minutes. The WAV test uses a sparse file. It does not run a 100-minute recording.

Robolectric exercises the Android activity, SQLite, page duplication, cancellation, finger input, text search, ZIP import and conflicting edits. Rendering uses test data. The drawn graph in the screenshots is a fixture, not automatic function plotting. Test reports are generated under app/build/reports/tests. PNG captures are generated under app/build/screens.

Run `./gradlew connectedOfflineDebugAndroidTest` on an isolated Android target after preparing the model. DeviceTest exports a two-page PDF and imports it through PdfRenderer, then checks Vosk model loading and the recognizer API on silence. Platform PDF functions need Android native implementations unavailable in the host test environment. The bundled model test requires the Offline variant.

## Results for 0.1.0

Both APK variants built with target SDK 36. APK signing, 16 KiB ZIP alignment, archive integrity and the presence of the expected speech model were verified. The device test APK compiled and has not run on hardware. All 15 local tests passed. IntegrationTest targets API 35 and TabletTest targets API 36 under Robolectric.

| Suite | Test | Result |
| --- | --- | --- |
| GeometryTest | longStrokeRoundTrip | Pass |
| GeometryTest | lectureDuration | Pass |
| GeometryTest | wholeAndMiss | Pass |
| GeometryTest | pressureAndTilt | Pass |
| GeometryTest | redoBranch | Pass |
| GeometryTest | selectionAndResize | Pass |
| GeometryTest | exactCut | Pass |
| IntegrationTest | backupAndRollback | Pass |
| IntegrationTest | penCancelAndFinger | Pass |
| IntegrationTest | writeReadDuplicate | Pass |
| IntegrationTest | conflictKeepsBoth | Pass |
| IntegrationTest | textAndSearch | Pass |
| IntegrationTest | activityRenders | Pass |
| TabletTest | penStaysActiveAcrossTwoFingerNavigation | Pass |
| TabletTest | portraitEnglishEditor | Pass |

## Host measurements

A standalone codec check processed 10,000 strokes of 100 points each per run. Each round trip encoded and decoded 20,080,000 bytes and checked every point for equality. On the shared two-vCPU Linux worker with JDK 21 and a 192 MB heap, four runs took 1.208, 1.922, 1.279 and 1.283 seconds. These are codec measurements under concurrent build load. They do not measure pen latency or SQLite throughput.

Reproduce after compiling standardDebug by setting CLASSES to the directory containing dev/inkpad/Vectors.class and STDLIB to kotlin-stdlib-2.3.21.jar.

```bash
java -Xmx192m -XX:TieredStopAtLevel=1 -cp "$CLASSES:$STDLIB" scripts/CodecBenchmark.java
```

A separate smoke check loaded vosk-model-small-ru-0.22 in Linux Vosk 0.3.45. A short synthetic Russian utterance produced recognizable counting but multiple errors in the math sentences. This is not a quality estimate for a real lecturer. The Android library is version 0.3.75. A real 80–100 minute capture and Xiaomi hardware tests are outstanding.

See the [on-device checklist](PEN-CHECKLIST.ru.md) and [release gates](RELEASE.md).

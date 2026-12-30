# Release checklist

- [ ] Agree on app name, repository name and permanent Android package ID. Review dependency notices.
- [ ] Complete the [physical stylus checklist](PEN-CHECKLIST.ru.md), 100-minute lecture, PDF and restore trials. Record device and OS versions. Confirm regional privacy requirements and consent for recording.
- [ ] Run the manual Android 16 CI job including instrumentation. Review test results, accessibility, lint, screenshots and changelog.
- [ ] Generate a dedicated long-lived signing key under the publisher’s control. Keep the key and signing credentials outside the project and back them up separately. Use Android Studio’s signed APK workflow for both release flavors with the same key.
- [ ] Verify the package, signing certificate, native alignment, APK checksums, model digest and a clean installation. Rehearse update and restore. Debug APKs are for development.
- [ ] Obtain explicit approval for the remote, its visibility, tag, source archive, release notes and binaries. Do not push or publish during preparation.
- [ ] Provide corresponding GPL source and notices with the exact release. Distribute the unchanged Vosk model, its license and import instructions alongside Standard when needed.

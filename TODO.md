# TODO

- [ ] **Sign the release build with a real key.** Release APKs are still signed with the debug key.
  - Make a release keystore. Keep it out of git, read its passwords from `~/.gradle/gradle.properties` or env vars, and back it up somewhere safe.
  - Android refuses an in-place install over an app signed with another key. To keep rules on installed phones, rotate the key with APK Signature Scheme v3 (`apksigner rotate`, old key → new key) instead of uninstalling. Or export rules first (Settings → Backup), reinstall, and import them.

<img src="assets/icon.svg" width="64" height="64" alt="">

# Burrow

A better permission manager for Android. Per app, you can:

- **Block Wi-Fi and/or mobile data.** This uses a local VPN firewall and needs no root. Blocked apps are routed into a tunnel that drops their traffic, and every other app keeps its normal route.
- **Turn off runtime permissions:** location, camera, microphone, files & media, contacts, phone, SMS, calendar, nearby devices, notifications, body sensors and physical activity.
- **Turn off special access:** running in background, reading the clipboard, starting its own VPN, all files access, drawing over other apps, installing apps, changing system settings, exact alarms and usage access.
- **Cut network at system level:** turn off background data, or turn off all networks. All networks needs Android 14+ and a supported, enabled OEM deny chain. Enabling it can activate existing rules for other apps.

The firewall works out of the box. Permission and special-access switches use [Shizuku](https://shizuku.rikka.app/) or verified root. Android can still refuse changes such as restricted permissions. Without either backend, use Open system app info for manual changes.

In Settings, tap **Check root access** and approve your root manager’s prompt. Burrow checks for UID 0. The selection lasts for the app process. Disconnecting stops Burrow using root but does not revoke your root manager’s grant. Root tools on non-system apps include pause, resume and force stop. Resume paused apps before uninstalling Burrow. Reset app operations applies only to the selected package and does not reset runtime permissions.

The app has no INTERNET permission, and rules never leave the phone.

## Firewall modes

Choose VPN for local filtering without root. If you use Tailscale or another VPN, choose Root to leave the VPN slot available. Disable Android’s Always-on VPN setting for Burrow before connecting another VPN. Root mode requires superuser access and compatible kernel features.

## App icons

Under **Settings → Appearance → App icon**, select a preview and apply it. Android themed icons may use the launcher’s colors.

<img src="assets/icon.png" width="64" alt="Original"> <img src="assets/icons/dark.png" width="64" alt="Dark"> <img src="assets/icons/light.png" width="64" alt="Light"> <img src="assets/icons/sage.png" width="64" alt="Sage"> <img src="assets/icons/dusk.png" width="64" alt="Dusk"> <img src="assets/icons/sand.png" width="64" alt="Sand">

## Timed internet pause

With the firewall active, open an internet-enabled app in Burrow and choose **Pause internet**. Pick 5 minutes, 15 minutes, 1 hour or 8 hours. The pause applies to both Wi-Fi and mobile data. It leaves the underlying rules editable. Find a pause under **Restricted** and use **End internet pause** to cancel it early. Pauses use local deadlines, so clock changes can affect them. Android sleep may delay expiry until wake. No rules are enforced while the firewall is off.

## Build

```sh
./gradlew assembleDebug          # locally installable debug APK
./gradlew testDebugUnitTest      # unit tests
./gradlew connectedBenchmarkAndroidTest   # perf tests on a connected device; results in logcat tag B00M_PERF
```

Needs JDK 17 and Android SDK 36 with Build Tools 35.0.0 and a side-by-side NDK installation. Release signing requires the upload key. See [Publishing Burrow](RELEASE.md) for Fastlane, GitHub Actions and Google Play setup.

## Design

Native Kotlin + Jetpack Compose. Tokens come from T3 Code mobile: zinc neutrals, a blue accent, DM Sans, 28dp grouped cards, 56dp rows and Wi-Fi/data quick toggles on every row.

## Limits

- Android allows one VPN at a time, so the firewall can't run next to another VPN app. Use **All networks** (root or Shizuku, supported Android 14+ devices) instead.
- Turn on *Always-on VPN* for Burrow in system settings so blocks survive reboots.

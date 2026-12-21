# Play Console answers

What I enter under **Policy and programs → App content** and **Store presence** for `app.burrow.android`. Listing text, icon and feature graphic live in [fastlane/metadata/android/en-US](fastlane/metadata/android/en-US).

## Privacy policy

https://burrow-privacy.jotko.workers.dev (source in `~/pages/burrow-privacy`). Move it to a domain Panelab owns before production.

## Data safety

- Does the app collect or share any required user data types? **No.**
- Basis: the manifest has no `INTERNET` permission, there are no analytics, ads or crash SDKs, and `allowBackup` is false. Installed apps, usage stats and the blocked-connection log are processed on the device only, which Play does not count as collection.
- Encryption in transit and deletion request questions do not apply when nothing is collected.

## Ads, audience, content rating

- Contains ads: **No.**
- Target audience: **18 and over.** Burrow is a device tool, not made for children.
- Content rating questionnaire: category **Utility, productivity, communication or other**. Every content question is **No**. No user interaction, no sharing of location, no purchases.

## App access

All features work without an account. Reviewer note:

> Burrow needs no login. The firewall works without root: open Burrow, pick any app, turn off Wi-Fi or mobile data, then accept Android's VPN prompt. The app's traffic is dropped locally; other apps are unaffected. Permission, special-access, Sleep and Focus pause/hide controls need root or Shizuku (shizuku.rikka.app). Without them, Burrow shows a notice and opens the system app info page instead.

## VpnService declaration

- Core functionality category: **Device security: firewall.**
- Description:

> Burrow is a per-app firewall. It uses VpnService to create a local tunnel on the device. Only apps the user blocks are routed into it, and their packets are dropped on the device. No traffic is sent to a remote server, Burrow has no INTERNET permission, and traffic from other apps never enters the tunnel. Burrow does not collect, inspect payloads of, or redirect user traffic, and is not used for ads.

- Policy: https://support.google.com/googleplay/android-developer/answer/12564964. The listing must say it uses VpnService; `full_description.txt` does.

## QUERY_ALL_PACKAGES

- Use case: **Device search / antivirus / security and firewall-style app management.**
- Justification:

> Burrow is a firewall and permission manager. Its core function is letting the user block network access and permissions for any installed app, which requires listing every installed app. The list stays on the device.

## Foreground service: special use

- Service: `SleepService`, type `specialUse`.
- Justification (matches the manifest subtype):

> Keeps Wi-Fi, mobile data and Bluetooth off overnight and turns them back on when the user unlocks. The user starts it by enabling Sleep mode and it stops at the end of the window.

- Demo video: record enabling Sleep, the notification, and radios returning at wake.

## Exact alarms

`SCHEDULE_EXACT_ALARM` is requested, not `USE_EXACT_ALARM`, so no declaration form. Burrow works when the user denies it, with less precise schedule boundaries.

## Usage access

`PACKAGE_USAGE_STATS` is granted by the user in system settings. It powers screen time and per-app data use, on device only.

## Demo video

https://burrow-privacy.jotko.workers.dev/demo.mp4 (85 s, emulator): app list, firewall toggle, per-app Wi-Fi block, Activity log, Sleep mode settings. Used for the QUERY_ALL_PACKAGES and foreground service forms. The emulator has no root or Shizuku, so Sleep is shown but not running. Record a real-device clip of Sleep's notification if Google asks.

## Account type

I publish from a **personal** account. Google says apps approved to use VpnService must use an organization account (https://support.google.com/googleplay/android-developer/answer/13634885), so the VpnService declaration may be refused. If it is, upgrade the account to organization in Play Console (needs a registered business and a D-U-N-S number) and resubmit. Personal accounts also need a closed test with at least 12 testers opted in for 14 days before applying for production.

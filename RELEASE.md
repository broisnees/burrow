# Publishing Burrow

## First upload

1. Back up the upload key and password separately in secure storage. The local setup keeps them in `~/.config/burrow/upload.p12` and `~/.config/burrow/password`. Never put either in Git, chat or an issue. GitHub secrets cannot be downloaded as a backup.
2. Open [Play Console](https://play.google.com/console/). Register with the Google account that will own the app. Choose personal or organization, complete payment and identity verification, and complete any device verification shown on the dashboard.
3. Choose **All apps → Create app**. Enter Burrow, your default language, App, and your pricing choice. Review the declarations. Confirm that you want the permanent package ID `app.burrow.android` before uploading. If this package already exists in your account, use its existing listing and registered upload key instead.
4. Open **Test and release → Testing → Internal testing → Testers**. Create an email list with your own Google account and any testers, select it, enter the feedback contact and save.
5. Under **Releases → Create new release**, enable Play App Signing. For a new app, Google can generate and hold the distribution key. Upload [app-release.aab](app/build/outputs/bundle/release/app-release.aab) from the local build or the extracted workflow artifact. Keep the mapping file for crash reports. Enter release notes, save, review warnings, then roll out to internal testing when ready. Complete any required dashboard tasks.
6. Copy the opt-in link from **Testers**. Open it on a phone using the invited account, join, and install through Play. A debug build or a directly installed APK can have a different signer. Export rules via Settings → Backup before uninstalling a conflicting build, then import them after installing. Uninstalling clears local data.
7. Test the local VPN consent and blocking, reboot, notifications, scheduled rules with and without Alarms & reminders access, backup and restore, and operation without root or Shizuku. Check the pre-launch report and test the native helper on a compatible rooted device.

## Prepare for review

- In **Grow users → Store presence → Main store listing**, add descriptions, [512 px icon](assets/icon.png), a feature graphic, actual device screenshots and support details. Explain that Burrow uses Android VpnService locally to drop blocked traffic, and which controls require root or Shizuku.
- In **Policy and programs → App content**, complete the privacy policy, Data safety, audience, ads, content rating, app access and any declarations shown. Publish a truthful, publicly accessible privacy policy and link it in the app. Review dependencies, local logs, backups and privileged operations before answering.
- Explain why installed-app visibility is essential for selecting apps, what the VPN does, and why Sleep uses a special-use foreground service. Provide requested demo videos and reviewer steps. Disclose any sensitive access in-app and obtain required consent. Review [permissions policy](https://support.google.com/googleplay/android-developer/answer/9888170) and [target API rules](https://support.google.com/googleplay/android-developer/answer/11926878). Successful signing does not guarantee approval.
- For [affected personal accounts](https://support.google.com/googleplay/android-developer/answer/14151465), run a **closed test** with at least 12 testers continuously opted in for 14 days. Internal testing alone does not qualify. Gather feedback, apply for production access on the dashboard, then promote the tested release to production, select countries, review and submit. Check Publishing overview for pending review or publication actions.

## Connect Fastlane after the first manual upload

1. In [Google Cloud](https://console.cloud.google.com/), select or create a project. Enable **Google Play Android Developer API** under APIs & Services → Library.
2. In **IAM & Admin → Service Accounts**, create a dedicated account. It needs no project owner role. Copy its email.
3. In Play Console **Users and permissions → Invite new users**, grant that email access only to Burrow, with app information read access and permission to release to testing tracks. Send the invitation. Leave production and financial permissions off.
4. In Cloud, open that account → **Keys → Add key → Create new key → JSON**. Keep the downloaded file outside the repository. In [GitHub environments](https://github.com/panelab/burrow/settings/environments), open **release → Add environment secret**. Name it `PLAY_SERVICE_ACCOUNT_JSON` and paste the entire JSON. Alternatively run the following from the repo, substituting your private file path.

   ```sh
   gh secret set PLAY_SERVICE_ACCOUNT_JSON --env release < /secure/path/key.json
   ```

5. Follow [Google's API setup guide](https://developers.google.com/android-publisher/getting_started) if access fails. Check the invited email, package, permissions and enabled API. Revoke leaked credentials immediately.

## Subsequent releases

Open [Actions](https://github.com/panelab/burrow/actions) → **Android release → Run workflow** on main, or run `gh workflow run release.yml -R panelab/burrow -f version=0.0.6 -f track=alpha`. Inputs:

- **track**: `none` builds only. `internal` or `alpha` (closed testing) uploads the bundle, mapping file and `fastlane/metadata/android/en-US/changelogs/default.txt` as a draft release on that track. Review and send it from Publishing overview in Play Console.
- **listing**: pushes the title, descriptions, icon, feature graphic and phone screenshots in `fastlane/metadata/android/en-US`. Edit the files and commit them first.
- **github**: creates a GitHub draft release with the signed APK. Review it under Releases before publishing.

None of them sends anything to Google for review or publishes to production. Download the build from the run summary in every case. Update `changelogs/default.txt` before each release.

Locally, with the JSON key exported as `PLAY_SERVICE_ACCOUNT_JSON`, run `bundle exec fastlane android play track:alpha` after `package_release`, or `bundle exec fastlane android listing`.

Each new run uses version code 11 plus the workflow run number and defaults to version name 0.0.(run number + 1). Enter an explicit name such as 1.0.0 for a milestone. Continue entering names after changing the version series. Re-running the same run reuses its code. Start a new run for a new upload. Raise the offset if Play already has higher codes.

The release environment is restricted to main. Its signing secrets are BURROW_KEYSTORE_BASE64 (base64 of the PKCS12 file) and BURROW_STORE_PASSWORD (shared store and key password, alias upload). Protect main and review workflow changes before merging. Play and direct APK installs use different signing keys when Google generates the distribution key. Keep users on one channel for seamless updates.

## Local builds

Use Linux, JDK 17, SDK 36, Build Tools 35.0.0, NDK 29.0.14206865, Ruby 3.2 and Bundler. On the configured machine run

```sh
source ~/.config/burrow/env
bundle install
bundle exec fastlane android ci
bundle exec fastlane android package_release
```

On another machine set ANDROID_HOME to the SDK directory, BURROW_STORE_FILE to the absolute keystore path and BURROW_STORE_PASSWORD from secure storage. The local defaults are 0.0.1 and code 11. Set BURROW_VERSION_NAME and BURROW_VERSION_CODE for later local builds and coordinate codes with CI. Without credentials Gradle can build unsigned release artifacts. The Fastlane release lane requires credentials and verifies both signatures.

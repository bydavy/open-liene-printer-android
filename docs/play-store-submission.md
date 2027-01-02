# Publishing Open Liene to Google Play

This is the operator checklist for the first release. The build, signing, CI,
and store assets are already in the repo; the steps below are the ones that
must happen in Google Play Console and Google Cloud.

The app is a personal-account app created before 13 November 2023, so the
12-tester / 14-day closed-testing gate does **not** apply.

## What is automated

- `./gradlew :app:bundleRelease` builds a signed AAB with `versionCode`
  derived from `versionName` (`0.4.0` → `400`, `targetSdk 36`).
- The `Release Android AAB and APK` workflow builds the signed APK and AAB,
  publishes a GitHub release, and (when `PLAY_UPLOAD_ENABLED` is `true`)
  uploads the AAB to the **production** track.
- Release builds refuse to run without the upload keystore; there is no
  debug-signing fallback.

## What cannot be automated

Google's Play Developer API cannot create an app or perform the first upload,
and a first-time production API release is blocked until a release exists on an
earlier track. So the first AAB must be uploaded manually in Play Console. That
upload is also where Play App Signing is configured.

## Prerequisites

- A Google Play developer account with identity verification completed.
- The package name registered under **Android developer verification** (the
  Play package-registration deadline was 30 September 2026; new apps are
  normally registered when the app is created).
- The upload key at `~/.android-keystores/open-liene-upload.jks` and its
  credentials in `~/.android-keystores/open-liene-upload.env`. Back both up
  offline; never commit them.
- The files in `play/` (listing copy, icon, feature graphic, screenshots).

## 1. Create the app

In Play Console → **All apps** → **Create app**:

- App name: **Open Liene — Photo Printer**
- Default language: **English (United States)**
- App or game: **App**
- Free or paid: **Free**
- Package name, if prompted: **`io.github.bydavy.openliene`**
- Accept the developer program policies and US export declarations.

The package name is set on the first upload (or when the Console asks for it
during app creation) and cannot be changed afterwards. Confirm it is the
intended final package.

## 2. First upload — choose one path

### Option A — bootstrap internal release, then automate v0.4.0 (recommended)

This gives you a real v0.4.0 production release through CI while satisfying
Play's "earlier track first" rule.

1. Build a throwaway bootstrap AAB (versionCode 399):

   ```sh
   export JAVA_HOME="$HOME/Library/Java/JavaVirtualMachines/corretto-17.0.3/Contents/Home"
   source "$HOME/.android-keystores/open-liene-upload.env"
   ./gradlew :app:bundleRelease -PappVersionName=0.3.99
   ```

2. In Play Console → **Testing → Internal testing**, create a release and
   upload `app/build/outputs/bundle/release/app-release.aab`.

3. On the first upload, accept **Play App Signing** with Google's generated
   app-signing key. The keystore you generated becomes your **upload key**.
   Complete the internal-testing rollout (do not promote 0.3.99 to
   production).

4. Complete all **App content** and **Store listing** sections below. Play
   will not review a production release until they are complete.

5. Set the GitHub secrets and variable, then push the `v0.4.0` tag. CI builds
   versionCode 400 and uploads it to production:

   ```sh
   git tag v0.4.0
   git push origin v0.4.0
   ```

   If the API still reports a production precondition failure, upload the
   v0.4.0 AAB manually to production and keep the automation for v0.4.1.

6. Watch the workflow, then the Play Console **Production** track, and submit
   the release for review if the API left it as a draft.

### Option B — manual v0.4.0, automate from v0.4.1

1. Build v0.4.0 and upload it manually to **Internal testing**; configure Play
   App Signing as above.
2. Install from the internal-testing opt-in link, smoke-test, then promote the
   release to production in the Console and roll it out.
3. Set up the GitHub secrets, but leave `PLAY_UPLOAD_ENABLED` unset. Tag and
   automate from v0.4.1 onward.

Do **not** manually upload v0.4.0 and then push the `v0.4.0` tag with
`PLAY_UPLOAD_ENABLED=true`: Play rejects a reused versionCode.

## 3. GitHub secrets and the Play service account

The GitHub CLI is installed but not authenticated. Run `gh auth login` first,
or add the values in the repository's Settings → Secrets and variables.

### Upload key secrets

```sh
gh secret set LIENE_KEYSTORE_BASE64 \
  --repo bydavy/open-liene-printer-android \
  --body "$(base64 < "$HOME/.android-keystores/open-liene-upload.jks")"

source "$HOME/.android-keystores/open-liene-upload.env"
gh secret set LIENE_KEYSTORE_PASSWORD --repo bydavy/open-liene-printer-android --body "$LIENE_KEYSTORE_PASSWORD"
gh secret set LIENE_KEY_ALIAS        --repo bydavy/open-liene-printer-android --body "$LIENE_KEY_ALIAS"
gh secret set LIENE_KEY_PASSWORD     --repo bydavy/open-liene-printer-android --body "$LIENE_KEY_PASSWORD"
```

### Play service account

1. In Google Cloud Console, create or select a project and enable the
   **Google Play Android Developer API**.
2. Create a service account and download its JSON key to
   `$HOME/play-service-account.json` (never commit it).
3. In Play Console → **Users and permissions** → **Invite new users**, invite
   the service account email. If the app exists, grant it app-level:
   - Release to production, exclude devices, and use Play App Signing
   - Release to testing tracks
   - View app information and download bulk reports

   If the app does not exist yet, grant account-level access first; you can
   scope it down after the app is created. Permission propagation can take a
   few minutes.
4. Store the JSON as a secret:

   ```sh
   gh secret set PLAY_SERVICE_ACCOUNT_JSON \
     --repo bydavy/open-liene-printer-android \
     < "$HOME/play-service-account.json"
   ```

### Enable automated uploads

Only after the app exists and an earlier-track release exists:

```sh
gh variable set PLAY_UPLOAD_ENABLED --body true \
  --repo bydavy/open-liene-printer-android
```

The workflow's `play` job is skipped while this variable is unset or false.

## 4. App content answers

Complete **Play Console → Policy and programs → App content**:

| Section | Answer |
| --- | --- |
| Ads | No ads |
| App access | All functionality available without special access. A paired Bluetooth printer is required only to print; the editor, collage, and print preview work without one. |
| Content rating | Complete the IARC questionnaire. No violence, sexuality, language, controlled substances, gambling, or user-generated content sharing. Utility/photography app; expected Everyone / PEGI 3. |
| Target audience | 13+; not designed for children |
| News app | No |
| COVID-19 contact tracing | No |
| Government app | No |
| Financial features | No |
| Health apps | No |
| Data safety | No data collected or shared. The app has no internet permission, accounts, analytics, ads, or crash reporting. |
| Foreground service | `connectedDevice`; started by the user when printing over Bluetooth. Explain that it keeps the upload/print job alive. |
| Photo and video permissions | Not applicable; the app uses the system picker/share sheet and requests no media or storage permission. |
| Advertising ID | No |
| Export compliance | No app-implemented encryption |

Reviewer notes to include:

> No login. Open the app, tap Choose photo, and select any image; the editor,
> collage, framing, and print confirmation are fully usable without hardware.
> Printing requires a compatible Liene/Hannto Bluetooth printer paired in
> Android's Bluetooth settings; we cannot provide hardware to reviewers.

## 5. Store listing

Play Console → **Grow → Store presence → Main store listing**:

- Title, short description, full description, and release notes: copy from
  `play/listing/en-US.md`.
- App icon: `play/graphics/icon-512.png` (512×512, 32-bit PNG).
- Feature graphic: `play/graphics/feature-graphic-1024x500.png`.
- Phone screenshots: `play/screenshots/01-share-a-photo.png` through
  `05-print-confirmation.png` (5 screenshots, 1080×2340, 24-bit RGB).
- Category: **Photography**.
- Tags: photo printer, Bluetooth printing, collage, Liene, Hannto.
- Contact email: **fill this in the Console** (deliberately not stored in the
  repo).
- Website: `https://github.com/bydavy/open-liene-printer-android`.
- Privacy policy:
  `https://bydavy.github.io/open-liene-printer-android/privacy.html`.

### Hosting the privacy policy

Enable GitHub Pages for the repository: **Settings → Pages → Build and
deployment → Source: Deploy from a branch → Branch: `main` / `/docs` → Save**.
The policy then renders at
`https://bydavy.github.io/open-liene-printer-android/privacy.html`. The
`docs/index.md` page provides a small landing page.

## 6. Release and verify

1. Install the build from the internal-testing opt-in link on a real device.
   Verify the editor, gallery share target, collage, dark mode, and (with a
   printer) connection and printing.
2. Check the **Pre-launch report** for crashes and API-36 issues.
3. Select countries/regions, complete the production rollout, and submit for
   review.
4. After approval, the Play listing is live. Future releases: bump the version
   in a tag (`v0.4.1`), push it, and CI builds/uploads to production.

## 7. Local build and verification

```sh
export JAVA_HOME="$HOME/Library/Java/JavaVirtualMachines/corretto-17.0.3/Contents/Home"
source "$HOME/.android-keystores/open-liene-upload.env"

./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:lintDebug
./gradlew :app:bundleRelease -PappVersionName=0.4.0

BT="$HOME/Library/Android/sdk/build-tools/37.0.0"
APK=app/build/outputs/apk/release/app-release.apk
AAB=app/build/outputs/bundle/release/app-release.aab

"$BT/aapt2" dump badging "$APK" | grep -E "^package:|targetSdkVersion"
"$BT/apksigner" verify --print-certs "$APK"
"$BT/zipalign" -c -P 16 -v 4 "$APK"
jarsigner -verify -verbose -certs "$AAB" | tail -3
```

Expected: `versionCode='400' versionName='0.4.0'`,
`targetSdkVersion:'36'`, a certificate with
`CN=Open Liene Upload`, and `Verification successful` from zipalign.

The AAB also validates with bundletool:

```sh
java -jar "$HOME/.local/share/liene-tools/bundletool-all-1.18.3.jar" \
  validate --bundle="$AAB"
java -jar "$HOME/.local/share/liene-tools/bundletool-all-1.18.3.jar" \
  dump config --bundle="$AAB" | grep PAGE_ALIGNMENT_16K
```

## 8. Troubleshooting

| Symptom | Cause / fix |
| --- | --- |
| `Package not found` | The app does not exist in Play Console, or no AAB has ever been uploaded. Do the manual first upload. |
| `Precondition check failed` | Trying a first-time production API release without an earlier-track release. Use the bootstrap internal release (Option A). |
| `Only releases with status draft may be created on draft app` | The app has not been reviewed/published yet. Do the first release manually in the Console. |
| `Version code 400 has already been used` | Do not upload the same versionCode twice. Bump the versionName, or don't tag after a manual upload. |
| `Refusing to build a release artifact without signing` | Source `~/.android-keystores/open-liene-upload.env` locally, or set the four `LIENE_*` repository secrets. |
| Upload rejected for target API | Confirm `targetSdk = 36`; this repo is already on API 36. |
| 16 KB page-size warning | `libandroidx.graphics.path.so` is already 16 KB aligned; re-run `zipalign -c -P 16` and the bundletool config check. |
| Trademark complaint risk | The listing says "Unofficial" and disclaims affiliation. No vendor assets or code are redistributed. |

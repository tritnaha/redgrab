# RedGrab

Android app for adult clips: it saves your RedGifs likes and collections to the phone for offline viewing, and browses and saves short porn videos and GIFs from Reddit, FikFap, sex.com, EroMe and 4chan.

Personal project. Adult content (18+). Not affiliated with any of the sites.

## Screenshots

Taken on an emulator by the screenshot test, with made-up clips. Nothing in them comes from any site.

<p>
  <img src="screenshots/v13-saved.png" alt="Saved tab" width="230">
  <img src="screenshots/v13-online.png" alt="Online tab" width="230">
  <img src="screenshots/v13-clip.png" alt="A clip opened over the list" width="230">
</p>
<p>
  <img src="screenshots/v13-theme-spines.png" alt="Spines theme" width="170">
  <img src="screenshots/v13-theme-contact.png" alt="Contact sheet theme" width="170">
  <img src="screenshots/v13-theme-house.png" alt="House lights theme" width="170">
  <img src="screenshots/v13-theme-atlas.png" alt="Night atlas theme" width="170">
</p>
<p>
  <img src="screenshots/v13-editor-trim.png" alt="Editing a clip" width="170">
  <img src="screenshots/v13-statistics-viewed.png" alt="Statistics" width="170">
  <img src="screenshots/v13-settings.png" alt="Settings" width="170">
  <img src="screenshots/v13-whats-new.png" alt="What's new after an update" width="170">
</p>
<p>
  <img src="screenshots/v13-sideways.png" alt="Saved tab with the phone turned sideways" width="700">
</p>

## Features

Four tabs: **Saved** (your clips), **Browse** (your collections, tags, performers, niches and categories), **Online** (the sites) and **Settings**.

**Library**
- Syncs your RedGifs likes and collections; downloads in HD, SD only where a clip has no HD
- Resumes interrupted downloads; retries failures; skips clips the site has deleted and takes them out of your RedGifs collections
- Download queue: save all, clear all, or take single clips out; a full phone pauses the run and keeps the queue
- Quick sync (only what is new), full sync weekly or on demand
- Background sync every 12 hours by default; downloads new clips of chosen collections; mobile data only if you allow it
- Collections of your own for clips from any site, optionally kept on RedGifs too; pick one from the Saved title
- Saving asks where: on the phone, or on RedGifs only (in one of your collections there); "Remember this choice" stops the question
- "Remove from phone, keep on RedGifs" for clips you don't need a file of
- Filter by tag, creator, niche, your own categories, length, orientation, sound, kind (videos, or GIFs and pictures), file size
- Sort by last saved, liked order, upload date, most viewed, most liked, length, file size
- Statistics: most viewed, most shared, and a history
- Library size, and a check of which saved clips are still on their site
- Import a folder of existing clips; finds byte-identical duplicates

**Online tab**

| Source | Browse by | Needs |
| --- | --- | --- |
| All sites | your feed across every site (what you follow on each), one search | whatever each site needs |
| RedGifs | Following (niches and tags you follow), Discover (picked by what you save and open), For you, search with suggestions, exact tags, niche browser, creator, related | RedGifs sign-in |
| Reddit | front page, subreddit (with suggestions), user, your saved/upvoted | a client ID |
| FikFap | hashtag, user; followed hashtags | nothing |
| sex.com | Most liked GIFs; GIF search; its categories; followed searches | nothing |
| EroMe | Hot, New, search, user; followed searches | nothing |
| 4chan | boards, threads, thread search; followed searches | nothing |

- Search suggests only tags, niches, creators and subreddits that exist. RedGifs' tag and niche lists are cached on the phone. Last searches are shown under the search box.
- Follow creators and niches; a RedGifs creator or niche is followed on your RedGifs account too. A "Creators" list shows how many new clips each has.
- "Unseen" leaves out clips you have already seen or saved.
- A content filter (straight, lesbian, gay, trans, bisexual, animated) applies to every site and search. Gay and trans are off until switched on.

**Viewing**
- Grid or wall, 2–6 per row, more when the phone is sideways
- Previews play for what is on screen, from small copies made on the phone
- Clips open over the list; tap beside the clip to go back
- Page indicator with back-to-top and go-to-page
- 16 themes; four of them (Spines, Contact sheet, House lights, Night atlas) bring a layout of their own
- Three layouts for the lists (Classic, Compact, Open), or each part set on its own

**Editing and sharing**
- Trim, crop, mute, change the look; save as a copy or over the original
- Make smaller: shows what each level would free, then each original against its smaller copy before it is replaced
- Share to WhatsApp, blurred and muted if you like, one clip or many
- Share to Subtrackt: a RedGifs clip as its link, anything else as the file
- Nothing else is shared to; the system share sheet never opens

**Backups**
- To a file or to Elgiganten Cloud, by hand or as you save; with files or links only
- Encrypted in the cloud with a password of your own
- Clips can leave the phone and play from the cloud; in that mode, clips on RedGifs only are saved there too
- An edit is kept as its original and its settings, and made again when restored

**Privacy**
- SFW mode (blurs previews, blocks playback; double-tap and unlock to turn off)
- App lock using the phone's fingerprint, face, PIN, pattern or password; while on, the app can't be screenshotted or recorded
- Speaker volume guard: keeps a clip from suddenly playing loud through the phone's speaker

**Updates**
- Updates itself from this repository's releases (Android asks once to allow it)
- Changelog shown after each update
- The RedGifs sign-in renews itself in the background

## Install

1. Download the latest `RedGrab-<version>-<build>.apk` from [Releases](https://github.com/tritnaha/redgrab/releases).
2. Open it and allow installing from that source.
3. Clips are kept inside the app. "Export all" in Settings writes plain copies to a folder you pick, in folders by site and collection.
4. Sign in to RedGifs under Settings → Accounts. You sign in on the site's own page inside the app.

Requires Android 16 or later.

Later versions install over earlier ones as long as they come from Releases. Android refuses a build signed with a different key.

The app looks for new releases by itself (when opened, and every six hours in the background).

### Reddit

Reddit needs a client ID, unless the build carries one (`-PredditClientId=…`, or the repository variable `REDDIT_CLIENT_ID` for releases):

1. Go to <https://www.reddit.com/prefs/apps> and create an app of type **installed app**.
2. Set the redirect URI to `redgrab://reddit`.
3. Paste the client ID into Settings → Accounts → Reddit and sign in.

## Privacy and security

- Sign-in tokens are encrypted with AES-256-GCM under a key held in the Android Keystore.
- Nothing is copied to a cloud or a new device unless you turn on backups. Those go to a file or to your own Elgiganten Cloud account.
- With a password set, files, their names and the lists are encrypted before they leave the phone, in the format of [rclone](https://rclone.org/crypt/)'s "crypt". The password is stored nowhere and can't be recovered.
- No analytics, no ads, no servers of its own. The app talks only to the sites you browse, to GitHub for updates and for the picture check's files and, if you sign in to it, to Elgiganten Cloud.
- Notifications never name a site or a clip and stay off the lock screen.
- The activity log stays inside the app; copies and reports have sign-ins removed.
- Clips can be kept inside the app's own storage, which no gallery, file browser or USB connection can list (the default for new installs; Settings → Library → Save folder → "Keep inside the app" moves an existing folder in). "Export all" writes plain copies out; "Use a visible folder" moves everything back out. Android offers to keep the app's data on uninstall, and its "Clear storage" opens a warning first.
- With a save folder instead, clips are ordinary files there, and the app lock covers the app, not that folder.
- The built-in browser's cookies are stored like any browser's and are removed when you sign out.

## Build

Needs JDK 17 or later and the Android SDK (platform 37).

```bash
./gradlew testDebugUnitTest assembleDebug
```

```bash
./gradlew assembleRelease
```

- The APK lands in `app/build/outputs/apk/`.
- A release build is signed with `signing/release.keystore` if that file exists, otherwise with the local debug key. The key is not in the repository.
- `-PsideBySide` builds a separate "RedGrab test" app that installs next to the normal one.
- Release builds leave out unused code and resources (about 15 MB, half of it the picture check's library); names are not obfuscated. `-PnoShrink` builds it whole.

### Tests

```bash
./gradlew testDebugUnitTest
```

One test runs against the real RedGifs site and is skipped unless asked for:

```bash
REDGRAB_LIVE=1 ./gradlew testDebugUnitTest --tests '*LiveRedGifsTest*'
```

Another asks GitHub for the latest release as the app's updater does, without a token:

```bash
REDGRAB_LIVE=1 ./gradlew testDebugUnitTest --tests '*LiveUpdateTest*'
```

### Screenshots

`app/src/androidTest/.../ScreenshotsTest.kt` fills the app with sample clips and takes the pictures above. It needs an emulator or a spare phone (it overwrites the app's sign-in and library there):

```bash
./gradlew assembleDebug assembleDebugAndroidTest
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

```bash
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

```bash
adb shell am instrument -w -e class app.redgrab.ScreenshotsTest app.redgrab.test/androidx.test.runner.AndroidJUnitRunner
```

```bash
adb pull /sdcard/Android/data/app.redgrab/files/shots screenshots
```

### Releases

Pushing a new `versionName` in `app/build.gradle.kts` runs `.github/workflows/release.yml`, which builds, signs and publishes `v<version>`. The jobs are split so the signing key (build) and the right to publish (publish) never share a job with third-party actions (the emulator tests).

- Needs the repository secret `SIGNING_KEYSTORE_B64` (the keystore, base64-encoded), and `SIGNING_STORE_PASSWORD` and `SIGNING_KEY_PASSWORD` unless the key uses the Android tools' standard password. Optional: `SIGNING_KEY_ALIAS`.
- Workflow actions are pinned to commits. A brief for an outside security review is in [`docs/SECURITY_AUDIT_BRIEF.md`](docs/SECURITY_AUDIT_BRIEF.md).
- The emulator runs Android 16; older versions are not tested.
- Release notes come from the version's section in [`CHANGELOG.md`](CHANGELOG.md). The build fails if the current version has no entry.
- Before publishing, the last release is installed on an emulator and updated to the new build; the app has to start. The on-device tests run beside it.
- After publishing, the release before is installed on an emulator and has to update itself through the app's own updater. "Run workflow" with `updater` ticked runs only that.
- The on-device tests' screenshots are pushed to the branch `ci-screenshots`; the pictures above are copied from there.
- Touch flows (`.maestro/`, run by `.github/scripts/flows.sh`) go through the app on an emulator. They report and hold nothing up.

### Picture check

The files the app recognises pictures with aren't in the APK; it fetches them from the pre-release `look-2` when they are first needed. `.github/look` makes them from published weights, `.github/workflows/look-model.yml` checks them against `files.sha256` and publishes them. That pre-release is not an app version.

## Project layout

| Path | What |
| --- | --- |
| `app/src/main/java/app/redgrab/` | App code |
| `.../ui/` | Compose screens |
| `.../RedGifsApi.kt`, `Sources.kt`, `MoreSources.kt` | Site clients |
| `.../DownloadWorker.kt`, `SyncWorker.kt` | Background downloads and sync |
| `.../Library.kt`, `Lib*.kt`, `Clip.kt`, `Db.kt` | Library state (by topic) and database |
| `.../MainViewModel.kt`, `Vm*.kt`, `Feed.kt` | Screen state, and its functions by topic |
| `.../Updater.kt`, `Changelog.kt` | Updates and changelog |
| `.../SearchIndex.kt` | Cached tag and niche lists, suggestion matching |
| `.../SecretStore.kt`, `AppLock.kt` | Token storage and app lock |
| `.../PrivateDocs.kt` | Clips kept inside the app |
| `.../Session.kt`, `SessionRenewer.kt`, `LoginActivity.kt` | RedGifs sign-in and its renewal |
| `.../Trim.kt`, `Crop.kt`, `Smaller.kt` | Editing and making clips smaller |
| `.../WhatsAppShare.kt`, `SubtracktShare.kt`, `Blur.kt` | Sharing |
| `.../ui/Themes.kt` | Themes and their looks |
| `app/src/test/` | Unit tests |
| `app/src/androidTest/` | Tests on an emulator, and the screenshots |
| `.maestro/` | Touch flows |

Built with Kotlin, Jetpack Compose, Media3, Room, WorkManager, OkHttp and Coil.

## Known limits

- 4chan, EroMe, sex.com and FikFap are checked against the real sites by the "Live sites" workflow (feeds, paging, files). Reddit is checked there too once a client ID is set; until then its code has not been run against the site.
- Following on sites other than RedGifs and Reddit is kept in the app, not on the site.
- Reddit-hosted videos are saved without sound.
- 4chan clips are mostly WebM, which some apps won't play or accept.
- FikFap streams can't be resumed part-way.
- Sites change. When one does, its source breaks until the client is updated.

## Changelog

See [`CHANGELOG.md`](CHANGELOG.md).

## Credits

- Picture check: the weights of [OpenCLIP ViT-B/16](https://huggingface.co/laion/CLIP-ViT-B-16-laion2B-s34B-b88K) by LAION, trained with [OpenCLIP](https://github.com/mlfoundations/open_clip); the word list of [CLIP](https://github.com/openai/CLIP) by OpenAI; [ONNX Runtime](https://github.com/microsoft/onnxruntime) by Microsoft. All under the MIT licence: [`.github/look/LICENSE.txt`](.github/look/LICENSE.txt).

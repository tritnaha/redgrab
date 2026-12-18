# RedGrab: what a Claude session needs to know

A personal Android app (Kotlin, Compose). This repository is public.

## Ask first: which build?

Before any work that changes code, a version or a release, ALWAYS ask the owner which build it is for:
the dev build ("RedGrab test", branch `claude/nice-sagan-1655ln`) or the regular public build (branch
`online-sources`, then `main`). Ask every time, at the start of each new piece of work, even when the
request seems to make it obvious, and don't start until the owner has answered. Only work on the build
that was named; say so if a fix would be needed in the other one too, and ask before putting it there.

## Two builds, kept apart

|  | Regular | Dev |
|---|---|---|
| Name on the phone | RedGrab | RedGrab test |
| Package | `app.redgrab` | `app.redgrab.test` (built with `-PsideBySide`) |
| Branch | `online-sources` (merged to `main` when the owner asks) | `claude/nice-sagan-1655ln` |
| Workflow | Release (`.github/workflows/release.yml`) | Dev build (`.github/workflows/dev-build.yml`) |
| Published as | a release of this repository, tag `vX.Y`, with the APK | a pre-release of this repository, tag `dev-X.Y-N`, with the APK **encrypted** (`.apk.enc`) |
| Updates from | the "latest release" (never a pre-release), plain APK only | pre-releases tagged `dev-…`, encrypted file only |
| Data | its own | its own; the two never share anything |

Rules that must keep holding:

- Neither build ever updates from the other's releases (`Updater.parseRelease` / `parseDevRelease`, and the unit
  test `theAppAndTheDevBuildNeverTakeEachOthersUpdates`). A dev build updates only when a newer dev build is published.
- Nothing runnable of the dev build is put on this public repository: no plain APK in a release, pre-release or
  artifact. What is published is encrypted (`DevFile.kt`, `.github/scripts/dev-encrypt.sh`) and only the dev build
  can open it. Pictures (the tests' screenshots) are fine.
- The key for that is worked out from the signing key (`.github/scripts/dev-key.sh`) and built into the dev app
  through the environment variable `DEV_KEY`. It is never written into the repository or a log. A dev build made
  without it can't update itself, so build one locally with
  `DEV_KEY=$(bash .github/scripts/dev-key.sh signing/release.keystore) ./gradlew -PsideBySide assembleRelease`.
- The dev build needs no private repository, token or extra secret; the owner asked for a setup with nothing to do by hand.
- The first install of a dev build on a device is from an APK handed over directly; after that it updates itself.
- The dev branch goes into `online-sources` or `main` only when the owner asks. So does `online-sources` into `main`.
- Both builds are signed with the same key. It is a repository secret; `signing/` and every `*.apk` are
  git-ignored and are never committed.
- This kind of session can't create, edit or delete releases or tags, can't write repository secrets and can't
  create repositories or tokens. Releases are made by the workflows; the rest is the owner's to do.

What the dev build is for at the moment: one "Clips" tab for saved and online clips with an Online switch
(`Unified.kt`), tried on a second device before it goes into the regular app.

The four themes with a look and a layout of their own (`ui/Themes.kt`: Spines, Contact sheet, House lights, Night atlas; each
screen hands its parts to the theme as `HeadParts`) came from the dev build and are in both builds since 13.77.

## Releasing

- The version is `versionName` and `versionCode` in `app/build.gradle.kts`; `CHANGELOG.md` needs an entry for it
  (first entry = that version; older entries end with a `[Details]` link to their commit; one line per change,
  8 to 190 characters). `ChangelogTest` checks this.
- Before a commit: `./gradlew testDebugUnitTest compileDebugAndroidTestKotlin`.
- A change to the database (`Db.kt`: a table, a column) needs a migration and a higher `version`; `DbUpgradeTest` updates the previous
  version's database on the computer and must be extended to cover it. A wrong migration stops the app from opening on the owner's phone.
- A push that changes `app/build.gradle.kts` starts the branch's workflow. Don't push again before its publish step is done.
- Every download of the build is checked against `gradle/verification-metadata.xml`. A dependency, plugin or Gradle version that is
  added or changed needs its checksums there, or the build stops. Gradle's own command for it leaves files out that a clean
  machine downloads (13.81's first run on GitHub stopped on five), so: run
  `./gradlew --write-verification-metadata sha256 --rerun-tasks testDebugUnitTest assembleRelease assembleDebug assembleDebugAndroidTest`
  with `GRADLE_USER_HOME` set to an empty folder, then `python3 .github/scripts/pin-downloads.py <that folder>`, then build once
  more from another empty folder without `--write-verification-metadata`; read what was added. A new Gradle version also needs
  `distributionSha256Sum` (from gradle.org/release-checksums) in `gradle/wrapper/gradle-wrapper.properties`.
- The job that holds the signing key runs only GitHub's own actions and restores no cache. Release builds only `main` and
  `online-sources`; the publish job refuses a file whose checksum is not the one the build job noted.
- Dev build: the job with the key (`dev`) builds, checks and encrypts, and nothing else. The emulator, the on-device tests and
  Maestro run in `tests`, which has no key. The dev build's own file can't be handed to that job (no artifact that runs), so it
  starts a twin there: the same release build under the dev build's name, with a throwaway signing key and a made-up `DEV_KEY`.
  The published file itself is first run by the `updater` job, after publishing (that job still needs the key, to open the build before).
- Features that can't be checked here are held back until the emulator run has passed; say plainly what was
  compiled but not run, and what was never tried on a phone.

## Touch flows (Maestro)

- `.maestro/app/` are the flows for the app, `.maestro/dev/` those for the dev build (their tabs differ). `release/` runs on
  the published file from a first start; `library/` on the debug build after `ScreenshotsTest.seedForFlows` has put the
  sample library in place. `.github/scripts/flows.sh` runs them; the workflows call it. They report and hold nothing up.
- The flows stay off the online side (it shows real sites), and nothing Maestro records of the screen is printed or kept.
- The Maestro version is set in `flows.sh`; its checksum belongs in `.github/maestro.sha256`.

## Drawing a look without the emulator

- `LOOKS=1 ./gradlew testDebugUnitTest --tests '*LooksTest'` draws the list of clips in each theme that has a look of its own
  (saved and online), and what the theme carries past the lists (`-further.png`: clip view, collections, Settings, the crop frame),
  to `app/build/looks/`, in about a minute. It runs on the computer (Robolectric); without `LOOKS` it is skipped.
- What it draws is sample content around the themes' real pieces (`ui/Heads.kt`, the bottom bar, `ui/TileMarks.kt`, `ui/Reach.kt`),
  not the screens themselves. Use it to judge a look while making it; what works is still decided on the emulator
  (`themesOfTheirOwn` for the lists, `themesReachFurther` for the rest).
- In a cloud session Maven Central may refuse Robolectric's large files (429). Google's mirror of it has them:
  `https://maven-central.storage-download.googleapis.com/maven2`, added for this machine only in `~/.gradle/init.d/` (not in the repository).

## Design skill (Impeccable), dev branch only

- `.claude/skills/impeccable/` and the helper agents in `.claude/agents/` are a third-party design skill (Apache 2.0, version
  in `scripts/VERSION`), installed at the owner's request for the theme work. `PRODUCT.md` and `DESIGN.md` are its records.
- Its hook is in `.claude/settings.json`: a compiled program (its "engine") runs at session start, after each Edit or Write
  and at the end of a turn. It checks web files only, so it has nothing to say about Kotlin. The owner chose to have it.
  Usage data is switched off by `env` in that file; leave it off.
- The engine is not in the repository. The cloud environment's setup script fetches it from npm (`@impeccable/cli-linux-x64`,
  the version pinned there as `IMP`). After an update of the skill that version has to match `scripts/engine-checksums.txt`.
- Never sign in to an Impeccable account or create one (`impeccable login`): that is the owner's to do, like every sign-in.

## Standing rules from the owner

- Questions to the owner are always asked through the question prompt (the dialog with choices), not in running text.
- Text in the app is short and functional: no background, no explanations.
- Sharing goes to WhatsApp and Subtrackt only, each addressed by its package (`WhatsAppShare.kt`, `SubtracktShare.kt`); the
  general share sheet never opens. Subtrackt gets a RedGifs video as its link and anything else as the file.
- Sign-ins happen inside the app, by the owner. Never type passwords or sign-in codes, never create accounts,
  never get round a CAPTCHA or bot check. A site that refuses is reported as blocked, not worked around.
- Tests against real sites print shapes and counts only: no titles, names, addresses, IDs or cookies.
- Commit messages, pull requests and code carry no model name.

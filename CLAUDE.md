# RedGrab: what a Claude session needs to know

A personal Android app (Kotlin, Compose). This repository is public.

## Two builds, kept apart

|  | Regular | Dev |
|---|---|---|
| Name on the phone | RedGrab | RedGrab test |
| Package | `app.redgrab` | `app.redgrab.test` (built with `-PsideBySide`) |
| Branch | `online-sources` (merged to `main` when the owner asks) | `claude/nice-sagan-1655ln` |
| Workflow | Release (`.github/workflows/release.yml`) | Dev build (`.github/workflows/dev-build.yml`) |
| Published to | this repository's releases, tag `vX.Y` | a private repository's releases (default `<owner>/redgrab-dev`), tag `dev-X.Y-N` |
| Updates from | this repository only | the private repository only, with a token typed into the app |
| Data | its own | its own; the two never share anything |

Rules that must keep holding:

- Neither build ever updates from the other's releases. `BuildConfig.UPDATE_REPO` (set in `app/build.gradle.kts`)
  is the one repository a build asks, and `Updater.parseRelease` only accepts a file of that repository.
  The dev workflow reads the finished APK and refuses to publish if it would ask anything else.
- A dev build updates only when a newer dev build is published. Releases of the regular app never reach it.
- Nothing runnable of the dev build is put on this public repository: no release, no pre-release, no APK
  artifact. Pictures (the tests' screenshots) are fine.
- The dev branch goes into `online-sources` or `main` only when the owner asks. So does `online-sources` into `main`.
- Both builds are signed with the same key. It is a repository secret; `signing/` and every `*.apk` are
  git-ignored and are never committed.

What the dev build is for at the moment: one "Clips" tab for saved and online clips with an Online switch
(`Unified.kt`), tried on a second device before it goes into the regular app.

## Releasing

- The version is `versionName` and `versionCode` in `app/build.gradle.kts`; `CHANGELOG.md` needs an entry for it
  (first entry = that version; older entries end with a `[Details]` link to their commit; one line per change,
  8 to 190 characters). `ChangelogTest` checks this.
- Before a commit: `./gradlew testDebugUnitTest compileDebugAndroidTestKotlin`.
- A push that changes `app/build.gradle.kts` starts the branch's workflow. Don't push again before its publish step is done.
- Features that can't be checked here are held back until the emulator run has passed; say plainly what was
  compiled but not run, and what was never tried on a phone.

## Standing rules from the owner

- Text in the app is short and functional: no background, no explanations.
- Sharing goes to WhatsApp only.
- Sign-ins happen inside the app, by the owner. Never type passwords or sign-in codes, never create accounts,
  never get round a CAPTCHA or bot check. A site that refuses is reported as blocked, not worked around.
- Tests against real sites print shapes and counts only: no titles, names, addresses, IDs or cookies.
- Commit messages, pull requests and code carry no model name.

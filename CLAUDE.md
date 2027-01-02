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
- Features that can't be checked here are held back until the emulator run has passed; say plainly what was
  compiled but not run, and what was never tried on a phone.

## Touch flows (Maestro)

- `.maestro/app/` are the flows for the app, `.maestro/dev/` those for the dev build (their tabs differ). `release/` runs on
  the published file from a first start; `library/` on the debug build after `ScreenshotsTest.seedForFlows` has put the
  sample library in place. `.github/scripts/flows.sh` runs them; the workflows call it. They report and hold nothing up.
- The flows stay off the online side (it shows real sites), and nothing Maestro records of the screen is printed or kept.
- The Maestro version is set in `flows.sh`; its checksum belongs in `.github/maestro.sha256`.

## One emulator test on its own

- The Release workflow takes `smoke` together with `only=<names of tests in ScreenshotsTest, commas between>`: about 15 minutes instead of 45. A full
  smoke run still comes before a release. The full runs' screenshots are on the branch `ci-screenshots` (`git fetch origin ci-screenshots`).

## Drawing a look without the emulator

- `LOOKS=1 ./gradlew testDebugUnitTest --tests '*LooksTest'` draws the list of clips in each theme that has a look of its own
  (saved and online), and what the theme carries past the lists (`-further.png`: clip view, collections, Settings, the crop frame),
  to `app/build/looks/`, in about a minute. It runs on the computer (Robolectric); without `LOOKS` it is skipped.
- `LOOKS=1 ./gradlew testDebugUnitTest --tests '*BackupLookTest'` draws a real screen (Settings → Backup and its questions) with the real app class
  running on the computer, records made up. The quickest way to look at a changed screen.
- `LOOKS=1 ./gradlew testDebugUnitTest --tests '*ClipButtonsLookTest'` draws the real clip view (upright, sideways, with and without Android's bar, large
  letters, the themes) and the section "Full screen" of Settings. `ClipButtonsPlaceTest` checks in every run that no button lies over another or is lost.
- In the same way: `*DislikeLookTest` (the question, blurred and hidden clips, Dislikes, Hidden tags), `*JudgeScreenTest` ("Judge clips"), `*BatteryLookTest` ("Battery used").
- What `LooksTest` draws is sample content around the themes' real pieces (`ui/Heads.kt`, the bottom bar, `ui/TileMarks.kt`, `ui/Reach.kt`),
  not the screens themselves. Use it to judge a look while making it; what works is still decided on the emulator
  (`themesOfTheirOwn` for the lists, `themesReachFurther` for the rest).
- In a cloud session Maven Central may refuse Robolectric's large files (429). Google's mirror of it has them:
  `https://maven-central.storage-download.googleapis.com/maven2`, added for this machine only in `~/.gradle/init.d/` (not in the repository).

## Dislike and the picture check (regular build)

- Clips are judged by the picture on the phone alone (`look/Look.kt`, `PictureGate.kt`); no picture, description or answer goes to anybody.
  The site's tags never judge a description; hidden tags are the owner's own list (`HiddenTags.kt`), kept the same as the account's "Blocked tags".
- The two model files aren't in the APK or the repository. `.github/look` makes them from published weights, the workflow "Look model" puts them on
  the pre-release `look-2`, and the app takes only files with the checksums in `.github/look/files.sha256`. A changed model is a new file under a new tag.
- `look-2` holds the same picture half as `look-1`, rounded otherwise: half the time for a look on ARM. A phone goes on using the old file until the new one has come (`LookHalf.before`);
  that one is deleted with the new one's first answer. A new file that can't be used here gives way to the old one and isn't fetched again (`<file>.unfit`).
- How long a look takes on ARM can be measured without a phone: a push that changes `.github/look-speed` times the variants in `variants.py` on GitHub's ARM machine, also with Android's own library.
  What counts in the end is the phone: the log's line "Picture check: … one look N ms, waiting for it …, a preview …, a video …".
- While a clip waits for its verdict it is covered: nothing in an online list may be seen before it was looked at. The emulator test
  `newestIsCheckedBeforeItIsSeen` checks that on RedGifs' real list with the real model, and notes counts and times only.
- When the descriptions change, only what is openly on screen at that moment stays open (`PictureGate.judgeBy`); all else is looked at first. Don't keep
  a record of what "was seen" for that, or go by where a clip stands: both were tried and uncovered clips. Behind another tab or the clip view nothing is on screen.
- A clip that went by blurred isn't new any more (`SeenLog.passed`), but is kept as shown no times: it says nothing about taste.
- Measured on clips of creators the check never saw, by RedGifs' tags, which are often wrong. "Judge clips" is there for figures by the owner's eyes;
  what it copies starts with "RedGrab judged 2" ("1" up to 13.129). A trial training on tags (2026-12) brought nothing: judged clips come first.
- Opening a blurred or hidden clip says nothing of the check. "Wrong" in the sheet of the thumbs-down does (`VmDislike.kt`: `callWrong`; `ui/WrongSheet.kt`), "Hide" there with what it was taken for ticked says it was right, and so does
  "Judge clips", which begins with what the lists had hidden or blurred (`Caught`, `Judgements.open`, `judgedCaught`): RedGifs' videos only, the newest 300, ticked with what for. All of it is collected (`Told`, in `judged.json`, in no backup)
  under Settings → Browsing → Dislikes → Corrections; "Copy" there and in "Judge clips" gives the same text: what each column means stands at `Judgements.text`. Those clips count in the figures only once they come by chance as well
  (`Judgements.byChance`): left out of a page before it is split, the ones by chance would all be clips the check has nothing against. They wait in `chance` like the others
  and are drawn once: counted at once, they would be too many, since what waits is dropped when the app is closed.
- Right, or skipped, in "Judge clips" takes only an earlier "wrong" back; a clip hidden for its creator, a tag or a filter stays hidden when its picture was called wrong. What was said under the thumbs-down since stays, unless something else is said.
- The kinds with a trained line don't learn on the phone (`Dislike.learns`): with 20 clips called wrong what is found fell from 84 % to 43 %, and 20 disliked ones only took more ordinary clips along (counted for the four main kinds only). Own words learn from what is disliked for
  them (74 % to 81 % with 20), never from what was wrong. Better lines come from the collected answers, trained outside the app.
- Black toys were taken for a black man: one more line (`ToyLine`, "toy" in `heads.json`, the last 512 numbers of `heads.bin`) clears "black man" and "interracial" when, on average over all pictures looked at, it sees a toy, each from a limit of its own. Counted
  on 145 clips tagged with one, blurred or hidden: with only Interracial on 37 % to 8 %, with only Black men on 45 % to 14 %, with the four main kinds on 48 % to 28 % (by Black men or Interracial 14 %, Black women 14 %, Men only 4 %; some by two).
  The 63 of them by creators no line has seen: 43 % to 13 %, 51 % to 16 %, 52 % to 37 %. What it costs in real ones: Interracial alone 77 % to 74 %, Black men alone 82 % to 80 % (a man on his own, 34 clips, 91 % to 82 %;
  with Men only on as well all of them are found). A stricter limit for Black men (-.2, as for Interracial) took 9 % of the toys and found 76 % (a man on his own 74 %).
- The kinds offered by name are `DislikeWords.MAIN`. Pegging, Women in charge and Cuckold came with 13.130: a picture shows them only now and then, so RedGifs' tags for them are offered beside them (`TAGS`), as hidden
  tags like any other. Other lines or limits (`assets/look/heads.*`) mean a higher `Judgements.LINES`, and a new kind a new round (`JudgeKind.since`): an older answer says nothing of it.
- The limits of 13.130, counted by RedGifs' tags with the four main kinds on, before and now: of 840 ordinary clips with a woman named and no tag of a kind, 20 % and 9 % are blurred or hidden; of all 1,605 without
  such a tag, 26 % and 14 %. Found of black men, black women, interracial and men only: 85, 74, 77, 87 % and 80, 70, 69, 79 %, most of them clips searched for by that kind. Of the 123 that came with the ordinary lists: 68 % and 55 %.
- "Wrong" is about the one description the check went by. It answers for the kinds its sheet offers; what else the clip was disliked for stays, and goes on hiding it.
  A kind ticked there that was never switched on becomes a rule that is off (made and switched at 0, so a backup that has it on wins), and has the clip once it is on, by whatever way (`takeDislikes`).
- An app update waits for a RedGifs session renewal and lets none begin until the app is replaced (`SessionRenewer.hold`, `letGo`): in the log of 2026-12 the site was signed out after 3 of 4 updates that came
  into a renewal, and after none of 7 others. By itself it isn't installed while the app or any other page of it, such as a sign-in, is open (`Updater.busy`, `AppLock.pages`).
- Battery figures (`BatteryUse.kt`) are the whole phone's, by activity. Work of a new kind is wrapped in `BatteryUse.during`.

## Clips that go to the cloud by themselves (regular build)

- In the mode "In my cloud only" (`Keep.Cloud`) the clips on RedGifs only go to the cloud 60 at a time (`CloudFill.kt` decides, `DownloadWorker.kt` runs them). They are a list
  of the app's own (`Prefs.downloadOwn`), never part of the owner's queue, which always goes first. What Settings says of them comes from the same decision (`CloudFill.holds`).
- A backup says which likes were never saved ("unsaved"); one made with 13.125 or earlier doesn't, so restored in that mode all its likes go to the cloud.
- Where a clip is, is said in one place (`LibraryState`: `inCloud`, `place`, `whereabouts`, `savedLines`). "In the cloud" is said only of what `lookAtCloud()` has compared; not known is null,
  and then nothing is claimed. "In cloud only" means no file on the phone. A clip and its edited copies count as one. `*CloudModeLookTest.whereTheSavedClipsAre` draws it (with `LOOKS=1`).
- Settings → Library → Space counts with `whereabouts`, and the list a number opens (`listOnly`, `visibleClips`) has as many clips: `SizesTest` compares them. A backup notes what it sent at its end; until then
  the numbers are the least it can be (`cloudCountsLate`: something was sent, `Prefs.cloudLate`, that isn't noted). `tiles` and `foldCopies` count: a copy whose original isn't among them is a clip of its own.
- "Sync" (`LibCloudSync.kt`, `VmCloudSync.kt`) compares by checksum and sends nothing; what differs is asked about (`SyncDialog`), nothing goes up by itself for ten minutes meanwhile. "Upload everything again" reads
  and offers every file once more (`SentAgain` remembers which, over a cut); a file the service holds already it takes without its bytes (state COMPLETED), and that isn't counted as sent. Tests: `CloudSyncTest`, against the stand-in cloud (`Stand`).
- A clip that is to stay on the phone only (`Stay`, `phoneOnly`) is never sent and never taken off the phone, nor are its edited copies; a copy keeps that when its clip is deleted.
- New likes go to the cloud by themselves in "In my cloud only", with `Prefs.cloudAdd` (on): `LibSync.kt` marks them, `CloudFill` takes them. Only videos; and only those that RedGifs lists
  above the first like already known (`SyncPlan.newLikes`): RedGifs has no "liked since", and after a list that was cut short or another account's, old likes would count as new.
- Each mode (`Keep`) shows only its own settings, and what is hidden keeps its value. In "Phone" no clip goes to the cloud by itself; a backup with files by hand still sends them. Clips that are in the cloud only can be downloaded in every mode.

## The RedGifs collection saved clips go into (regular build)

- Settings → Downloads → "Also add to RedGifs" (`AutoCollect.kt`, `VmAutoCollect.kt`, `ui/AutoCollectSettings.kt`). What is still to be added stands in the table `cloud_queue` with `what` 4 (saved since, first),
  6 ("Add the ones I have"), 5 and 7 (one of either that was refused: asked once more, then left out); "Stop" is about 6 and 7. Code for the cloud reads only `what` below 4. RedGifs takes one clip at a time: 1.5 seconds between two, 20 at a time
  under the sync's lock, and a sync that waits goes first. Every check stands right before the request, so "Stop", signing out or another choice end it at once.
- It is for the account it was chosen on (`Prefs.autoCollectOf`, a mark, not a name). A clip saved after the choice and put into another RedGifs collection isn't added, by "Add the ones I have" neither; one saved
  before is. What RedGifs answers for a clip that is in it already isn't known; 409 or "already" in the text counts as in.
- 404 or 410 is looked into: the collection first (gone: nothing more is asked), then the clip (gone: noted as with "Removed online"). An error of the site (5xx) while it still lists your collections is about the clip: a refusal, asked again six hours later. Five refusals in a row, a limit or a site that is down mean a pause that grows
  until it takes one again; refusals of older clips don't hold up what is saved now.
- `noteInCollection` moves a clip saved from online into RedGifs' own list (`raw`); its mark ("Discover") stays with it. What is changed here during a sync (`Library.touched`; a clip deleted for good) is taken over at its end, and that collection is stored with the count -1: the next one reads it.
- `LibraryState.sorted(c)` are the collections a clip was put into by hand: "Unsorted", sorting by collection and the export's folders go by it. Tests: `AutoCollectTest`; drawings: `*AutoCollectLookTest` (with `LOOKS=1`).

## A setting

New buttons and options follow the settings that are there (the owner's rule); `SettingsRulesTest` checks what can be read from the code.

- On or off: `SwitchRow` with an icon, a title of a few words and one short line that says what it covers or what "Off" does.
- One of two to four short values: a title and a segmented row. More or longer values: the title and a scrolling row of chips.
- An action or a state: a `ListItem` with an icon, one line and a text button at its end.
- It stands in the section of what it affects (`Section`, `SettingsGroup`); what applies only while something else is on is shown only then.
- The settings search finds it: a switch by its texts, everything else through `Find(…)` or the section's `find =`, title included.
- It takes effect at once, is kept in `Prefs`, and what is the owner's to choose is in `Backup.SETTINGS`.
- Buttons over a clip look like the ones beside them (`IconButton`, `PillButton`, `RoundButton`) and have a label for TalkBack.
- It has to hold in every theme, at the largest font and in the three forms of the first Settings page.

## Standing rules from the owner

- Questions to the owner are always asked through the question prompt (the dialog with choices), not in running text.
- Text in the app is short and functional: no background, no explanations.
- Sharing goes to WhatsApp and Subtrackt only, each addressed by its package (`WhatsAppShare.kt`, `SubtracktShare.kt`); the
  general share sheet never opens. Subtrackt gets a RedGifs video as its link and anything else as the file.
- Sign-ins happen inside the app, by the owner. Never type passwords or sign-in codes, never create accounts,
  never get round a CAPTCHA or bot check. A site that refuses is reported as blocked, not worked around.
- Tests against real sites print shapes and counts only: no titles, names, addresses, IDs or cookies.
- Commit messages, pull requests and code carry no model name.

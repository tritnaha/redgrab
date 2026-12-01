# Themes brief

A brief to hand to Codex. The owner wants **two new themes** that change the app's design and feel, not
only its colours: cleaner, sleeker, with a visual identity of its own, and easier to use. Codex is to
research, interview the owner, propose, and only then build.

## Before anything else

- Read `CLAUDE.md` at the root. It says which build is which. **This work is for the dev build**
  ("RedGrab test", branch `claude/nice-sagan-1655ln`), and goes into the regular app only when the owner says so.
- Use the **Impeccable** design skills for the design work (critique, audit, typography, colour, layout,
  polish), as the owner asked. If they are not installed, say so and ask before going on without them.
- Text in the app is short and functional: no background, no explanations. Sharing goes to WhatsApp only.
  Nothing in commits, pull requests or code names a model.

## What the app is

A personal Android app (Kotlin, Jetpack Compose, Material 3), used on a large phone (Galaxy S24 Ultra),
often inside Samsung's Secure Folder. It keeps a library of saved clips and browses several sites.
One user, a power user. Dark surroundings are the normal case.

Where the look lives today:

- `app/src/main/java/app/redgrab/ui/Theme.kt` and `ui/Themes.kt` (`AppThemes`): the existing themes are colour schemes
  (a Material 3 `ColorScheme` each), picked under Settings → Browsing → Appearance.
- `ui/Chrome.kt`: the top bars, the bottom navigation bar that slides away, the search field.
- `ui/ClipVisuals.kt`, `ui/LibraryScreen.kt`, `ui/DiscoverScreen.kt`: the grid, its tiles and badges.
- `ui/PlayerScreen.kt`: the clip view and its buttons. `ui/SettingsScreen.kt`: Settings (groups, quick rows, search).
- Screenshots of every main screen are made by `app/src/androidTest/java/app/redgrab/ScreenshotsTest.kt`.

## Step 1: research (cite what you use)

Current, real sources only; say when something is older than a year or could not be opened.

- Material 3 and Material 3 Expressive: colour roles, tonal surfaces, shape, motion, type scale.
- What makes a media-browsing app read as its own product: grids, overlays on thumbnails, players.
- Dark-theme legibility and contrast (WCAG 2.2 AA at least) for text on pictures and on tinted surfaces.
- What a "theme" can carry in Compose beyond colour: shapes, type, spacing, elevation, motion, icon style,
  the shape of tiles and bars. Note what each costs to build and to keep working.

## Step 2: interview the owner

Ask before designing. Keep each question concrete, offer two to four options with a recommendation, and
show small examples where words are not enough. At least:

- What "cleaner, sleeker, unique" means to them: which apps they like the look of, and which they do not.
- How far a theme may go: colours only, or also shapes, type, tile style, bar style, motion.
- The two directions: for example one calm and neutral, one with a strong identity. Let them name them.
- Light or dark, or both; true black for OLED or not.
- What must not change: the layout of the clip view's buttons, the grid's density, anything they rely on by habit.
- SFW mode and the app lock: both must stay at least as discreet as now in every theme.
- Whether the app's icon and name on the phone change with it. (The dev build is "RedGrab test".)

## Step 3: propose, then build

- Hand back a short proposal first: the two themes as tokens (colour roles, shapes, type, spacing, motion),
  with a before and after of the grid, the clip view and Settings. Wait for the owner's go-ahead.
- Build them as themes the existing picker offers, alongside the current ones. Nothing that exists is removed.
- Every screen in every theme: check contrast, touch targets of at least 48 dp, text that scales, and that
  badges on thumbnails stay readable over any picture.
- Follow `CLAUDE.md` for versions, the changelog and the build. Run
  `./gradlew testDebugUnitTest compileDebugAndroidTestKotlin` before each commit. Extend `ScreenshotsTest` so each
  theme has its own pictures. Say plainly what was compiled but not run on a device.

## What to hand back

1. The sources used, with what each was used for.
2. The interview: the questions and the owner's answers.
3. The proposal the owner agreed to.
4. What was built, what was run, and what was not.

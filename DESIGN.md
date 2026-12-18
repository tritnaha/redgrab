---
name: RedGrab
description: Four themes with a look and layout of their own, on one shared frame (dev build).
colors:
  # Shared by all four themes (set once in the dark scheme builder)
  shared-error: "#FF6B6B"
  shared-error-container: "#6B1616"
  shared-on-error-container: "#FFDAD6"
  shared-black: "#000000"
  shared-white: "#FFFFFF"
  # Spines
  spines-primary: "#DDD5BF"
  spines-on-primary: "#1A1D1E"
  spines-primary-container: "#3A372E"
  spines-on-primary-container: "#EFE8D6"
  spines-background: "#131617"
  spines-surface-low: "#171A1C"
  spines-surface: "#1B1F21"
  spines-surface-high: "#1E2325"
  spines-surface-variant: "#262C2E"
  spines-surface-highest: "#2B3134"
  spines-text: "#D6D8D2"
  spines-text-dim: "#8F9691"
  spines-outline: "#3A4244"
  spines-secondary: "#C3C7C1"
  spines-saved: "#4FAAA7"
  spines-warning: "#C9973B"
  spines-edited: "#9A86CC"
  spines-band-1: "#C9973B"
  spines-band-2: "#3F9C9A"
  spines-band-3: "#B5533F"
  spines-band-4: "#6E8F4E"
  spines-band-5: "#5C7FA8"
  spines-band-6: "#B07A8C"
  spines-band-7: "#BDAE82"
  spines-band-likes: "#7E6BB0"
  # Contact sheet
  contact-primary: "#C9722F"
  contact-on-primary: "#1A0F08"
  contact-primary-container: "#3A2114"
  contact-on-primary-container: "#F3D2B8"
  contact-background: "#110D0B"
  contact-surface-low: "#161110"
  contact-surface: "#1A1412"
  contact-surface-high: "#1D1612"
  contact-surface-variant: "#261D18"
  contact-surface-highest: "#2C221C"
  contact-text: "#D6CBC0"
  contact-text-dim: "#9A8B7F"
  contact-outline: "#43362D"
  contact-secondary: "#E0B98F"
  contact-saved: "#C9722F"
  contact-warning: "#D9A441"
  contact-edited: "#B79AD0"
  # House lights
  house-primary: "#B89B5E"
  house-on-primary: "#15121A"
  house-primary-container: "#3A3122"
  house-on-primary-container: "#EBDDBB"
  house-background: "#15121A"
  house-surface-low: "#19151F"
  house-surface: "#1D1823"
  house-surface-high: "#201A27"
  house-surface-variant: "#2A2332"
  house-surface-highest: "#302838"
  house-text: "#D9D3DE"
  house-text-dim: "#948B9C"
  house-outline: "#443B4D"
  house-secondary: "#D9C08A"
  house-saved: "#B89B5E"
  house-warning: "#D9A441"
  house-edited: "#9E8AD0"
  # Night atlas
  atlas-primary: "#D8C27C"
  atlas-on-primary: "#0A0F17"
  atlas-primary-container: "#343019"
  atlas-on-primary-container: "#EFE4B8"
  atlas-background: "#0A0F17"
  atlas-surface-low: "#0E141D"
  atlas-surface: "#121A26"
  atlas-surface-high: "#17212F"
  atlas-surface-variant: "#1F2B3B"
  atlas-surface-highest: "#263243"
  atlas-text: "#C8D0DB"
  atlas-text-dim: "#8491A2"
  atlas-outline: "#334256"
  atlas-secondary: "#9FB4CC"
  atlas-saved: "#D8C27C"
  atlas-warning: "#D9A441"
  atlas-edited: "#A99BD6"
typography:
  # Shared: Material 3's body style in the phone's own face; no theme changes it
  shared-body:
    fontFamily: "system default (FontFamily.Default)"
    fontSize: "14sp"
    fontWeight: 400
    lineHeight: "20sp"
    letterSpacing: "0.25sp"
  # Shared: the length drawn on a picture and the bottom bar's tab names override the label size
  shared-on-picture:
    fontSize: "10sp"
  shared-tab-name:
    fontSize: "10sp"
    lineHeight: "13sp"
  # Spines: Azeret Mono on labels at 0.88 of Material's size; titles stay the phone's
  spines-label-large:
    fontFamily: "Azeret Mono (res/font/azeret_mono_medium.ttf)"
    fontSize: "12.32sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0em"
  spines-label-medium:
    fontFamily: "Azeret Mono (res/font/azeret_mono_medium.ttf)"
    fontSize: "10.56sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0em"
  spines-label-small:
    fontFamily: "Azeret Mono (res/font/azeret_mono_medium.ttf)"
    fontSize: "9.68sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0em"
  # Contact sheet: Barlow Condensed on labels (Medium) and titles (SemiBold), 0.05em
  contact-title-medium:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_semibold.ttf)"
    fontSize: "16sp"
    fontWeight: 600
    lineHeight: "24sp"
    letterSpacing: "0.15sp"
  contact-label-large:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "14sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0.05em"
  contact-label-medium:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.05em"
  contact-label-small:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "11sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.05em"
  # House lights: the same two faces, 0.07em, and the name set at headline size
  house-headline-small:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_semibold.ttf)"
    fontSize: "24sp"
    fontWeight: 600
    lineHeight: "32sp"
    letterSpacing: "0sp"
  house-title-medium:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_semibold.ttf)"
    fontSize: "16sp"
    fontWeight: 600
    lineHeight: "24sp"
    letterSpacing: "0.15sp"
  house-label-large:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "14sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0.07em"
  house-label-medium:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.07em"
  house-label-small:
    fontFamily: "Barlow Condensed (res/font/barlow_condensed_medium.ttf)"
    fontSize: "11sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.07em"
  # Night atlas: the phone's own face, spaced 0.12em
  atlas-label-large:
    fontFamily: "system default (FontFamily.Default)"
    fontSize: "14sp"
    fontWeight: 500
    lineHeight: "20sp"
    letterSpacing: "0.12em"
  atlas-label-medium:
    fontFamily: "system default (FontFamily.Default)"
    fontSize: "12sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.12em"
  atlas-label-small:
    fontFamily: "system default (FontFamily.Default)"
    fontSize: "11sp"
    fontWeight: 500
    lineHeight: "16sp"
    letterSpacing: "0.12em"
rounded:
  shared-mark: "2dp"
  shared-shelf-band: "1dp"
  shared-wall-tile: "0dp"
  classic-tile: "8dp"
  classic-field: "20dp"
  classic-group: "12dp"
  spines-tile: "3dp"
  spines-chip: "3dp"
  spines-label: "2dp"
  spines-group: "6dp"
  contact-tile: "0dp"
  contact-chip: "2dp"
  contact-group: "0dp"
  house-tile: "6dp"
  house-chip: "6dp"
  house-group: "12dp"
  atlas-tile: "0dp"
  atlas-chip: "2dp"
  atlas-group: "0dp"
spacing:
  shared-nav-bar: "52dp"
  shared-search-field: "40dp"
  shared-touch-min: "40dp"
  shared-wall-gap: "2dp"
  classic-side: "6dp"
  classic-gap: "4dp"
  spines-side: "6dp"
  spines-gap: "4dp"
  spines-head-inset: "4dp"
  contact-side: "3dp"
  contact-gap: "3dp"
  contact-head-inset: "7dp"
  house-side: "8dp"
  house-gap: "6dp"
  house-head-inset: "4dp"
  atlas-side: "0dp"
  atlas-gap: "0dp"
  atlas-head-inset: "10dp"
components:
  # Spines
  spines-tape-label:
    backgroundColor: "{colors.spines-surface-high}"
    textColor: "{colors.spines-text}"
    typography: "{typography.spines-label-medium}"
    rounded: "{rounded.spines-label}"
    height: "30dp"
    padding: "0dp 8dp"
  spines-tape-label-on:
    backgroundColor: "{colors.spines-primary}"
    textColor: "{colors.spines-on-primary}"
    typography: "{typography.spines-label-medium}"
    rounded: "{rounded.spines-label}"
    height: "30dp"
  spines-tile:
    backgroundColor: "{colors.spines-surface-high}"
    rounded: "{rounded.spines-tile}"
  spines-tile-band:
    backgroundColor: "{colors.spines-primary}"
    width: "4dp"
  spines-copies-badge:
    backgroundColor: "{colors.spines-primary}"
    textColor: "{colors.spines-on-primary}"
    rounded: "{rounded.shared-mark}"
    padding: "1dp 5dp"
  spines-search-field:
    backgroundColor: "{colors.spines-surface-high}"
    textColor: "{colors.spines-text}"
    typography: "{typography.shared-body}"
    rounded: "{rounded.spines-chip}"
    height: "40dp"
  spines-dock:
    backgroundColor: "{colors.spines-surface-low}"
  spines-nav-bar:
    backgroundColor: "{colors.spines-surface-low}"
    textColor: "{colors.spines-text-dim}"
    height: "52dp"
  spines-nav-bar-selected:
    textColor: "{colors.spines-primary}"
  spines-group-head:
    backgroundColor: "{colors.spines-primary}"
    textColor: "{colors.spines-on-primary}"
    typography: "{typography.spines-label-medium}"
    rounded: "{rounded.spines-label}"
    padding: "3dp 8dp"
  spines-group-card:
    backgroundColor: "{colors.spines-surface}"
    rounded: "{rounded.spines-group}"
  spines-save-button:
    backgroundColor: "{colors.spines-primary}"
    textColor: "{colors.spines-on-primary}"
    rounded: "{rounded.spines-chip}"
    padding: "6dp 11dp"
  # Contact sheet
  contact-head-line:
    backgroundColor: "{colors.contact-background}"
    textColor: "{colors.contact-text}"
    typography: "{typography.contact-title-medium}"
    height: "42dp"
  contact-tile:
    backgroundColor: "{colors.contact-surface-high}"
    rounded: "{rounded.contact-tile}"
  contact-frame-strip:
    textColor: "{colors.contact-text-dim}"
    typography: "{typography.contact-label-small}"
    height: "22dp"
    padding: "0dp 2dp"
  contact-frame-strip-kept:
    textColor: "{colors.contact-text}"
  contact-search-field:
    backgroundColor: "{colors.contact-surface-high}"
    textColor: "{colors.contact-text}"
    typography: "{typography.shared-body}"
    rounded: "{rounded.contact-chip}"
    height: "40dp"
  contact-nav-bar:
    backgroundColor: "{colors.contact-surface-low}"
    textColor: "{colors.contact-text-dim}"
    height: "52dp"
  contact-nav-tab:
    textColor: "{colors.contact-text-dim}"
    width: "50dp"
  contact-nav-tab-selected:
    textColor: "{colors.contact-primary}"
  contact-group-head:
    textColor: "{colors.contact-primary}"
    typography: "{typography.contact-label-medium}"
  contact-save-button:
    backgroundColor: "{colors.contact-primary}"
    textColor: "{colors.contact-on-primary}"
    rounded: "{rounded.contact-chip}"
    padding: "6dp 11dp"
  # House lights
  house-head-bill:
    backgroundColor: "{colors.house-background}"
    textColor: "{colors.house-text}"
    typography: "{typography.house-headline-small}"
  house-head-bill-online:
    textColor: "{colors.house-primary}"
  house-tile:
    backgroundColor: "{colors.house-surface-high}"
    rounded: "{rounded.house-tile}"
  house-stub:
    backgroundColor: "{colors.house-surface-high}"
    textColor: "{colors.house-text-dim}"
    typography: "{typography.house-label-small}"
    height: "24dp"
    padding: "0dp 8dp"
  house-stub-kept:
    backgroundColor: "{colors.house-saved}"
    textColor: "{colors.house-on-primary}"
  house-search-field:
    backgroundColor: "{colors.house-surface-high}"
    textColor: "{colors.house-text}"
    typography: "{typography.shared-body}"
    rounded: "{rounded.house-chip}"
    height: "40dp"
  house-nav-bar:
    backgroundColor: "{colors.house-surface-low}"
    textColor: "{colors.house-text-dim}"
    height: "52dp"
  house-nav-bar-selected:
    textColor: "{colors.house-primary}"
  house-group-head:
    textColor: "{colors.house-text}"
    typography: "{typography.house-title-medium}"
  house-group-card:
    backgroundColor: "{colors.house-surface}"
    rounded: "{rounded.house-group}"
  house-save-button:
    backgroundColor: "{colors.house-primary}"
    textColor: "{colors.house-on-primary}"
    rounded: "{rounded.house-chip}"
    padding: "6dp 11dp"
  # Night atlas
  atlas-head-slim:
    backgroundColor: "{colors.atlas-background}"
    textColor: "{colors.atlas-text}"
    typography: "{typography.atlas-label-large}"
    height: "48dp"
  atlas-star-label:
    textColor: "{colors.atlas-text-dim}"
    typography: "{typography.atlas-label-small}"
    height: "38dp"
  atlas-star-label-on:
    textColor: "{colors.atlas-text}"
  atlas-tile:
    backgroundColor: "{colors.atlas-surface-high}"
    rounded: "{rounded.atlas-tile}"
  atlas-dot-ground:
    backgroundColor: "#00000073"
    size: "13dp"
  atlas-copies-badge:
    backgroundColor: "{colors.atlas-primary}"
    textColor: "{colors.atlas-on-primary}"
    rounded: "{rounded.shared-mark}"
    padding: "1dp 5dp"
  atlas-search-field:
    backgroundColor: "{colors.atlas-surface-high}"
    textColor: "{colors.atlas-text}"
    typography: "{typography.shared-body}"
    rounded: "{rounded.atlas-chip}"
    height: "40dp"
  atlas-nav-bar:
    backgroundColor: "{colors.atlas-surface-low}"
    textColor: "{colors.atlas-text-dim}"
    height: "52dp"
  atlas-nav-bar-selected:
    textColor: "{colors.atlas-primary}"
  atlas-group-head:
    textColor: "{colors.atlas-text-dim}"
    typography: "{typography.atlas-label-medium}"
  atlas-save-button:
    backgroundColor: "{colors.atlas-primary}"
    textColor: "{colors.atlas-on-primary}"
    rounded: "{rounded.atlas-chip}"
    padding: "6dp 11dp"
---

# Design System: RedGrab

## Overview

**Creative North Star: "Four identities on one frame"**

This file records the dev build's theme system as it is built. The app has sixteen selectable themes (`ui/Themes.kt`). Twelve of them change colours only and share the app's own look, called Classic here. Four have a look and a layout of their own: Spines, Contact sheet, House lights and Night atlas. All four are dark. This file documents those four and the frame they share.

The frame is the `Look` a theme carries beside its colour scheme: the mark it puts on a clip, a label face and a title face, letter spacing, a label scale, capitals, the corner, gap and side margin of the clip grid, an optional hairline, an optional list of band colours, the kind of head at the top of a list, and where the search sits. Each screen hands its parts to the theme (`HeadParts`), and the theme decides where they go. No theme leaves a part out.

Tokens are namespaced. `shared-` holds in every theme. `classic-` is the app's own look, kept by the twelve colour-only themes and used as the fallback for any `Look` value left unset. `spines-`, `contact-`, `house-` and `atlas-` belong to one theme each. Classic's colours differ per colour-only theme and are not listed here.

| | Spines | Contact sheet | House lights | Night atlas |
|---|---|---|---|---|
| Mark on a clip | Band | Ring (strip) | Stub (strip) | Dot |
| Head | Labels | Line | Bill | Slim |
| Search | Dock, above the tabs | In the bottom bar | Top, under the name | Top, behind an icon |
| Label face | Azeret Mono | Barlow Condensed | Barlow Condensed | the phone's |
| Tracking | 0 | 0.05em | 0.07em | 0.12em |
| Corner / gap / side | 3 / 4 / 6 dp | 0 / 3 / 3 dp | 6 / 6 / 8 dp | 0 / 0 / 0 dp, hairline |

**Key Characteristics:**
- One frame, four identities: every difference between themes is a value of `Look` or a colour.
- Dark only in the four; each has one accent, used for the tab on show, the label on show and the main button.
- A clip's state is said by the theme's one mark, not by a set of icons.
- Labels on clips, in heads and in the bottom bar are capitals; body text is the phone's own face.
- Flat: no shadows; bars, groups and fields are told apart by tone and hairlines.
- Search and chips move to the bottom in two themes (Spines, Contact sheet).

## Colors

Each theme is a dark Material 3 scheme built from fourteen colours, plus four state colours of its own: accent, saved, warning, edited. In all four themes the accent equals the scheme's primary.

### Primary
- **Spines, label stock** (`spines-primary`, #DDD5BF): the label on show, group headings, the Save button, the tab on show. Ink on it is `spines-on-primary`.
- **Contact sheet, oxide amber** (`contact-primary`, #C9722F): the tab on show and its rule, group headings, the Save button, the pencil ring.
- **House lights, dull brass** (`house-primary`, #B89B5E): the tab on show, the Save button, the kept stub, the name of the list while online.
- **Night atlas, star yellow** (`atlas-primary`, #D8C27C): the tab on show, the label on show and its underline, the figures of collections, the dot.

### Secondary
- **Saved** (`*-saved`): what is on the phone. Spines has a colour of its own for it (`spines-saved`, #4FAAA7). In Contact sheet, House lights and Night atlas it has the same value as the primary.
- **Warning** (`*-warning`): #C9973B in Spines, #D9A441 in the other three.
- **Edited** (`*-edited`): edited copies and their chips in the clip view. A violet in each theme.
- **Scheme secondary** (`*-secondary`): Material's secondary and tertiary roles both take this one colour.

### Tertiary
- **Spines bands** (`spines-band-1` to `spines-band-7`): given to collections in their listed order, repeating after the seventh.
- **Spines likes band** (`spines-band-likes`): kept for likes; no collection takes it.

### Neutral
Per theme, darkest to lightest:
- **Background** (`*-background`): the page, the list, the head. Also Material's surface and lowest container.
- **Surface low** (`*-surface-low`): the bottom bar and the dock.
- **Surface** (`*-surface`): group cards.
- **Surface high** (`*-surface-high`): the ground behind a picture, the search field, a label not on show (Spines), a stub not kept (House lights).
- **Surface variant** (`*-surface-variant`): Material's surface variant, outline variant and secondary container; the rule under a head and above the dock.
- **Surface highest** (`*-surface-highest`): Material's highest container and bright surface.
- **Text** (`*-text`) and **dim text** (`*-text-dim`): names and counts; dim text also tints tabs not on show.
- **Outline** (`*-outline`): Night atlas's hairline around tiles and groups; the rule after a group heading in Contact sheet and Night atlas.
- **Shared**: `shared-error` for the badge on a tab; `shared-black` and `shared-white` for what sits on a picture or in the clip view, which is always on black.

### Named Rules
**The One Accent Rule.** A theme has one accent and it equals its primary. The tab on show, the label on show and the main button take it; nothing else introduces a second accent.

**The Online Line Rule.** Besides the switch, the online side is shown by one thing: the rule under the head takes the primary at 70% alpha (Contact sheet, Night atlas), or the name takes the primary (House lights).

## Typography

**Display Font:** Barlow Condensed SemiBold in Contact sheet and House lights (titles); the phone's own face in Spines and Night atlas.
**Body Font:** the phone's own face in every theme (Material 3's body styles, unchanged).
**Label/Mono Font:** Azeret Mono Medium (Spines); Barlow Condensed Medium (Contact sheet, House lights); the phone's own face, spaced (Night atlas).

**Character:** A theme changes labels and titles only. A label face, a tracking value and capitals carry the identity; text that is read (search, settings rows) stays plain.

### Hierarchy
- **Headline** (`house-headline-small`): the name of the list in House lights' Bill head. No other theme uses a headline in a head.
- **Title** (`contact-title-medium`, `house-title-medium`): the name in Contact sheet's Line head; group headings in House lights.
- **Body** (`shared-body`): the search field and its hint, in every theme.
- **Label large** (`*-label-large`): the name in Night atlas's Slim head; the tab name beside the bottom bar's icons in Contact sheet when no search is there; the frame number in the clip view.
- **Label medium** (`*-label-medium`): Spines' tape labels and group headings; the line beside the name in Contact sheet; group headings in Contact sheet and Night atlas.
- **Label small** (`*-label-small`): counts, the strip under a picture, star labels, the line under the name. On a picture and in the bottom bar it is set at 10sp (`shared-on-picture`, `shared-tab-name`).

All label styles are weight 500 once a theme sets a label face or tracking. Spines sets labels at 0.88 of Material's size because its face is wide.

### Named Rules
**The Capitals Rule.** Capitals come from `Look.text()`, never from the string. Labels on clips, in heads, in group headings and in the bottom bar pass through it; the screen's own chips and all body text do not. The plain string stays as the content description.

**The Two Faces Rule.** A theme sets at most a label face and a title face. Body text is never restyled.

## Layout

One hand, large phone, portrait. A list of clips is a grid with a head above and the bottom bar below.

- **Grid.** Side margin, gap and corner come from the theme (`*-side`, `*-gap`, `*-tile`); unset values fall back to Classic (6dp, 4dp, 8dp). The rows above the tiles are inset by 10dp minus the side margin, at least 4dp (`*-head-inset`). In the even grid every tile takes the height that goes with the narrowest column's width.
- **Wall.** The second layout is the same in every theme: no side margin, 2dp gap, square corners, and everything a theme says sits on the picture.
- **Head.** Labels (Spines): one 48dp row of tape labels, 5dp apart, scrolling sideways, the name first. Line (Contact sheet): one 42dp row with the name and what is shown, then a rule. Bill (House lights): the name at headline size with a line under it, then the search, then the chips. Slim (Night atlas): a 48dp row with the name and a search icon, a 0.5dp rule, then a 38dp row of star labels 14dp apart, then another 0.5dp rule.
- **Search.** Top (House lights, Night atlas), Dock (Spines: a row of its own above the tabs), Tabs (Contact sheet: in the bottom bar, the tabs as three 50dp icons at its end). Where the search is below, the screen's chips sit in the dock above it and suggestions open right above the search.
- **Bottom bar.** 52dp plus the gesture area (`shared-nav-bar`). Icon over name, spread evenly, except in Contact sheet.
- **Touch.** Rows of chips and the head's buttons use 40dp targets (`shared-touch-min`), not Material's 48dp.
- **Scroll.** The head slides away one for one with the list and returns on any scroll up; the bottom bar and dock follow it. Both stay put while selecting or searching, and when the list is too short to scroll.
- **Fade.** A row of labels that runs under what stands after it fades out over its last 16dp.

## Elevation & Depth

Flat. None of these pieces draws a shadow. Depth is tonal: the page on `*-background`, the bottom bar and dock one step up (`*-surface-low`), group cards on `*-surface`, fields and tile grounds on `*-surface-high`. Hairlines do the rest: 1dp rules under the Line head and above the dock, 0.5dp rules in Night atlas.

Two gradients exist and both are for legibility: a 30dp fade to black at 65% under the length on a picture (Spines, Night atlas), and the 16dp fade at the end of a scrolling row of labels.

### Named Rules
**The Flat Rule.** Tone and hairlines separate surfaces. No shadow is used to lift a bar, a card or a tile.

## Shapes

One corner value per theme sets the family. The tile takes it as given (`*-tile`). Small pieces in the clip view and the search field take it with a floor of 2dp (`*-chip`). Group cards take twice it (`*-group`). What Material draws follows through the theme's shapes: chips, menus and text fields take the small corner, cards twice the corner, dialogs and sheets three times it. So Spines is slightly eased (3dp, groups 6dp), Contact sheet and Night atlas are square (0dp, small pieces 2dp), House lights is soft (6dp, groups 12dp). Classic keeps pills for small pieces, a 20dp search field and 12dp groups.

Small marks are near-square everywhere: 2dp on a tape label, a copies badge and a stub in the clip view (`shared-mark`); 1dp on a collection's band in a row (`shared-shelf-band`).

Recurring forms, one per theme: the vertical band (Spines), the open pencil ring (Contact sheet), the perforation with a notch at each end (House lights), the dot and the dot-and-line figure (Night atlas).

Lines: Night atlas draws a 0.5dp line in `atlas-outline` around each tile and each group in place of a gap or a card.

## Components

### Clip tile and its mark
The mark says what a clip is: saved, liked, in a collection, has edited copies.
- **Band (Spines).** On the picture: a 4dp band down the left edge when the clip is saved, in its collection's colour, else `spines-primary`. Bottom left: the length in white at 10sp over the fade, inset 9dp to clear the band. Bottom right: the number of edited copies on label stock (`spines-copies-badge`).
- **Ring (Contact sheet).** The picture is left untouched. Under it a 22dp strip: the frame number; a ring around it when saved, drawn as a 338-degree arc turned 6 degrees, 1.5dp, round ends, in `contact-saved`; a 13dp tick when liked; scissors and a count for copies; the length at the right. Text is `contact-text` when saved, else `contact-text-dim`.
- **Stub (House lights).** The picture is left untouched. Under it a 24dp stub with a dashed line (4dp on, 3dp off, 1.5dp) and a 4dp notch at each end in the page colour. Kept: `house-stub-kept` with the word KEPT. Not kept: `house-stub`. A 10dp heart when liked, scissors and a count for copies, the length at the right.
- **Dot (Night atlas).** On the picture, top right, 5dp in: a 13dp disc of black at 45% holding the star in `atlas-saved`. Saved: a filled 8dp dot. Liked only: a 10dp ring, 1.5dp. Both: a 5dp dot in the ring. Length and copies badge as in Spines, inset 6dp. Each tile has the 0.5dp hairline.
- **On the wall.** Strip themes have no strip there: one 8dp dot in the saved colour with a 1dp black edge at 50%, top right. Band and Dot keep their mark and drop the length and badge.

### Heads
- **Tape label (Spines).** 30dp high, 2dp corner. On show: `spines-tape-label-on`. Otherwise `spines-tape-label`. A 5dp band at its left edge when it stands for a collection, the count after the name at 60% alpha, a drop-down arrow on the name.
- **Line (Contact sheet).** Name in `contact-title-medium` with a 20dp arrow, then what is shown in dim label text, then the screen's actions.
- **Bill (House lights).** Name in `house-headline-small` with a 24dp arrow; a line in label small under it. The whole block is one tap target with a 6dp corner.
- **Star label (Night atlas).** An 18dp figure of three to five dots joined by a line, the same every time for the same name, then the name in label small and its count. On show: text in `atlas-text`, figure in `atlas-primary`, a 1.5dp underline. Otherwise all in `atlas-text-dim`.

### Search field
40dp high, on `*-surface-high`, corner `*-chip`, body text, hint in dim text, cursor in the primary. A 20dp search icon leads it where it is always shown. A clear button appears while there is text; a close button where the field opened from an icon. In the bottom bar the hint loses its bracketed part and its ellipsis.

### Bottom bar
On `*-surface-low`, 52dp.
- **Spines, House lights, Night atlas.** Three tabs spread evenly: a 22dp icon over the name in label small at 10sp, in capitals. On show: the primary. Otherwise dim text. A 7dp dot in `shared-error` as a badge.
- **Contact sheet.** The search fills the bar from the left; the tabs are 23dp icons in 50dp cells at the right. On show: the primary, with an 18dp by 2dp rule under the icon, 7dp from the bottom. With no search to show, the tab's name stands at the left in label large.

### Dock
In themes with the search below (Spines, Contact sheet): a strip on `*-surface-low` above the bottom bar, with a rule along its top, holding the screen's chips and, in Spines, the search field. It is not drawn when it would be empty.

### Groups (Settings, sheets)
- **Heading.** Spines: label stock, as a tape label (`spines-group-head`). Contact sheet: a caption in the primary with a 0.5dp rule running on from it. House lights: a line in title medium. Night atlas: a caption in dim text with the same rule.
- **Rows.** Spines and House lights: a card on `*-surface` with corner `*-group`. Contact sheet: plain rows, no card. Night atlas: a 0.5dp line around the rows, no fill.

### Collections
Wherever a collection is named, Spines puts its band before the name (5dp wide, 22dp high) and Night atlas its figure in the primary. Contact sheet and House lights have no sign for a collection.

### Clip view
Always on black.
- **The clip's mark beside its name.** Spines: a 4dp by 20dp band before the name, at 40% alpha while the clip is not on the phone. Contact sheet: the frame number in label large with its ring and tick. House lights: a 22dp stub with a torn left edge, brass with KEPT when saved, white at 15% with a heart when only liked. Night atlas: the star at 1.6 times its size on a tile.
- **Save button.** Corner `*-chip`, 6dp by 11dp padding. Before saving: the accent with the theme's dark ink (`*-save-button`). Saving or saved: white at 15% with white ink; a ring fills while saving, a tick in the saved colour when done.
- **Other buttons.** White at 15%, white ink, the same corner. House lights adds a dashed line 33dp from the left edge, so the icon sits on the short end of a stub.
- **Chips.** Corner `*-chip`. A collection's chip in Spines takes its band colour at 55% alpha.

### Editor crop frame
- **Contact sheet.** Frame 2dp in `contact-saved`, guides 1dp at 45% alpha, corner handles 4dp with round ends.
- **Night atlas.** Frame 0.75dp in `atlas-saved`, guides 0.5dp in white at 45%, handles 2dp.
- **Spines, House lights, Classic.** Frame 1.5dp in white, guides 1dp at 35%, handles 4dp.

## Do's and Don'ts

### Do:
- **Do** express a theme's difference as a value of `Look` or a colour, and give every unset value Classic's fallback.
- **Do** say a clip's state with the theme's one mark: Band, Ring, Stub or Dot.
- **Do** leave the picture untouched in a theme whose mark is a strip (Contact sheet, House lights); the strip carries the state, the copies and the length.
- **Do** pass labels through `Look.text()` and keep the plain string as the content description.
- **Do** take corners from the theme: the tile as given, small pieces with a 2dp floor, groups at twice the value.
- **Do** place every part of `HeadParts` somewhere in every theme: head, dock or bottom bar.
- **Do** keep the wall the same in every theme: no margin, 2dp gap, square corners.
- **Do** put what belongs to the search (chips, suggestions) at the bottom with it when the theme's search is below.

### Don't:
- **Don't** put anything on a clip's picture but the theme's mark, the length and the copies badge; the classic icons are drawn only in the Classic look.
- **Don't** add a second accent to a theme.
- **Don't** restyle body text; a theme sets a label face and a title face only.
- **Don't** add shadows to bars, cards or tiles.
- **Don't** give Contact sheet rows a card, or Night atlas a filled card; they use plain rows and a 0.5dp line.
- **Don't** let a theme drop a part a screen hands it.
- **Don't** write capitals into a string.

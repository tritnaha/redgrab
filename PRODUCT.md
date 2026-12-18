# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

One person: the owner, on their own phones. Nobody else is designed for; the repository being public changes nothing about that.

How it is used, as the owner confirmed:

- Where someone could glance at the screen. Discretion is part of normal use, not an edge case.
- Mostly in the dark.
- Mostly in one hand, on a large phone.

## Product Purpose

Browse short clips on several sites, keep the ones worth keeping on the phone, and send one on WhatsApp.

Browsing and the saved library are one activity, not two. Sharing is as much a reason to open the app as finding and keeping are. The app succeeds when finding, keeping and sending each take few steps and none of them needs another app.

## Operating Context

- Saved clips are files on the phone, kept inside the app unless a folder is chosen. The library works without a connection.
- The sites are RedGifs, Reddit, sex.com, FikFap, EroMe and 4chan. The owner signs in to them inside the app; RedGifs likes and collections sync into the library.
- SFW mode, the app lock and the block on screen capture while locked are ordinary paths through the app.
- A clip can be trimmed, cropped and given a look in the app's editor; edited copies belong to the clip they were made from.
- Sharing goes to WhatsApp only.
- There are two builds: the app, and a dev build ("RedGrab test") that installs beside it. New looks and layouts are tried in the dev build first.

## Capabilities and Constraints

- Android 16 and later. Kotlin, Jetpack Compose, Material 3. A theme picker exists already (`ui/Theme.kt`, `ui/Themes.kt`).
- Text in the app is short and functional: no background, no explanations.
- The content is adult. Nothing made for design, tests or screenshots shows real site content; the tests' drawn sample pictures stand in for clips.
- Undecided: whether the dev build's single Clips view (saved and online together, with an Online switch) replaces the app's separate Saved and Online tabs.

## Brand Commitments

- The name is RedGrab; the dev build is "RedGrab test".
- Voice: short and functional, as above.
- Nothing else is binding. The current colours and themes are what exists, not a commitment.

## Evidence on Hand

- The app's screens as the on-device tests draw them, with a sample library of drawn skies and hills: branches `ci-screenshots` (app) and `ci-screenshots-dev` (dev build).
- `docs/THEMES_BRIEF.md`: the owner's brief for two new themes.
- There is no logo beyond the launcher icon, no marketing material and no user research. None is to be invented.

## Product Principles

1. One user. Fit their habits; don't generalise for an audience that isn't there.
2. Discreet at a glance. Nothing on screen should give the content away to someone looking over a shoulder, and the ways to hide it are always close.
3. Thumb first. What is used most sits where one hand reaches it on a large phone.
4. Dark is the normal state, not a mode.
5. Find, keep, send. Each takes as few steps as it can, and browsing and the library never feel like two apps.

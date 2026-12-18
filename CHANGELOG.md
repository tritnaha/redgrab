# Changelog

Every version of RedGrab, newest first. The app shows the part that is new to you the first
time it opens after an update, and the whole list under Settings → About → What's new.

Each version has the sections it needs out of Added, Changed and Fixed, one line per change,
and a link to the code that made it.

## 13.110 (build 123) · 2026-12-15

### Added
- Make smaller remembers what it read, and lists the clips it would convert, with picks (13.109, below).

## 13.109 (build 122) · 2026-12-15

### Added
- Make smaller: under the levels, the clips it would convert, by what each frees or by size. Untick any, or pick the top 10, 25 or 50.

### Changed
- Make smaller remembers what it read of each file. The next time, it reads only new files and files that changed.

[Details](https://github.com/tritnaha/redgrab/commit/52771a4)

## 13.108 (build 121) · 2026-12-14

### Changed
- RedGifs renewal in the background: its page is drawn where nobody sees it, and the log says what it asked for (13.107, below).

[Details](https://github.com/tritnaha/redgrab/commit/cfacb58)

## 13.107 (build 120) · 2026-12-14

### Changed
- RedGifs sign-in, renewed in the background: its page is now drawn where nobody sees it, as the sign-in screen's page is drawn.
- Not known yet: whether that ends the cases where only the sign-in screen could renew. The next expiry will show.
- Activity log: after a renewal, what the hidden page and the sign-in screen asked of RedGifs, in shapes and counts only.

[Details](https://github.com/tritnaha/redgrab/commit/3ad3686)

## 13.106 (build 119) · 2026-12-14

### Fixed
- RedGifs sign-in: your name from the session, the form sent for you, 30 seconds before the form (13.105, below).

[Details](https://github.com/tritnaha/redgrab/commit/bef29e5)

## 13.105 (build 118) · 2026-12-14

### Fixed
- RedGifs sign-in: your name is in the log-in form even if you never typed it there. It is taken from your session.
- RedGifs sign-in: with your name filled in, the app sends the form. A browser RedGifs still knows is signed in without a touch.
- RedGifs sign-in: the log-in form comes after 30 seconds instead of 15. Renewing by itself took the site up to 15.

### Changed
- The code RedGifs emails, and any check it puts up, stay yours. The activity log says whether the form was sent or left to you.

[Details](https://github.com/tritnaha/redgrab/commit/5f0b543)

## 13.104 (build 117) · 2026-12-14

### Added
- The quick blurred copy as a trial in Settings, and how long each copy for sharing took in the log (13.103, below).

[Details](https://github.com/tritnaha/redgrab/commit/9b8803f)

## 13.103 (build 116) · 2026-12-14

### Added
- Settings → Privacy → "Quick blurred copies (trial)": the blur goes in front of the clip, which is copied instead of encoded again.
- With it on, a blurred copy is 0.2 s longer and keeps the clip's own first moments. A clip it can't do is made the old way.

### Changed
- The activity log says how long each copy for sharing took, with the clip's size and length, and which way it was made.

[Details](https://github.com/tritnaha/redgrab/commit/d149335)

## 13.102 (build 115) · 2026-12-13

### Fixed
- Blurred shares and preview copies beside moving previews, the RedGifs sign-in renewal and renamed niches (13.101, below).

[Details](https://github.com/tritnaha/redgrab/commit/a6a4175)

## 13.101 (build 114) · 2026-12-13

### Fixed
- Sharing with "Blur preview" failed with "Couldn't blur the clip" while moving previews played: they now stop for the conversion.
- A conversion takes the phone's other decoder when the first can't be started, as happened beside a screenful of previews.
- A preview copy the phone refuses beside playing previews is made once more with them stopped, if its clip is on screen.
- After 6 failed preview copies in a row none are made for 5 minutes, instead of none until the app restarts.
- RedGifs sign-in is renewed one minute before it runs out instead of fifteen: the site had no new one earlier than that.
- A renewed RedGifs sign-in is written to the phone before the hidden page is closed or the app is replaced by an update.
- A niche RedGifs has renamed opens, and can be followed, under its new name.

### Changed
- Cutting, making clips smaller and the format trial also stop the moving previews while they run.
- The activity log says what the phone answered when a conversion fails, and how many previews were playing.
- After a failed sign-in renewal the site is not loaded again for 2 minutes, 15 when the site itself was signed out.

[Details](https://github.com/tritnaha/redgrab/commit/a0fe761)

## 13.100 (build 113) · 2026-12-13

### Added
- "Remember this choice" for saves, with its setting, is in this build too (13.99, below).

### Fixed
- Following a creator reaches the RedGifs account again (13.99, below).

[Details](https://github.com/tritnaha/redgrab/commit/80e8593)

## 13.99 (build 112) · 2026-12-13

### Added
- "Remember this choice" on the question that asks where a RedGifs video is saved: ticked, it is not asked again.
- Settings → Library → Downloads → "Save RedGifs videos to": Ask every time, Phone or Online only. It shows and changes the same choice.
- Holding Save still asks, with the tick showing what is remembered; answering without the tick asks every time again.

### Fixed
- Following a creator reaches the RedGifs account again: the site answered 400 "error parsing json" and only the app kept it.

[Details](https://github.com/tritnaha/redgrab/commit/d4fae81)

## 13.98 (build 111) · 2026-12-13

### Added
- "Make smaller…" with its three levels, and videos written without 400 KB of empty room, are in this build too (13.97, below).

[Details](https://github.com/tritnaha/redgrab/commit/883daa4)

## 13.97 (build 110) · 2026-12-13

### Added
- "Make smaller…" for the clips you select, and "Make clips smaller" in Settings → Library → Space for all saved videos.
- Three levels, Light, Medium and Strong: each says what the clips take now, about what they would take and what that frees.
- The video is made again in H.265 with its picture size and sound unchanged.
- A clip that would not get at least 20% smaller is left alone, and so is one that was made smaller before.
- Each result plays against its original and replaces it only after Yes; No keeps the original, Cancel ends the run.
- "For all selected" answers for the rest; a clip that is only on this phone is still asked about by itself.
- A result whose picture came out wrong, or in another size or format, never replaces its original.

### Changed
- Videos the app writes (edits, preview copies, files for WhatsApp) no longer begin with 400 KB of empty room.

[Details](https://github.com/tritnaha/redgrab/commit/99e1835)

## 13.96 (build 109) · 2026-12-13

### Added
- Following a niche from its list's top bar and from the niches in the clip view is in this build too (13.95, below).

[Details](https://github.com/tritnaha/redgrab/commit/e5b5e52)

## 13.95 (build 108) · 2026-12-13

### Added
- A niche's list has a button in its top bar to follow or unfollow the niche, and the bar says "Following" when you do.
- In the clip view every RedGifs niche has "Follow" or "Following" on it: a tap follows or unfollows the niche on RedGifs.
- The clip view names the niche of the list the clip was opened from, first among its niches.

### Changed
- The row at the head of a niche's list names the niche.
- Following a niche from an open clip leaves "Following" where it was; its next pages take the niche in.

[Details](https://github.com/tritnaha/redgrab/commit/2e6c72c)

## 13.94 (build 107) · 2026-12-13

### Added
- Saving a RedGifs video to the phone or online only, "Remove from phone, keep online" and the online cache are in this build too (13.93, below).

[Details](https://github.com/tritnaha/redgrab/commit/b57cb59)

## 13.93 (build 106) · 2026-12-13

### Added
- Saving a RedGifs video asks "Phone" or "Online only". Online only puts it in a RedGifs collection you pick, with no file on the phone.
- Clips kept online only are among your saved clips with a cloud on them and play from RedGifs; their Save button puts them on the phone.
- "Remove from phone, keep online" for the clips you select, and "Free up" in Settings for all that are on RedGifs too.
- A file leaves the phone only after RedGifs has said it still has the clip; a clip it no longer has keeps its file.
- A clip kept online only that RedGifs removes keeps the copy that was played, as its saved file, if all of it was played.
- Settings → Library → Space has "Online cache": how much played video is kept for the next time, 300 MB to 5 GB, and "Clear".

### Changed
- With clips kept online only, the "On phone" chip reads "Kept", and Filters has "On phone" and "Online only".
- A RedGifs clip that was played is found in the cache by the clip, not by its address, so it plays again without loading.
- The cache for played video starts at 1 GB (was 300 MB).

[Details](https://github.com/tritnaha/redgrab/commit/f489a14)

## 13.92 (build 105) · 2026-12-12

### Added
- Sending clips to Subtrackt, as a RedGifs link or as the file, is in this build too (13.91, below).

[Details](https://github.com/tritnaha/redgrab/commit/a5a20cb)

## 13.91 (build 104) · 2026-12-12

### Added
- Clips can be sent to Subtrackt: a RedGifs video goes as its link, anything else as the file as it is.
- The send question offers "Subtrackt" beside WhatsApp once the Subtrackt on the phone takes what would go.

[Details](https://github.com/tritnaha/redgrab/commit/5ddac79)

## 13.90 (build 103) · 2026-12-12

### Added
- Several clips to WhatsApp at once, each with its own sound and blur marks and "Edit", are in this build too (13.89, below).

### Changed
- Every send to WhatsApp starts muted and blurred in this build too (13.89, below).

[Details](https://github.com/tritnaha/redgrab/commit/6494ef9)

## 13.89 (build 102) · 2026-12-12

### Added
- Sending to WhatsApp lists the clips that go. Each has its own marks for sound and blur, to set it apart from the rest.
- "Edit" on a clip there opens the editor on it for that send only: what it makes goes in the clip's place, nothing is saved.
- "Mute" is beside "Blur preview": a clip goes without its sound track, and is checked to have none before anything is sent.
- The clips picked on the Online tab can be sent to WhatsApp: the send icon is beside "Save".
- Several clips being made ready say how far it is, with "Cancel".

### Changed
- Every send starts muted and blurred. The switches are for that send and are no longer kept from the last one.

[Details](https://github.com/tritnaha/redgrab/commit/81aac49)

## 13.88 (build 101) · 2026-12-12

### Added
- Follow, "Creators", the last searches and the search history setting are in this build too (13.87, below).

### Changed
- The clock on queued clips, the download queue fixes and the WhatsApp blur are in this build too (13.87, below).

[Details](https://github.com/tritnaha/redgrab/commit/96e1da2)

## 13.87 (build 100) · 2026-12-12

### Added
- "Follow" is on a profile's list on every site that has profiles. On RedGifs your account is asked to follow too.
- "Creators" on the Online tab lists the profiles you follow, with how many clips are new since you last looked.
- The search box, with nothing typed, lists your last searches: a tap opens one again, the cross removes it.
- Settings → Privacy has "Keep search history" (Off, 1 day, 7 days, 30 days, Always) and "Clear".
- A clip that waits in the download queue has a clock on its tile online and says "Queued" on its Save button; a tap says why.

### Changed
- "Blur preview" for WhatsApp opens the clip on its own first picture, blurred as in SFW mode, instead of grey grain.
- Several clips saved at once without Wi-Fi say "Queued. Waiting for Wi-Fi." instead of "Saving".

### Fixed
- A clip waiting in the queue showed "Save" again after the app was left. It stays "Queued" until it is on the phone.
- A clip asked for twice was counted twice in "Saved N clips"; it is in the queue once now.
- A save asked for as the app is left, or in the instant a download run begins, is no longer lost.

[Details](https://github.com/tritnaha/redgrab/commit/b06b9d8)

## 13.86 (build 99) · 2026-12-12

### Changed
- A full phone pauses the downloads and "Still online?" is called "Removed online" in this build too (13.85, below).

[Details](https://github.com/tritnaha/redgrab/commit/103806a)

## 13.85 (build 98) · 2026-12-12

### Changed
- A full phone pauses the downloads: the clips stay queued, and "Resume" carries on once there is room. Before, each one failed.
- "Still online?" under Settings → Library → Space is called "Removed online". The filter has the same name, with "Not removed".

[Details](https://github.com/tritnaha/redgrab/commit/b4f8f94)

## 13.84 (build 97) · 2026-12-12

### Added
- Library size, the file-size filter and order, "Still online?" and "Compare formats" are in this build too (13.83, below).

[Details](https://github.com/tritnaha/redgrab/commit/eabdd6c)

## 13.83 (build 96) · 2026-12-12

### Added
- What the library takes on the phone is said above the Saved list and under Settings → Library → Space; a clip's size is in its details.
- Filters has "File size" (10, 25, 50, 100 MB and more), and the order can be "Largest file" or "Smallest file".
- "Still online?", also there, asks each saved clip's site whether it still has the clip. It can be stopped and carried on.
- A clip its site has deleted says "Only on this phone" in its details; Filters has "Online" to list those, the rest, or the unchecked.
- "Compare formats", also there, tries every video format the phone can make on your 3 largest videos.
- It measures size, time and how close the picture stays, and replaces nothing. "Copy" takes the results as text.

[Details](https://github.com/tritnaha/redgrab/commit/6604646)

## 13.82 (build 95) · 2026-12-09

### Changed
- The security fixes, the no-sound mark and always HD are in this build too (13.81, below).
- The published file is built in a step of its own, away from the emulator tests; a twin of it is started there instead.

[Details](https://github.com/tritnaha/redgrab/commit/380f7d8)

## 13.81 (build 94) · 2026-12-09

### Added
- A crossed-out speaker beside the length marks saved clips that have no sound, in every theme.
- With SFW mode on, sharing, "Export all", "Use a visible folder" and showing clips in Gallery ask for the phone's unlock first.
- So do the Activity log and "Report a problem", which name what was opened. SFW mode coming on closes the log.

### Changed
- Clips play and are sent in HD, in SD only where a clip has no HD.
- Signing out of Reddit also withdraws the sign-in at Reddit itself.
- Signing out of Reddit or sex.com clears what that site left in the app's browser. RedGifs' sign-in is not touched by it.
- "Clear storage" in Android's settings asks for the phone's unlock when the app lock or SFW mode is on.
- A copied report or log no longer names what you opened: feeds, collections, searches, niches and folders are left out.

### Fixed
- RedGifs sign-in is only taken from the site's own page, and a renewed session for another account is not kept.
- An answer from a site that can't be read is logged by its size, not in full.

[Details](https://github.com/tritnaha/redgrab/commit/04adffa)

## 13.80 (build 93) · 2026-12-08

### Added
- Statistics is in this build too (13.79, below): in the Clips tab's menu (⋮), with Online on or off.

[Details](https://github.com/tritnaha/redgrab/commit/d4b279b)

## 13.79 (build 92) · 2026-12-08

### Added
- Statistics, in the Saved tab's menu (⋮): the clips you viewed most and shared most, and a history of what you opened and sent.
- Viewed and Shared are for the last 7 days, the last 30 days or all of it; a tap on a clip opens it.
- Views were already counted since 13.63 and show under All from the start; shares and the history count from this version on.
- Kept on this phone for a year. Settings → Privacy → Seen clips and statistics → Forget clears it.
- Nothing is counted in SFW mode, and Statistics isn't offered there.

[Details](https://github.com/tritnaha/redgrab/commit/81cb9ea)

## 13.78 (build 91) · 2026-12-08

### Changed
- The themes Spines, Contact sheet, House lights and Night atlas are now in the app too (13.77, below); nothing moves here.

[Details](https://github.com/tritnaha/redgrab/commit/1034d3a)

## 13.77 (build 90) · 2026-12-08

### Added
- Four themes with a look of their own: Spines, Contact sheet, House lights and Night atlas (Settings → Browsing → Appearance).
- Each has its own lettering, its own mark on clips for saved, liked and in a collection, and its own top for the lists.
- Spines has the search above the tabs, Contact sheet beside them; both stay above the keyboard while you type.
- Spines gives every collection a colour: a band on its clips, on its label and on its chip in the clip view.

### Changed
- With one of these themes on, the lists are laid out by the theme; "Layout" in Settings and in "View" says so.
- Grid: every tile has the same height to the pixel, so rows stay in order.

[Details](https://github.com/tritnaha/redgrab/commit/7003f5a)

## 13.76 (build 89) · 2026-12-08

### Fixed
- RedGifs sign-in remembers your name, opens the log-in form by itself and closes when you're in, as in the app's 13.75, below.
- With "Online" on, a RedGifs list that stopped with the session run out shows "Renew", whatever RedGifs answered.

[Details](https://github.com/tritnaha/redgrab/commit/0926048)

## 13.75 (build 88) · 2026-12-08

### Fixed
- RedGifs sign-in: the name you log in with is remembered and filled in when RedGifs asks you to log in again.
- RedGifs sign-in: when RedGifs no longer knows you, "Renew" opens its log-in form by itself after fifteen seconds.
- RedGifs sign-in: a new sign-in starts on the log-in form, and the screen closes by itself once you're in.
- RedGifs sign-in: renewing opens RedGifs as the browser the login was made in (the login is tied to it).
- Online: a RedGifs list that stopped with the session run out shows "Renew", whatever RedGifs answered.
- Activity log: a sign-in notes what the login is made of, in names only.

[Details](https://github.com/tritnaha/redgrab/commit/48de3a6)

## 13.74 (build 87) · 2026-12-07

### Fixed
- RedGifs sign-in renews itself out of sight and in the background, as in the app's 13.73, below.
- With "Online" on, a list that stopped because the session expired shows "Renew" (as Settings does), not "Try again".

[Details](https://github.com/tritnaha/redgrab/commit/4cce41f)

## 13.73 (build 86) · 2026-12-07

### Fixed
- RedGifs sign-in: renewing out of sight now also reads the token the site keeps, as "Renew session" in Settings does.
- RedGifs sign-in: also renewed every few hours in the background, not only when the app is opened.
- Online: a list that stopped because the session expired shows "Renew" (as Settings does), not "Try again".
- Online: after renewing, the list that had stopped loads on by itself.
- Sync you start yourself tries to renew the session again, even right after a failed try.
- Activity log: a renewal that failed says in numbers what the site gave.

[Details](https://github.com/tritnaha/redgrab/commit/072aee3)

## 13.72 (build 85) · 2026-12-05

### Added
- "Suggested" where a RedGifs list ends, as in the app's 13.71, below. With "Saved clips first", it follows the site's clips.
- Settings → Browsing → Online filter: "Suggestions where a list ends". On to begin with.

[Details](https://github.com/tritnaha/redgrab/commit/b4d855b)

## 13.71 (build 84) · 2026-12-05

### Added
- "Suggested" where a RedGifs list ends: up to twelve clips by the list's own tags and niches and by what you like.
- Suggested leaves out the list's own clips and puts what you saved or have seen last. "Discover" beside it opens that feed.
- Settings → Browsing → Online filter: "Suggestions where a list ends". On to begin with.

### Fixed
- Online, back from the clip view: the list comes back to the row of the clip you left (it could be the row below).

[Details](https://github.com/tritnaha/redgrab/commit/f5e6f57)

## 13.70 (build 83) · 2026-12-05

### Added
- "Discover" on the online side (RedGifs), as in the app's 13.69, below: picked by what you save, open and replay.
- "Filter row" and "Floating" under "View", as in the app's 13.69, below. They apply to the classic top.
- The tiles in Settings say On or Off under their names.

### Changed
- The lists start in the Compact layout and Settings with its tiles, as in the app's 13.69, below.
- A theme with a top of its own keeps its own layout and the full row of filters.
- Settings: "Privacy" says "Lock, SFW mode, alerts"; a failed update check is a few words on the first page.

[Details](https://github.com/tritnaha/redgrab/commit/d2b3dca)

## 13.69 (build 82) · 2026-12-05

### Added
- "Discover" on the Online tab (RedGifs): clips from creators, tags and niches you don't follow yet.
- Discover picks by what you save, open and replay, and by what you pass over. Worked out on the phone only.
- Discover leaves out clips you saved or have seen, and keeps a place for tags and niches you rarely see.
- A clip from Discover says what it was picked for in its details ("for #tag").
- Settings in groups: Accounts, Browsing, Library, Privacy, About and help. Each opens as a page of its own.
- Settings: a search box that finds a single setting by name, whichever group it is in.
- Settings starts with four switches as tiles: SFW mode, Start muted, Mobile data, Auto-update. Each says On or Off.
- "Settings page" in Settings → Browsing → Appearance: Full, Short or Tiles for the first page.
- "Filter row" under "View" (Classic layout, online): Filters, Full row or Videos first.
- "Floating" under "View" (floating search): Hides, Stays, or Corner for search alone above the page number.

### Changed
- The lists start in the Compact layout. A phone that never picked a layout changes too; Classic is under "View".
- Classic online: the order and one "Filters" chip instead of the long row. "Full row" under "View" brings it back.
- Buttons that lead to Settings ("Choose folder", Reddit's "Settings") open the group they mean.

[Details](https://github.com/tritnaha/redgrab/commit/a220fde)

## 13.68 (build 81) · 2026-12-03

### Added
- The layouts Classic, Compact and Open for the lists, as in the app's 13.67, below. They apply to the classic top.
- A theme with a top of its own keeps its own layout; "View" and Settings say so.
- Settings → Browsing → Appearance: "Settings page" shows the first page of Settings as Full, Short or Tiles.
- Short: three switches, the updates are in "About", and each group says how it stands at the end of its row.
- Tiles: SFW mode, Start muted, Mobile data and Online as four tiles, lit while on.

[Details](https://github.com/tritnaha/redgrab/commit/881dbb0)

## 13.67 (build 80) · 2026-12-03

### Added
- Three layouts for the lists: Classic, Compact and Open. Under "View" in a list's menu, and in Settings → Appearance.
- Compact: search is an icon in the bar, and feeds, order and filters share one row above the clips.
- Open: only the bar above the clips. Its title opens site, feed, order and filters; search and SFW float at the bottom.
- "Controls" and "Search" under "View" set each part on its own, for a mix of the three.

[Details](https://github.com/tritnaha/redgrab/commit/0386ca5)

## 13.66 (build 79) · 2026-12-03

### Changed
- Clips show their length and one mark, in every theme. "No sound" is in the clip's details.
- Settings: the text under each setting is one line; a heading that only repeats the page's name is gone.
- The volume limit's value, the quieter dot for new clips and the taller trim strip: as in the app's 13.65, below.

[Details](https://github.com/tritnaha/redgrab/commit/d32809e)

## 13.65 (build 78) · 2026-12-03

### Changed
- Saved clips show their length and one mark. HD, SD and "no sound" are in the clip's details.
- Settings: the text under each setting is one line.
- Settings → Privacy: the speaker volume limit shows its value beside the slider.
- The dot on clips that are new to you is smaller and less bright.
- Editor: the strip of the clip's pictures is taller, and its pictures are sharper.

[Details](https://github.com/tritnaha/redgrab/commit/a7b5c7e)

## 13.64 (build 77) · 2026-12-03

### Added
- Editor: a strip of the clip's own pictures with a handle at each end, fine moves when held, arrows for one picture.
- Online lists mark what hasn't been on your screen with a dot, and "Unseen" leaves the rest out.
- Saved view filters: "Kind" (videos, or GIFs and pictures) and "No label".
- All of these as in the app's 13.63, listed below.

### Changed
- "My feed" is called "Following".
- The editor's fixes and the newer video player library: as in the app's 13.63, below.

[Details](https://github.com/tritnaha/redgrab/commit/d6d9f0e)

## 13.63 (build 76) · 2026-12-03

### Added
- Editor: the clip is shown as a strip of its own pictures, with a handle at each end of the part that is kept.
- Editor: hold a handle still for a moment and it moves finely, one picture of the video at a time.
- Editor: arrows beside "Start" and "End" move that end by one picture. Times are shown to the hundredth of a second.
- Online lists mark with a dot what hasn't been on your screen before, and "Unseen" leaves the rest out.
- A clip counts as seen once its tile has been in view for about a second. The record stays on this phone.
- Settings → Privacy: "Seen clips" says how many are remembered and forgets them all with one tap.
- Saved view filters: "Kind" shows only videos, or only GIFs and pictures.
- Saved view filters: "No label" shows the clips RedGifs gave no audience.

### Changed
- "My feed" is called "Following": the niches and tags you follow, apart from RedGifs' own "For you".
- The video player library (Media3) is updated to 1.11.1.

### Fixed
- Editor: the picture follows the end you drag, start or end, and the play position when you touch the strip in between.
- Editor: a tap on the picture pauses it even while the clip is still loading.
- Editor: choosing a look or turning the picture no longer starts a paused clip playing again.

[Details](https://github.com/tritnaha/redgrab/commit/7ef5daf)

## 13.62 (build 75) · 2026-12-03

### Added
- "Saved clips first" under Settings → Browsing → Online, off as it comes: a list you open is the site's own.
- Switched on, your saved clips of a tag, creator, niche or search lead its list, as they did until now.
- "Saved · N" above a list opens what you have of it, either way.

### Changed
- Deleting reaches RedGifs and edited copies, linked collection chips open on RedGifs, "saved" follows the files: as in the app's 13.61, below.
- A collection's chip opens on RedGifs only while Online is on.

[Details](https://github.com/tritnaha/redgrab/commit/0f8c9fb)

## 13.61 (build 74) · 2026-12-03

### Added
- Deleting a clip also unlikes it on RedGifs and takes it out of your collections there, once the time to undo is over.
- This goes for every way of deleting. "Undo" still puts everything back, and asks nothing of RedGifs.
- If RedGifs can't be reached, the unlike is tried again when the app opens and before each sync.
- A collection's chip in the clip view opens that collection on RedGifs when it is linked there. Others stay your own list.
- Settings → Sync: "Check saved files" looks at the save folder now. It takes the place of "Forget download history".
- A clip you unliked on RedGifs that is kept because it is saved has a mark of its own, a broken heart.

### Changed
- Deleting a clip deletes its edited copies too, and "Undo" brings them back with it.
- "Saved" follows the files: a clip whose file was deleted or moved with another app counts as not saved.
- The folder is looked at when the app opens (twice a day at most), in a full sync and from "Check saved files".
- Such a clip can be saved again like any other; a synced collection fetches it by itself.
- Browse says "syncing" only while a download is at work. Otherwise it says how many clips are left to save.

### Fixed
- The download card no longer shows a green tick beside a message that says it stopped. It offers Resume or Verify.
- A clip you unliked is no longer listed under "From Online" as if it had been found there.

[Details](https://github.com/tritnaha/redgrab/commit/fa6d94e)

## 13.60 (build 73) · 2026-12-02

### Added
- The four themes lay the lists out their own way. Spines: collections as labels across the top, search above the tabs.
- Contact sheet: one line at the top, search in the bottom bar beside the tabs.
- House lights: the name large, search under it. Night atlas: a slim top, search behind its icon, collections as star signs.
- The themes reach the clip view: their mark beside the name, their cut of chips and buttons.
- House lights darkens the list behind a clip while it plays.
- Collections carry the theme's sign in "Add to collection" and in Browse; Settings and the crop frame follow the theme.
- Chips, menus, cards, dialogs and sheets take the theme's corner.

[Details](https://github.com/tritnaha/redgrab/commit/2a67479)

## 13.59 (build 72) · 2026-12-02

### Added
- Four themes with a look of their own, under Settings → Browsing → Appearance: Spines, Contact sheet, House lights, Night atlas.
- Each has its own colours and lettering, and its own mark on a clip: a band, a ring under the picture, a stub, a dot.
- In these themes nothing but that mark sits on a clip's picture; length and copies move with it.
- The top of the lists and the clip view keep the app's layout for now.

[Details](https://github.com/tritnaha/redgrab/commit/3ff38e0)

## 13.58 (build 71) · 2026-12-02

### Changed
- The niches and tags you follow are a chip each, with a list to search: as in the app's 13.57, listed below.
- "Deleted · Undo" stays up for eight seconds.

[Details](https://github.com/tritnaha/redgrab/commit/4e7845e)

## 13.57 (build 70) · 2026-12-02

### Changed
- RedGifs: the niches you follow are one chip, "Niches · N", in the row of feeds. It opens a list with a search box.
- The tags you follow are a chip of their own, "Tags · N", with the same kind of list.
- Both lists are A to Z and narrow as you type; what is open now is marked. A tap opens a niche or tag.
- The two sideways rows of followed niches and tags are gone from the top of the list.

[Details](https://github.com/tritnaha/redgrab/commit/0571ebd)

## 13.56 (build 69) · 2026-12-02

### Added
- "Delete" in the sheet the Saved button opens, with "Undo": as in the app's 13.55, listed below.

[Details](https://github.com/tritnaha/redgrab/commit/f96f562)

## 13.55 (build 68) · 2026-12-02

### Added
- "Delete" in the sheet the Saved button opens, for clips that are on the phone: one tap, then "Deleted · Undo" for eight seconds.
- Deleted this way, a clip leaves the library at once: its file, its like and its places in collections go with it.
- "Undo" puts everything back exactly as it was. The file is deleted only when the time to undo is over.
- A clip from your likes or RedGifs collections stays under "Hidden clips" in Settings, so a sync doesn't save it again.

### Changed
- Nothing is changed on your RedGifs account by this: the like and the collections there stay as they are.
- Edited copies of a deleted clip are kept.

[Details](https://github.com/tritnaha/redgrab/commit/f604512)

## 13.54 (build 67) · 2026-12-02

### Changed
- A tag, niche or creator tapped in the clip view opens the site's list of it, without your saved clips put first.
- "Saved · N" above that list still opens what you have of it. With Online off it is your own clips, as before.
- The search box and the row of feeds come back with the bar on any scroll up, and the count hidden by the filter is under the title: as in the app's 13.53, listed below.

### Fixed
- A dev update opened with a wrong key could pass as opened about one time in 256; what comes out now has to be an APK.

[Details](https://github.com/tritnaha/redgrab/commit/5631a98)

## 13.53 (build 66) · 2026-12-02

### Changed
- A tag, niche or creator tapped in the clip view opens on the clip's site, also for a saved clip opened from the Saved tab.
- Without a connection, in SFW mode or when not signed in to the site, it opens your own clips of it, as before.
- Online tab: the search box and the row of feeds come back with the bar on any scroll up, without going to the top.
- "N hidden by filter" is in the line under the Online tab's title instead of a row of its own; a tap opens the filter.

### Added
- The crop frame says its size and place to a screen reader.

[Details](https://github.com/tritnaha/redgrab/commit/c1abe71)

## 13.52 (build 65) · 2026-12-02

### Added
- Crop in the editor, and a clip's edited copies under its own tile: as in the app's 13.51, listed below.

### Changed
- The saved clips above the online ones follow the same rule: a clip and its edited copies are one tile, with their number on it.

[Details](https://github.com/tritnaha/redgrab/commit/427e586)

## 13.51 (build 64) · 2026-12-02

### Added
- Crop in the editor: a frame on the picture that you drag by its corners, or move by dragging inside it.
- Crop shapes: Free, Original, 1:1, 4:5, 9:16 and 16:9. The size that will be written is shown beside "Crop".
- A clip with edited copies shows their number on its tile.
- The clip view lists a clip's versions (Original, Edit 1, Edit 2): the one picked plays, and is what WhatsApp gets.

### Changed
- An edited copy no longer has a tile of its own beside its clip; the "Edited" filter still lists copies one by one.
- A copy whose original isn't on the list (not on the phone, or gone from the library) keeps its own tile.
- The editor's picture is as tall as the clip needs, so an upright clip is larger.
- Turning or mirroring the picture starts the crop frame again.
- "Copy saved" is said after an edit is saved.

### Fixed
- Edited copies no longer sort to the very end under "Last saved": a copy counts from when it was made.
- Tag, creator, niche and collection counts in Browse count a clip and its copies as one, as their lists do.
- A cropped or turned copy has its own picture shape on the wall, instead of its original's.

[Details](https://github.com/tritnaha/redgrab/commit/90b39f6)

## 13.50 (build 63) · 2026-12-01

### Fixed
- The count and download fixes of the app's 13.49, listed below.
- "Saved · N" above the online clips and the list it opens count the same clips.

[Details](https://github.com/tritnaha/redgrab/commit/dedf335)

## 13.49 (build 62) · 2026-12-01

### Fixed
- The numbers under a collection's title ("on phone", "to save") are that collection's, not the whole library's.
- The same goes for a kind of clip (Liked, Synced, From Online), a tag and a search.
- A download that continues in more than one go reports one total, instead of only the last part's.
- "Paused" and "Waiting for a connection" say how many clips were saved, without the failed and removed ones.
- A sync during a download no longer queues the same clips a second time.
- Clips of synced collections wait for Wi-Fi when "Use mobile data" is off, as other downloads do.
- "Save all" fetches every clip it counts, also those whose download had given up.
- "Not saved" leaves out clips their site removed (they are under "Removed"), as the count does.
- "Failed" and "Removed" no longer count clips that have left the library.
- A sync that is cut short no longer makes the next one skip a collection that changed.

### Changed
- The download card shows progress and saved clips separately: "12 of 40 · 11 saved".
- Sync history says what it counts: likes and collections, and how many were saved at that time.

[Details](https://github.com/tritnaha/redgrab/commit/b4c76da)

## 13.48 (build 61) · 2026-12-01

### Changed
- Settings has five groups: Accounts, Browsing, Library, Privacy, About and help.
- On top of Settings: updates, Update automatically, Online, SFW mode, Use mobile data and Start clips muted.
- The search in Settings finds single rows and shows only what it found, with the group it is in.
- Clean-up, Sync history, Hidden clips and Troubleshooting are behind a "More" row at the end of their group.
- "Also for clips that aren't saved" follows the Online switch: with Online off nothing plays from a site, and the row is hidden.
- Wording that named the Saved and Online tabs now fits the one clips view.
- The GitHub token is gone, as in the app's 13.47.

[Details](https://github.com/tritnaha/redgrab/commit/00276ad)

## 13.47 (build 60) · 2026-12-01

### Changed
- The GitHub token is gone: its field under Troubleshooting, "Send to GitHub" in "Report a problem", and the code behind both.
- "Report a problem" still gathers the details and the log, with sign-ins removed, and copies them.
- A token that was stored is deleted from the phone.

[Details](https://github.com/tritnaha/redgrab/commit/5d44d5d)

## 13.46 (build 59) · 2026-12-01

### Changed
- Settings opens on a list of eight groups instead of one long page: Accounts, Online, Saving, Sync, Storage, Display, Privacy, About and help.
- Each group is a page of its own. Back leads to the list again.
- A search box on top finds a setting by its name in any group and shows it ready to change.
- The line under each group says what is in it and its main value.
- "Settings" from the Reddit notice opens Accounts; "Choose folder" opens Storage.
- The second "Storage" section (partial downloads, duplicates) is called "Clean-up".

[Details](https://github.com/tritnaha/redgrab/commit/fb91045)

## 13.45 (build 58) · 2026-12-01

### Changed
- 4chan: full-size previews are on for every connection unless you switch them off, and are made larger (1080 pixels).
- Reddit: sharper previews (640 pixels wide instead of 320).
- A page loaded in the last ten minutes is shown again without asking the site: after a filter chip, a return to a feed, or reopening the app.
- "Refresh" in the online view's menu asks the site again. Same as in the app's 13.44.

[Details](https://github.com/tritnaha/redgrab/commit/add63dc)

## 13.44 (build 57) · 2026-12-01

### Changed
- 4chan: full-size previews are on for every connection unless you switch them off, and are made larger (1080 pixels).
- Reddit: sharper previews (640 pixels wide instead of 320).
- A page loaded in the last ten minutes is shown again without asking the site: after a filter chip, a return to a feed, or reopening the app.
- "Refresh" in the online view's menu asks the site again.

[Details](https://github.com/tritnaha/redgrab/commit/4e886af)

## 13.43 (build 56) · 2026-12-01

### Added
- "Videos only" in the filter row, for every site: no GIFs or still pictures; videos and WebP stay. Same as in the app's 13.42.
- With it on, GIFs and still pictures are also left out of the saved clips shown above the online ones.

### Fixed
- 4chan: a full-size preview of a GIF could be kept larger than the 720 pixels previews are made at.

[Details](https://github.com/tritnaha/redgrab/commit/dd8fd0d)

## 13.42 (build 55) · 2026-12-01

### Added
- Online: a "Videos only" chip in the filter row, for every site. It leaves out GIFs and still pictures and keeps videos and WebP.

### Fixed
- 4chan: a full-size preview of a GIF could be kept larger than the 720 pixels previews are made at.

[Details](https://github.com/tritnaha/redgrab/commit/ac96606)

## 13.41 (build 54) · 2026-12-01

### Changed
- The test build's updates are published encrypted. Only the test build can open them; a downloaded file can't be installed.
- No token and no private place are needed any more. Updates work by themselves.
- It still never updates from the app's releases, and the app never from the test build's.

[Details](https://github.com/tritnaha/redgrab/commit/df12a73)

## 13.40 (build 53) · 2026-12-01

### Changed
- The test build takes its updates from a private place of its own. It needs a GitHub token: Settings → Troubleshooting.
- It never updates from the app's releases, and the app never from the test build's.
- Test builds are no longer published where anyone can download them.
- Reports sent from the test build go to that private place too.

[Details](https://github.com/tritnaha/redgrab/commit/2ff4d73)

## 13.39 (build 52) · 2026-12-01

### Changed
- This is a test build, "RedGrab test": it installs next to the app, with its own data and its own updates.
- Saved and Online are one tab, "Clips". An Online switch in the top bar decides what it shows; it is on at first and stays as you leave it.
- Online on: the site's feed, with clips you have marked as saved. A "Saved" row on top opens your library; Back leads to the feed again.
- With a tag, creator, niche or search open, the clips you have saved of it come first, then the site's.
- Online off: only saved clips. The sites, their filters and their settings are hidden.
- Without a connection or in SFW mode the tab shows your library, whatever the switch is set to.
- A tag, creator or niche opens the same way from a saved clip and from an online one. A collection always opens in the library.
- Turning the switch on or off keeps the tag, creator, niche or search that was open.

[Details](https://github.com/tritnaha/redgrab/commit/00f29b7)

## 13.38 (build 51) · 2026-11-30

### Changed
- The blurred picture for WhatsApp is grainy, and each blurred copy is checked before it is sent: no blur, no send.
- A clip saved while a download is running is queued behind it. Clips waiting for Wi-Fi keep waiting when one clip is saved now.
- A paused download queue is no longer replaced by the next save or background sync.
- "Bring in a folder" understands an export: clips go back where the library shows them, other files stay in the folder.
- A sync keeps clips you unliked or that left RedGifs when their file is saved here or they are in a collection of yours.
- Clips made ready for WhatsApp while the app was locked or left are sent only after you press Send.
- "Start in SFW mode" also applies when the app was only left for more than five minutes.

### Fixed
- SFW mode: Back could reopen a clip you had stepped out of, without the unlock.
- The app could close when a preview copy took longer than two minutes.
- Sound could start behind the lock screen, in the clip view and in the editor.
- The content filter skipped RedGifs clips found on Reddit.
- My feed and All sites showed "That's everything." when every request had failed. They show the error now.
- A list of niches or subreddits that failed to load was taken as empty until the app was restarted.
- The same clip twice on one page could close the Online tab.
- Importing a folder that holds the save folder moved your own clips into "imported". A failed copy left a broken file.
- An edited clip kept its old moving preview. Deleting a clip left its collections for the next clip of that name.
- Back with clips selected on the Saved tab left the app. The page pill stopped following a second drag.
- The Reddit account name is no longer written to the log; copied reports and crash texts are marked private.
- An update file that fails its check is not downloaded again and again. Downloads that never end are stopped.

[Details](https://github.com/tritnaha/redgrab/commit/f201891)

## 13.37 (build 50) · 2026-11-30

### Changed
- Pressing WhatsApp asks before sending: a "Blur preview" switch, then Send. The switch stays as you leave it.
- A blurred clip opens on a ready-made blurry picture, the same for every clip, instead of a blur worked out from the clip.
- With the switch on, pictures in a selection are sent as they are; the question says so.
- The Blur buttons of 13.36 and the row in Settings are gone: the switch is in the question.

[Details](https://github.com/tritnaha/redgrab/commit/228020f)

## 13.36 (build 49) · 2026-11-30

### Changed
- "Blur" is a button beside WhatsApp in the clip view. Press it once and it stays on for every clip you send; press again for off.
- The same switch is in the bar of a selection on the Saved tab, and under Settings → Player.
- Holding WhatsApp no longer does anything: the Blur button replaces it.

[Details](https://github.com/tritnaha/redgrab/commit/0be005f)

## 13.35 (build 48) · 2026-11-30

### Added
- WhatsApp: a clip can be sent with a blurred preview. The first moment of the copy is blurred, which is the picture the chat shows.
- After that moment the clip plays as it is, with its sound. Making the copy takes a few seconds per clip.
- Settings → Player → "Blur WhatsApp previews" turns it on. Holding WhatsApp on a clip sends it the other way once.
- Videos only: with blur asked for, pictures are not sent.

[Details](https://github.com/tritnaha/redgrab/commit/e0be46a)

## 13.34 (build 47) · 2026-11-30

### Fixed
- Back after opening a tag, creator or niche from a clip returns to that clip. In 13.32 and 13.33 it went to the site's first list instead.

[Details](https://github.com/tritnaha/redgrab/commit/027eb39)

## 13.33 (build 46) · 2026-11-30

### Changed
- Online: the order (Trending, Newest, Top) is the first chip under the search box. It sat at the end of the row, off the screen.
- My feed on RedGifs can be ordered too: Trending, Newest or Top all time. Newest lists each page's clips by upload date.
- Clip view: the sound button applies to the view that is open, from clip to clip in it. The next view starts as "Start clips muted" says.

[Details](https://github.com/tritnaha/redgrab/commit/4b53e46)

## 13.32 (build 45) · 2026-11-30

### Changed
- RedGifs lists videos only. Its still pictures, which the site mixes into every feed, show when you turn on "Pictures" under the search box.
- Back after opening a tag, creator, niche or collection from a clip returns to that clip, on the list you opened it from.
- Back once more closes the clip as before. Opening something else yourself forgets the clip you left.

[Details](https://github.com/tritnaha/redgrab/commit/248cb7d)

## 13.31 (build 44) · 2026-11-30

### Added
- After updating itself while you use it, the app opens again. Android only allows this with "Appear on top": Settings → About → Allow.
- Without that permission a notification says the update is installed and opens the app when tapped.

### Changed
- Clip view: Save and WhatsApp are smaller.
- Clip view: previous and next moved up beside the clip count. The sides of the screen are wider and only go back.

[Details](https://github.com/tritnaha/redgrab/commit/7f6b36e)

## 13.30 (build 43) · 2026-11-30

### Changed
- 4chan previews are sharp. The site's own thumbnails are 125 pixels wide, so the picture is now taken from the clip itself.
- For a video only the part holding one frame is read, not the whole file. Each picture is kept, so a clip is read once.
- Settings → Previews → "Full-size 4chan previews": On Wi-Fi (the default), Always, or Off. The small thumbnail shows until the sharp one is ready.

[Details](https://github.com/tritnaha/redgrab/commit/d2705ba)

## 13.29 (build 42) · 2026-11-30

### Added
- Online: three quick taps on a preview save it. Settings → Downloads → "Triple-tap to save" turns this off.
- Clip view: an "i" button in the top bar shows or hides the details. Your choice is kept.

### Changed
- Clip view: compact by default. Only the name, tags, the bar and the buttons; size, views, description, site and the HD/SD choice are behind "i".
- The page and back-to-top pill shows while you scroll and fades about two seconds after you stop. It is larger and easier to hit.
- With triple-tap on, a single tap on an Online preview opens it about a quarter of a second later, once no further tap follows.

[Details](https://github.com/tritnaha/redgrab/commit/1b8d07b)

## 13.28 (build 41) · 2026-11-30

### Fixed
- The "Add to collection" message stayed for about ten seconds, and longer if you left the clip view meanwhile. It now goes after 4.5 seconds.
- Leaving the clip view left that message part-way up the screen. It now moves to the bottom, above the navigation bar.

### Changed
- In the clip view, messages show under the top bar, clear of the clip's buttons.
- A plain message stays 2.5 seconds.

[Details](https://github.com/tritnaha/redgrab/commit/579050c)

## 13.27 (build 40) · 2026-11-30

### Added
- Online: a size filter on every site. Pick 360p, 480p, 720p or 1080p and smaller clips are left out.
- Online: "Largest first" puts the biggest clips of each loaded page at the top.

### Changed
- The sites aren't asked for this (sex.com has only "most liked"), so "Largest first" orders page by page, not the whole site.
- Clips whose size a site doesn't give are kept. The count of hidden clips includes those the size filter left out.

[Details](https://github.com/tritnaha/redgrab/commit/493ea17)

## 13.26 (build 39) · 2026-11-28

### Fixed
- Online: History and Categories are buttons beside the search box. As chips they pushed "Browse niches" off the edge of the row.

[Details](https://github.com/tritnaha/redgrab/commit/fe078ff)

## 13.25 (build 38) · 2026-11-28

### Added
- Settings → sex.com: sign in on the site's own page inside the app, then tap Done. The app never sees the password.
- After signing in, the activity log holds what your Favorites and Playlists look like (field names and counts only).
- "Check lists" repeats that look; "Sign out" forgets the session.

[Details](https://github.com/tritnaha/redgrab/commit/a43333a)

## 13.24 (build 37) · 2026-11-28

### Added
- Online: "History" lists what you opened before on any site, newest first. Tap one to go on from there; remove one or clear all.
- Online: "Categories" is one list for every site. What RedGifs and sex.com call the same thing is one entry.
- sex.com: all 119 of its categories, each opened as a GIF search for it.

### Changed
- Categories that differ only in spelling ("Group Sex" / "Groupsex", "Teen" / "Teen +18") are joined; 12 reviewed pairs of different words too.
- A category opens the way each site wants it: RedGifs by its tag, sex.com by its own word, the others by the name.

[Details](https://github.com/tritnaha/redgrab/commit/c768411)

## 13.23 (build 36) · 2026-11-28

### Changed
- "Export all" writes folders by site and collection, for example RedGifs/Loops or sex.com/Unsorted.
- A clip that is in several collections is copied into each of their folders. Clips in none go to "Unsorted".
- Moving out to a visible folder is unchanged: that folder becomes the save folder and keeps the app's own layout.

[Details](https://github.com/tritnaha/redgrab/commit/371f8d3)

## 13.22 (build 35) · 2026-11-28

### Added
- Online: long-press clips to pick several, then "Save n" saves them together. One message offers to sort them.
- Online: the SFW eye is in the top bar, in the same place as on Saved.
- Clip view: previous and next buttons at the sides, and "Try again" when a clip can't be played.

### Changed
- Clip view: Save is the main button, in red, with WhatsApp beside it. Over the grid its panel is solid, so text is readable.
- Online: the "ONLINE" pill is gone; Filter and View moved into the menu. Only clips that are yours carry a mark.
- Turning SFW mode off asks for the phone's unlock from everywhere: the eye, the Online tab and Settings.
- Saved: "Filters" counts the filters that are on, and "Clear" sits beside it where it is always in view.
- "Clear all" in the download queue asks once more. The dot on Settings goes when Settings is opened.

[Details](https://github.com/tritnaha/redgrab/commit/52c83a7)

## 13.21 (build 34) · 2026-11-28

### Added
- Collections of your own, kept on the phone, for clips from any site. A clip can be in several.
- "Add to collection" for a selection (folder icon) and from the clip view: tick the collections, make a new one, done.
- A new collection can be made on RedGifs as well. RedGifs clips you put in it are then added there too.
- The Saved title lists your collections first, with "Manage collections…" to rename or delete them.

### Changed
- Your categories are now collections with the same names and clips. Browse → Mine lists them.
- "Always ask" and "To last used" when saving work with collections. Unsorted means: in no collection.
- Taking clips out of a collection that is on RedGifs asks first, since it changes your account, and can be undone.

[Details](https://github.com/tritnaha/redgrab/commit/2c19b37)

## 13.20 (build 33) · 2026-11-28

### Added
- Saved: tap the title to pick what is shown: All saved, Unsorted, Liked, one of your collections, Synced, Imported or From Online.
- "Unsorted" lists the clips that are in no collection and have no category.
- New order "Collection": A to Z by the collection (or category) a clip is in, unsorted clips last.
- "No clips match." has a "Clear filters" button.

### Changed
- The order and the filters sit in a row that stays with the top bar. The order is shown by name and changes in one tap.
- Each filter that is on shows as a chip you can remove, with "Clear" for all of them.
- A collection can be combined with a tag, a creator or the filters. Picking a tag no longer drops the collection.
- The top bar is down to search, SFW and the menu. "Save all" moved into the menu; the order left the Filters sheet.

[Details](https://github.com/tritnaha/redgrab/commit/ef6f01f)

## 13.19 (build 32) · 2026-11-28

### Added
- sex.com shows its most liked GIFs without a search, and is part of "All sites".
- Settings → Downloads → "Original GIFs from sex.com". Off (the default) saves the WebP, which is 4 to 17 times smaller.
- Settings → Downloads → "Save from Online": Just save, To last used, or Always ask.

### Changed
- Save no longer asks where a clip goes. A message offers "Add to collection" instead; hold Save to be asked first.
- The "Saved" button stays in the clip view and opens where the clip belongs. Edit (trim) moved to the icons beside it.
- Messages show above the clip view's buttons instead of underneath the clip, and a new one replaces the one on screen.
- sex.com is asked for the orientation your content filter allows (straight, gay or trans).

[Details](https://github.com/tritnaha/redgrab/commit/971148f)

## 13.18 (build 31) · 2026-11-28

### Fixed
- Clips saved from sex.com, EroMe and 4chan since 13.14 showed "The file is missing from the save folder". The files were saved; they are found again.
- The same fault listed imported files again at every start. The double entries are removed when the app opens.
- Saving a picture no longer sits at 100% while the file is checked.

[Details](https://github.com/tritnaha/redgrab/commit/dfe8f3a)

## 13.17 (build 30) · 2026-11-28

### Added
- Saved: a sort button in the top bar. The order you pick is kept until you change it.
- New order "Last saved", now the default: the clip you saved most recently is first, whichever site it came from.
- SFW mode: double-tap a clip, or the paused Online tab, and confirm with the phone's unlock to turn it off.

### Fixed
- Clips saved from the Online tab were listed last, after everything from your likes.

[Details](https://github.com/tritnaha/redgrab/commit/9e39fed)

## 13.16 (build 29) · 2026-11-28

### Added
- Settings → Storage → "Use a visible folder": moves every clip back out to a folder you pick, checked copy by copy.
- Android's "Clear storage" for RedGrab now opens a warning that asks twice, instead of deleting every clip in one tap.

### Changed
- Moving clips in or out and exporting run in the background with a notification. Closing the app doesn't stop them, and an unfinished one carries on.
- Downloads wait while clips are being moved, and a move waits for a running download.
- With the app lock on, the app can't be captured: no screenshots, screen recording or casting.
- The app lock applies as soon as you leave the app (was after a minute). A sign-in page stays open while you fetch a code.
- The RedGifs and Reddit sign-in pages only open pages of their own site.
- 4chan, EroMe, sex.com and FikFap were run against the real sites for the first time; all their feeds, paging and files work.

### Fixed
- sex.com has no list without a search (the site refuses it); the "Popular" shortcut is gone.
- A FikFap hashtag that doesn't exist showed an error instead of an empty list.

[Details](https://github.com/tritnaha/redgrab/commit/72c68bf)

## 13.15 (build 28) · 2026-11-27

### Added
- Clips can be kept inside the app, where no gallery, file browser or computer on a cable can see them. New installs start that way.
- Settings → Save folder → "Keep inside the app" moves everything from the save folder in at once; an interrupted move carries on when started again.
- "Export all" copies every saved file out as plain MP4/GIF files into a folder you pick. Nothing is removed from the app.
- When uninstalling, Android now offers to keep the app's data, so the clips are still there after installing again.
- "Bring in a folder" takes a folder of RedGrab clips from before (an earlier install, another phone) into the app.
- Each file moved in is read back and compared with its original before the original is deleted.
- Exported folders get a marker that keeps galleries from showing the copies; the export asks first.

### Changed
- Sharing to WhatsApp, editing, importing and previews work the same with clips kept inside the app.
- Downloads, imports and folder changes wait while a move or export is running.

### Fixed
- "Overwrite original" on an imported clip put the edited file in the wrong place and lost the original.
- Importing two files with the same name could write one over the other.

[Details](https://github.com/tritnaha/redgrab/commit/9bd1c5c)

## 13.14 (build 27) · 2026-11-27

### Added
- Follow things on sites that have no following of their own: FikFap hashtags, sex.com and EroMe searches, 4chan boards and searches. They show in a "Following" row.
- All sites, with nothing typed, is your feed across the sites: RedGifs niches and tags, Reddit's front page, and what you follow elsewhere.
- sex.com lists its most liked GIFs without a search. EroMe opens on its Hot and New lists. 4chan has a row of boards.

### Changed
- Inside the app: settings storage and the two largest code files were reorganised. Nothing should behave differently.
- The first in-app update asks once, through Android, to allow RedGrab to install apps. After that, updates install on a tap.

### Fixed
- Release checks: the app's own updater is now run end to end on an emulator (older version finds, downloads and installs the new one).

[Details](https://github.com/tritnaha/redgrab/commit/d37ce53)

## 13.13 (build 26) · 2026-11-27

### Changed
- The app is 6.5 MB instead of 18 MB: code and pictures it never uses (most of an icon library) are left out of the build.
- Needs Android 16 or later. Code for older versions is removed.
- Answers from sites are limited in size (16 MB of text, 4 GB per stream), so a broken site can't fill memory or storage.
- Release builds: every workflow action is pinned to an exact commit; the signing key's password can be a secret.

[Details](https://github.com/tritnaha/redgrab/commit/6d9a1c3)

## 13.12 (build 25) · 2026-11-27

### Added
- "What do you want to see?" is asked once: on first use, or the first time after this update. Change it later in Settings → Online.
- The download cloud opens the queue: every clip waiting to be saved, each with a button to take it out, plus "Clear all".
- A clip RedGifs has deleted is also taken out of your RedGifs collections (Settings → Sync), so it stops coming back.

### Changed
- A clip listed without any video address is looked up on RedGifs first; if it is deleted it goes to Removed instead of Failed.
- Locked: the app is covered from the first frame, and no dialog (crash report, update, what's new) opens over the lock.
- The activity log is no longer copied to Android's system log. A copied log or report also drops your sign-ins and Reddit name.
- Updates: only this repository's release files are fetched, and a download must be newer and signed like the installed app.
- Sign-in pages show the address of the page on show.
- The GitHub token field is treated as a password by the keyboard.
- Release builds: the signing key and the right to publish are kept apart from outside code; the key's passwords can be secrets.

### Fixed
- A deleted clip no longer shows as an unfinished download: the empty file a download attempt left behind is removed.
- Release checks: the on-device tests no longer wait behind Android's notification question, and run on Android 16.

[Details](https://github.com/tritnaha/redgrab/commit/5ac835a)

## 13.11 (build 24) · 2026-11-27

### Added
- Search suggestions as you type, only for things that exist: tags, niches, creators and subreddits, listed under the search box.
- RedGifs' full tag and niche lists are kept on the phone (refreshed weekly), so tags and niches are suggested at once.
- Several words that are all tags ("bdsm sensual") open the clips that carry every one of them. "Text search" switches to the site's own, looser search.
- Half-typed searches are completed: "bdsm sen" offers "BDSM + Sensual".
- The filter (Online tab, top right) is also in Settings → Online → Show, and has a "No filter" switch. It now applies to every site, every search and the suggestions.
- "N hidden by your filter" under a search, with a shortcut to the filter.
- "Save all" has "Don't save these": clears the count and the queue; the clips move to Removed.
- A paused download has "Clear queue".

### Changed
- Gay and trans content is hidden unless you switch it on or choose "No filter". Clips are also judged by their tags, not only by RedGifs' label.
- A tag you tap or follow is asked for exactly. Before, it went through the text search, which also returns similar words.
- Background sync is on by default (every 12 hours, Wi-Fi unless mobile data is allowed) and keeps the list up to date even with no collection chosen for download.
- A build can carry a Reddit client ID, so Reddit works without entering one.
- The update check says so when the repository is private (GitHub then answers "not found" without a token).

### Fixed
- An unreliable unit test (stream sizes) that could fail a release build.

[Details](https://github.com/tritnaha/redgrab/commit/396b2ae)

## 13.10 (build 23) · 2026-11-27

### Added
- "All sites" in the Online tab: one feed with a few clips from each site you have set up, in turn, and one search box that asks all of them.
- Typing on Reddit (or in All sites) suggests matching subreddits.
- Settings → Sync → "Full sync" reads everything again when you want it to.

### Changed
- Syncing is quick: it fetches new likes from the top and reads a collection again only when its size on RedGifs changed. Everything is read again once a week.
- The save folder is no longer listed at every start (at most every twelve hours, and in a full sync).

[Details](https://github.com/tritnaha/redgrab/commit/fe823ae)

## 13.9 (build 22) · 2026-11-27

### Added
- Settings → Navigation: Back goes to the previous tab instead of leaving the app, and "Open on" picks what the app starts with.
- The grid follows the clip view: closing it leaves you at the clip you last saw, and that clip's tile is framed for a moment.
- Follow tags as well as niches. Followed tags are kept in the app and are part of the home feed, now called "My feed".
- Search suggestions are split into Niches and Tags.
- "Use mobile data" is one setting, in Settings and in "Save all"; turning it on asks first.
- Preview copies are made for every saved clip by themselves, and for a new clip as soon as it is saved.
- A notification when an update was found in the background but couldn't be installed yet.

### Changed
- "Start in SFW mode" applies after more than five minutes away, not every time you come back from another app.
- A finished-download notification only appears when the app isn't on screen and more than one clip was saved.
- Updates are looked for when the app opens (at most hourly) and every six hours in the background.
- The GitHub token moved to Troubleshooting and is marked optional. Updates never needed it; a token GitHub rejects no longer blocks them.

### Fixed
- Going to another tab and back lost your place in the Saved and Online grids.
- The Online tab had no way to switch SFW mode off.
- "N to save" counted clips that were deleted on their site, and they stayed in the download queue.
- The Saved grid returns to where it was when the app was last closed.

[Details](https://github.com/tritnaha/redgrab/commit/b85c9fa)

## 13.8 (build 21) · 2026-11-27

### Added
- "My niches": the Online tab opens on one feed mixed from the niches you follow.
- Browse niches: every RedGifs niche, by group or by name, with Follow and Unfollow.
- The RedGifs search box suggests matching tags and niches as you type.
- "Show" (the sliders icon on the Online tab) chooses which kinds of content RedGifs feeds show.
- Saving a RedGifs clip can add it to one of your RedGifs collections, or to a new one.

### Changed
- Every clip opens in the same-sized card, so the place to tap doesn't move from clip to clip.
- The "Online saves" filter is now "From Online": it says where a clip was found. Saved ones are under "On phone" as before.

[Details](https://github.com/tritnaha/redgrab/commit/2745362)

## 13.7 (build 20) · 2026-11-26

### Fixed
- The app closed every time it was opened after updating to 13.6. Nothing was lost; this version starts normally.

[Details](https://github.com/tritnaha/redgrab/commit/dfedd8d)

## 13.6 (build 19) · 2026-11-26

### Added
- What's new: the app lists what changed the first time it opens after an update, with a link to GitHub. The whole list is under Settings → About.
- An update that has been downloaded is offered in a dialog, with what it changes, instead of a passing message.
- Turned sideways, the grids show more clips per row and the clip view uses the height.
- Settings → Privacy → "Notify when done" switches off the finished and sync notifications.

### Changed
- FikFap downloads now show real progress: the size of a stream is asked from the server before it is fetched.
- Notifications never name a site or a clip, and they are kept off the lock screen.
- Release notes on GitHub are taken from this changelog.

### Fixed
- "Check for updates" said the repository might be private when there simply was no release yet.

[Details](https://github.com/tritnaha/redgrab/commit/f472d6e)

## 13.5 (build 18) · 2026-11-26

### Added
- App lock: unlock with the phone's fingerprint, face, PIN, pattern or password (Settings → Privacy).
- Clips deleted on their site are marked "Removed": no more retries, no failed-download notifications.
- Opening the app syncs only when the last sync is older than a chosen age.

### Changed
- Sign-in tokens are stored encrypted with a key held in the Android Keystore.
- The expanded clip is sized so there is always background to tap to close it.
- Reddit's web sign-in cookies are removed once the app has its token.

[Details](https://github.com/tritnaha/redgrab/commit/63594ef)

## 13.4 (build 17) · 2026-11-26

### Added
- Saving from Online asks which of your categories the clip goes into.
- The Save button shows the download's progress, then "Saved".

### Changed
- The Online tab opens on your RedGifs "For you" feed.

[Details](https://github.com/tritnaha/redgrab/commit/4f9fb49)

## 13.3 (build 16) · 2026-11-26

### Added
- Small preview copies: saved clips get a short, small copy for the grid, so a screen of previews costs far less battery.

[Details](https://github.com/tritnaha/redgrab/commit/37f84a5)

## 13.2 (build 15) · 2026-11-25

### Changed
- The page indicator is smaller and can be dragged anywhere on the grid.
- Previews use all of the phone's decoding capacity.

### Fixed
- The fourth row of the default grid didn't play its previews.

[Details](https://github.com/tritnaha/redgrab/commit/ab90755)

## 13.1 (build 14) · 2026-11-25

### Added
- Updates from the releases on GitHub, checked when the app opens and in the background.
- About shows the build, commit, date and phone, with a link to GitHub.
- "Report a problem" gathers the details and the Activity log, with sign-in tokens removed.

[Details](https://github.com/tritnaha/redgrab/commit/c4d2c0f)

## 13.0 (build 13) · 2026-11-25

### Added
- Five more sources on the Online tab: Reddit, FikFap, sex.com GIFs, EroMe and 4chan /gif/.
- The RedGifs session is renewed in the background.
- Page indicator on the grids, with "back to top" and "go to page".
- A clip opens as a larger view over the grid; tap beside it to go back.

### Changed
- Every preview on screen plays, as far as the phone can decode at once.

### Fixed
- The RedGifs sign-in page showed nothing.
- Liked clips weren't listed.
- RedGifs niche feeds failed to load.

[Details](https://github.com/tritnaha/redgrab/compare/77e0efb...9be6d2b)

# Changelog

Every version of RedGrab, newest first. The app shows the part that is new to you the first
time it opens after an update, and the whole list under Settings → About → What's new.

Each version has the sections it needs out of Added, Changed and Fixed, one line per change,
and a link to the code that made it.

## 13.129 (build 142) · 2026-12-29

### Added
- Settings → Library → Downloads → "Also add to RedGifs": pick one of your RedGifs collections, and every RedGifs clip you save goes into it too.
- "Add the ones I have" puts the clips you saved before into that collection as well, one at a time in the background. "Stop" ends it.

### Changed
- The collection your saved clips go into comes last among a clip's collections. A clip that is only in there still counts as "Unsorted".

### Fixed
- A clip you put into or took out of a RedGifs collection while a sync ran could be missed or lost by that sync.
- A clip you deleted while a sync ran could come back as unsaved and new.
- Clips saved from Online are no longer marked "No longer liked" when they leave a RedGifs collection.
- A deleted clip no longer comes back as unsaved when an edited copy of it was kept.

## 13.128 (build 141) · 2026-12-29

### Added
- Settings → Library → Space shows where your clips are: how many are in your cloud, which of them are on this phone too, and which aren't.
- A tap on one of those numbers opens the gallery with just those clips. "Removed online" and "On RedGifs only" do the same.
- "Sync" compares every saved file with your cloud by checksum, shows what differs, and asks what to do: upload, remove from the phone, or download.
- "Upload everything again" in that question reads every saved file anew and offers it to your cloud once more. What it already holds isn't sent twice.
- "In my cloud only" saves new likes to your cloud by itself. Settings → Backup → "Save new likes to my cloud" turns that off.
- Changing to "In my cloud only" says how many clips your cloud has already and how many are uploaded first, or that there is no backup yet.

### Changed
- "Free up" is now "Remove from phone" and says that the copies in your cloud stay. "Save" is now "Download" and brings clips back from your cloud.
- Each mode shows only its own settings. In "Phone", no clip goes to your cloud by itself; "Back up" with files still sends them when you start it.
- "Back up as you save" and "Include files" are gone: the mode says it. In "Phone", collections and settings can still be backed up by themselves.
- Clip view: the description stays closed until you press "Description".
- Clip view: niches and tags you don't follow come first, those you follow after them. A plus follows a niche, a tick shows that you do.

### Fixed
- Clips that you keep on the phone only are never taken off it, and their edited copies no longer go to the cloud when the mode changes.
- Changing the mode to "Phone" stops a removal that is waiting or under way.
- After a backup that was cut short, Settings no longer gives numbers as if all of it had been counted.
- The "In the cloud" filter lists a clip only when its edited copies are there too, so lists and numbers agree.
- A file that your cloud had already is no longer counted as sent in "Last backup".

[Details](https://github.com/tritnaha/redgrab/commit/dc2961b94e75eac474168147f8ba125f81444334)

## 13.127 (build 140) · 2026-12-29

### Changed
- The line under the title says "in cloud only": clips that are no longer on the phone. When there's no room, it leaves out whole parts instead of ending in the middle.
- Settings → Library → Space says whether the clips on this phone are in the cloud too, and how many aren't yet.
- "Removed online" counts imported files and removed clips apart, also those that are no longer on the phone.
- The filter "Only on this phone" is now "Imported or removed", and "Not in the cloud yet" is "Not in the cloud".

### Fixed
- Clips you keep on the phone only no longer count as in the cloud, nor do edited copies of them.
- A clip you just saved is said to be in the cloud only once that was checked. Nothing is claimed when the cloud sign-in has run out or the save folder can't be reached.
- Clips you save from the cloud to the phone are no longer said to be missing from the cloud while the rest is still coming.
- "In my cloud only" counts a clip and its edited copies as one, everywhere.
- Lists filtered by "In the cloud", "Not in the cloud" or "Removed online" follow a backup or a check while it runs.

[Details](https://github.com/tritnaha/redgrab/commit/e2444cf)

## 13.126 (build 139) · 2026-12-28

### Added
- Mode "In my cloud only": clips that are on RedGifs only are saved to your cloud by themselves, also those you have already. What you save yourself goes first.
- Settings → Library → Space says how many of them are left, and what they wait for.

### Changed
- The picture check is quicker: a look takes about half the time, and a video is looked at only until its clip is settled. Its new file (91 MB) comes over Wi-Fi by itself.
- What is on screen is checked before what comes after it.
- "Online only" is now "On RedGifs only" and "Cloud only" is "In my cloud only", everywhere in the app. "Kept" is "All saved".
- In the mode "In my cloud only", Save no longer asks about RedGifs, and nothing is offered to leave the phone for RedGifs.
- With "Use mobile data" off, clips of synced collections wait for Wi-Fi also after you save one over mobile data.

### Fixed
- A clip stays covered when the picture check couldn't look at all it needed of its video, and is checked again.
- Undo after a dislike also takes back what the picture check had learned from it.
- At the end of an online list the clips you look at no longer slide when others are hidden.
- A download queue for Wi-Fi keeps waiting for Wi-Fi after a pause, a restart, a lost connection and RedGifs' human check.
- RedGifs' human check no longer takes away the card of a download that stopped for another reason.
- A clip you delete while it is being downloaded stays deleted.

[Details](https://github.com/tritnaha/redgrab/commit/2bcc087)

## 13.125 (build 138) · 2026-12-28

### Added
- Settings → Browsing → Dislikes: switches for Black men, Black women, Interracial and Men only, without a clip to start from. The bin beside one forgets what it learned.

### Changed
- Unseen: a blurred clip that was in view counts as seen and doesn't come back. One that couldn't be checked still does.

### Fixed
- After a change to your dislikes, clips that weren't on screen are checked before you see them, also further up and in the list before.
- Switching the last dislike off stops the picture check's download (123 MB). After a failed one, switching a dislike on fetches it again.

[Details](https://github.com/tritnaha/redgrab/commit/58ecc7f)

## 13.124 (build 137) · 2026-12-28

### Added
- Dislike, on online clips and picked tiles: say what you don't want to see, as Black men, Black women, Interracial, Men only or in your own words, and the online lists hide it.
- Clips are recognised by their picture, on the phone (123 MB, fetched once). Clear ones are hidden, doubtful ones blurred with the reason; "Show it" teaches the check.
- With such a dislike on, online clips stay covered until they are checked; "Not checked" where that isn't possible.
- Dislike also hides a clip's tags, its creator or only this clip, and can be undone. "3 hidden" by a list's name shows what was left out, and why.
- Settings → Browsing → Hidden tags: tags whose clips you never see online, kept the same as "Blocked tags" of your RedGifs account.
- Settings → Browsing → Dislikes → Judge clips: 400 clips to judge by eye, to see how often the picture check is right. Copy for training copies ids and answers only.
- Settings → Browsing → Full screen: when the buttons over a clip hide, whether Android's bar shows, and the name and tags.
- Settings → About and help → Battery used: time, processor, data and the phone's battery by activity, for 14 days. Kept on the phone; Copy to share it.

### Changed
- The buttons leave the clip after 2.5 seconds instead of 1.5, and a tap while they are hidden only brings them back.
- No full-screen button while Fill the screen is on, where it changed nothing.
- Back up as you save: new clips go up before the next file of a running backup or move, instead of after all of it.
- The app is about 15 MB instead of 8: the picture check's library.

[Details](https://github.com/tritnaha/redgrab/commit/e99f2a4)

## 13.123 (build 136) · 2026-12-26

### Added
- Turn, on wide clips: shows them sideways across the whole screen, also with the phone's rotation off. Tap it again or press Back to return.
- Online: filter by orientation: Any, Vertical or Horizontal. Clips of unknown shape are left out; EroMe and FikFap give none, so their lists stay whole.

### Changed
- Fill the screen: a wide clip is shown whole, across the full width.
- Fill the screen and full screen: a tap beside a clip no longer closes it; the sides change clips, whatever its shape.
- The buttons leave the clip after 1.5 seconds instead of 3, and fade faster.

[Details](https://github.com/tritnaha/redgrab/commit/411a349)

## 13.122 (build 135) · 2026-12-26

### Changed
- Fill the screen and full screen: the buttons and menus leave the clip after 3 seconds of playing.
- A tap in the middle brings them back and the next one pauses; the sides change clips without them.
- Full screen: black around the clip instead of the list behind it, and no button left in the corner.

### Fixed
- A tap on a clip that is still loading pauses it.

[Details](https://github.com/tritnaha/redgrab/commit/f9ed4e6)

## 13.121 (build 134) · 2026-12-25

### Added
- Pick clips → Remove from phone, keep in cloud: each leaves the phone once Elgiganten Cloud confirms the same checksum.
- Settings → Library → Space → Cloud only: free up the phone with every saved clip, or bring them all back.
- Clips that are in the cloud only play from there; Save to phone brings one back as it was.
- Mode, at the top of Settings: Phone, Phone with cloud backup, or Cloud only for new clips.
- Holding Save also offers phone only, cloud only, or both, for this clip.
- Pause and Resume for backups, encrypting and moves in progress, in Settings → Backup.
- Deleting clips: tick to delete them from Elgiganten Cloud too.
- "Cloud only" filter, a cloud mark on those clips, and their number under the title.

### Changed
- Play from the cloud says whether the clips it played were encrypted.

[Details](https://github.com/tritnaha/redgrab/commit/af25417)

## 13.120 (build 133) · 2026-12-24

### Added
- Settings → Backup → Encryption: a password of your own encrypts what goes to Elgiganten Cloud, names included.
- What is in the cloud already is uploaded again encrypted over Wi-Fi and checked, then the unencrypted copies go.
- rclone opens the encrypted folder with the same password, so your clips can be played without RedGrab.
- With a password, the cloud keeps your last 10 backups, one a day for 30 days and one a month for 12 months.
- Back up as you save pauses and asks when far fewer clips are here than in the last backup.

### Changed
- Nothing goes up to an encrypted folder from a phone that doesn't have its password.

[Details](https://github.com/tritnaha/redgrab/commit/cbf4f31)

## 13.119 (build 132) · 2026-12-24

### Added
- Back up as you save: a saved clip goes to Elgiganten Cloud at once, collections and settings minutes after a change.
- See what is backed up: a count in Settings → Backup, a "Cloud" filter, and a line in each clip's details.
- Edits remember their exact settings and the clip they were made from, also when they replaced it.
- Clip details → Get the original: brings back the clip an edit was made from, from the cloud or its site. The edit is kept.
- Settings → Backup → Upload edited files too: off keeps one original in the cloud and only the settings of its edits.

### Changed
- Back up as you save takes the place of the daily, weekly and monthly backups. If you had one of those on, it is on.
- A restore makes edits again from their original. A clip that was only made smaller comes back in its original size.
- A clip that changed on the phone goes beside the one in the cloud instead of replacing it.
- An imported folder keeps its name and sub-folders, each with a collection of its own.

[Details](https://github.com/tritnaha/redgrab/commit/d5132f0)

## 13.118 (build 131) · 2026-12-24

### Added
- Settings → Backup → Play from the cloud: plays a few backed-up clips straight from Elgiganten Cloud and measures it.
- Clip view: faint arrows at the sides show where a tap goes back or on, and fade after two seconds.

### Changed
- Clip view: the sound button lasts for every clip until the app is locked or restarted, not just until you close the clip.
- Automatic backups with "Wi-Fi only" off use mobile data whatever the size. Before, 2 GB or more waited for Wi-Fi.
- Backup and restore progress shows a percentage, with the count and the size on lines of their own.

### Fixed
- A second backup on the same day no longer replaces the first one: the time is part of its name.

[Details](https://github.com/tritnaha/redgrab/commit/007fd26)

## 13.117 (build 130) · 2026-12-24

### Added
- Settings → Backup: a page of its own with the last backup, back up, restore, Elgiganten Cloud and automatic backups.
- Last backup and last restore: complete or partial, with files or links only, how many files, and which ones failed and why.
- Checksums: every file is compared with Elgiganten Cloud's own after a backup, and checked again when it is restored.
- Backups to a file are read back after writing, and every file in them is checked.
- Choose the folder in Elgiganten Cloud that backups are saved to, and the folder and backup to restore from.
- Automatic backups to Elgiganten Cloud: daily, weekly or monthly, with files or links only, over Wi-Fi only if you like.
- Wi-Fi only is proposed when 2 GB or more is to be sent; automatic backups that large always wait for it.

### Changed
- Backups and restores go on with the screen locked or the app closed, and pick up where they were after a lost connection.
- A file that can't be read, sent or restored no longer stops the rest: it is named, and the next backup tries it again.

[Details](https://github.com/tritnaha/redgrab/commit/dbc2500)

## 13.116 (build 129) · 2026-12-22

### Fixed
- Editor: the picture no longer freezes while you trim. The player isn't put through effects when there is no look.
- Editor: a player that stops with an error starts again where it was, with or without a look.

[Details](https://github.com/tritnaha/redgrab/commit/ba94e12)

## 13.115 (build 128) · 2026-12-22

### Fixed
- Elgiganten Cloud: a backup no longer stops with "gave no upload address"; files go to the address the service names.
- Clear finds what a backup cut short left even after the app was closed, and says so when something couldn't be removed.

### Added
- Settings → Backup → Delete file: pick a backup file, see its size and whether it is complete, and delete it.

[Details](https://github.com/tritnaha/redgrab/commit/a65dee1)

## 13.114 (build 127) · 2026-12-22

### Changed
- Elgiganten Cloud: files go up one by one, straight from the save folder, with no copy on the phone; ones already there are skipped.
- Restoring from Elgiganten Cloud puts each file straight into the save folder. Backups made by 13.113 still restore.

### Added
- Settings → Backup: what a backup or restore cut short left on the phone is shown, with Clear.

[Details](https://github.com/tritnaha/redgrab/commit/7a75235)

## 13.113 (build 126) · 2026-12-22

### Added
- Backup to Elgiganten Cloud (Sweden): sign in on its own page in Settings → Storage, then back up there, links only or with files.
- Restore from Elgiganten Cloud: lists the backups there; the one you pick is fetched and restored as a file backup is.

[Details](https://github.com/tritnaha/redgrab/commit/a67e99b)

## 13.111 (build 124) · 2026-12-19

### Added
- Backup in Settings → Storage: one file with your clips' links, collections, history, settings and follows. Optionally every saved file too.
- Restore adds what is missing and never replaces. Clips without a file on the phone are listed online, to download later.
- Troubleshooting → Data used: what the app downloaded, as lists and pages, pictures and clips. The log notes each sync's share.

### Fixed
- RedGifs sign-in: where the log-in page shows no name field, the app presses the site's account icon itself, then fills in your name.

[Details](https://github.com/tritnaha/redgrab/commit/d80f5d5)

## 13.109 (build 122) · 2026-12-15

### Added
- Make smaller: under the levels, the clips it would convert, by what each frees or by size. Untick any, or pick the top 10, 25 or 50.

### Changed
- Make smaller remembers what it read of each file. The next time, it reads only new files and files that changed.

[Details](https://github.com/tritnaha/redgrab/commit/52771a4)

## 13.107 (build 120) · 2026-12-14

### Changed
- RedGifs sign-in, renewed in the background: its page is now drawn where nobody sees it, as the sign-in screen's page is drawn.
- Not known yet: whether that ends the cases where only the sign-in screen could renew. The next expiry will show.
- Activity log: after a renewal, what the hidden page and the sign-in screen asked of RedGifs, in shapes and counts only.

[Details](https://github.com/tritnaha/redgrab/commit/3ad3686)

## 13.105 (build 118) · 2026-12-14

### Fixed
- RedGifs sign-in: your name is in the log-in form even if you never typed it there. It is taken from your session.
- RedGifs sign-in: with your name filled in, the app sends the form. A browser RedGifs still knows is signed in without a touch.
- RedGifs sign-in: the log-in form comes after 30 seconds instead of 15. Renewing by itself took the site up to 15.

### Changed
- The code RedGifs emails, and any check it puts up, stay yours. The activity log says whether the form was sent or left to you.

[Details](https://github.com/tritnaha/redgrab/commit/5f0b543)

## 13.103 (build 116) · 2026-12-14

### Added
- Settings → Privacy → "Quick blurred copies (trial)": the blur goes in front of the clip, which is copied instead of encoded again.
- With it on, a blurred copy is 0.2 s longer and keeps the clip's own first moments. A clip it can't do is made the old way.

### Changed
- The activity log says how long each copy for sharing took, with the clip's size and length, and which way it was made.

[Details](https://github.com/tritnaha/redgrab/commit/d149335)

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

## 13.99 (build 112) · 2026-12-13

### Added
- "Remember this choice" on the question that asks where a RedGifs video is saved: ticked, it is not asked again.
- Settings → Library → Downloads → "Save RedGifs videos to": Ask every time, Phone or Online only. It shows and changes the same choice.
- Holding Save still asks, with the tick showing what is remembered; answering without the tick asks every time again.

### Fixed
- Following a creator reaches the RedGifs account again: the site answered 400 "error parsing json" and only the app kept it.

[Details](https://github.com/tritnaha/redgrab/commit/d4fae81)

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

## 13.95 (build 108) · 2026-12-13

### Added
- A niche's list has a button in its top bar to follow or unfollow the niche, and the bar says "Following" when you do.
- In the clip view every RedGifs niche has "Follow" or "Following" on it: a tap follows or unfollows the niche on RedGifs.
- The clip view names the niche of the list the clip was opened from, first among its niches.

### Changed
- The row at the head of a niche's list names the niche.
- Following a niche from an open clip leaves "Following" where it was; its next pages take the niche in.

[Details](https://github.com/tritnaha/redgrab/commit/2e6c72c)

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

## 13.91 (build 104) · 2026-12-12

### Added
- Clips can be sent to Subtrackt: a RedGifs video goes as its link, anything else as the file as it is.
- The send question offers "Subtrackt" beside WhatsApp once the Subtrackt on the phone takes what would go.

[Details](https://github.com/tritnaha/redgrab/commit/5ddac79)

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

## 13.85 (build 98) · 2026-12-12

### Changed
- A full phone pauses the downloads: the clips stay queued, and "Resume" carries on once there is room. Before, each one failed.
- "Still online?" under Settings → Library → Space is called "Removed online". The filter has the same name, with "Not removed".

[Details](https://github.com/tritnaha/redgrab/commit/b4f8f94)

## 13.83 (build 96) · 2026-12-12

### Added
- What the library takes on the phone is said above the Saved list and under Settings → Library → Space; a clip's size is in its details.
- Filters has "File size" (10, 25, 50, 100 MB and more), and the order can be "Largest file" or "Smallest file".
- "Still online?", also there, asks each saved clip's site whether it still has the clip. It can be stopped and carried on.
- A clip its site has deleted says "Only on this phone" in its details; Filters has "Online" to list those, the rest, or the unchecked.
- "Compare formats", also there, tries every video format the phone can make on your 3 largest videos.
- It measures size, time and how close the picture stays, and replaces nothing. "Copy" takes the results as text.

[Details](https://github.com/tritnaha/redgrab/commit/6604646)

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

## 13.79 (build 92) · 2026-12-08

### Added
- Statistics, in the Saved tab's menu (⋮): the clips you viewed most and shared most, and a history of what you opened and sent.
- Viewed and Shared are for the last 7 days, the last 30 days or all of it; a tap on a clip opens it.
- Views were already counted since 13.63 and show under All from the start; shares and the history count from this version on.
- Kept on this phone for a year. Settings → Privacy → Seen clips and statistics → Forget clears it.
- Nothing is counted in SFW mode, and Statistics isn't offered there.

[Details](https://github.com/tritnaha/redgrab/commit/81cb9ea)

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

## 13.75 (build 88) · 2026-12-08

### Fixed
- RedGifs sign-in: the name you log in with is remembered and filled in when RedGifs asks you to log in again.
- RedGifs sign-in: when RedGifs no longer knows you, "Renew" opens its log-in form by itself after fifteen seconds.
- RedGifs sign-in: a new sign-in starts on the log-in form, and the screen closes by itself once you're in.
- RedGifs sign-in: renewing opens RedGifs as the browser the login was made in (the login is tied to it).
- Online: a RedGifs list that stopped with the session run out shows "Renew", whatever RedGifs answered.
- Activity log: a sign-in notes what the login is made of, in names only.

[Details](https://github.com/tritnaha/redgrab/commit/48de3a6)

## 13.73 (build 86) · 2026-12-07

### Fixed
- RedGifs sign-in: renewing out of sight now also reads the token the site keeps, as "Renew session" in Settings does.
- RedGifs sign-in: also renewed every few hours in the background, not only when the app is opened.
- Online: a list that stopped because the session expired shows "Renew" (as Settings does), not "Try again".
- Online: after renewing, the list that had stopped loads on by itself.
- Sync you start yourself tries to renew the session again, even right after a failed try.
- Activity log: a renewal that failed says in numbers what the site gave.

[Details](https://github.com/tritnaha/redgrab/commit/072aee3)

## 13.71 (build 84) · 2026-12-05

### Added
- "Suggested" where a RedGifs list ends: up to twelve clips by the list's own tags and niches and by what you like.
- Suggested leaves out the list's own clips and puts what you saved or have seen last. "Discover" beside it opens that feed.
- Settings → Browsing → Online filter: "Suggestions where a list ends". On to begin with.

### Fixed
- Online, back from the clip view: the list comes back to the row of the clip you left (it could be the row below).

[Details](https://github.com/tritnaha/redgrab/commit/f5e6f57)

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

## 13.67 (build 80) · 2026-12-03

### Added
- Three layouts for the lists: Classic, Compact and Open. Under "View" in a list's menu, and in Settings → Appearance.
- Compact: search is an icon in the bar, and feeds, order and filters share one row above the clips.
- Open: only the bar above the clips. Its title opens site, feed, order and filters; search and SFW float at the bottom.
- "Controls" and "Search" under "View" set each part on its own, for a mix of the three.

[Details](https://github.com/tritnaha/redgrab/commit/0386ca5)

## 13.65 (build 78) · 2026-12-03

### Changed
- Saved clips show their length and one mark. HD, SD and "no sound" are in the clip's details.
- Settings: the text under each setting is one line.
- Settings → Privacy: the speaker volume limit shows its value beside the slider.
- The dot on clips that are new to you is smaller and less bright.
- Editor: the strip of the clip's pictures is taller, and its pictures are sharper.

[Details](https://github.com/tritnaha/redgrab/commit/a7b5c7e)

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

## 13.57 (build 70) · 2026-12-02

### Changed
- RedGifs: the niches you follow are one chip, "Niches · N", in the row of feeds. It opens a list with a search box.
- The tags you follow are a chip of their own, "Tags · N", with the same kind of list.
- Both lists are A to Z and narrow as you type; what is open now is marked. A tap opens a niche or tag.
- The two sideways rows of followed niches and tags are gone from the top of the list.

[Details](https://github.com/tritnaha/redgrab/commit/55bb101)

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

## 13.53 (build 66) · 2026-12-02

### Changed
- A tag, niche or creator tapped in the clip view opens on the clip's site, also for a saved clip opened from the Saved tab.
- Without a connection, in SFW mode or when not signed in to the site, it opens your own clips of it, as before.
- Online tab: the search box and the row of feeds come back with the bar on any scroll up, without going to the top.
- "N hidden by filter" is in the line under the Online tab's title instead of a row of its own; a tap opens the filter.

### Added
- The crop frame says its size and place to a screen reader.

[Details](https://github.com/tritnaha/redgrab/commit/c1abe71)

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

## 13.47 (build 60) · 2026-12-01

### Changed
- The GitHub token is gone: its field under Troubleshooting, "Send to GitHub" in "Report a problem", and the code behind both.
- "Report a problem" still gathers the details and the log, with sign-ins removed, and copies them.
- A token that was stored is deleted from the phone.

[Details](https://github.com/tritnaha/redgrab/commit/5d44d5d)

## 13.44 (build 57) · 2026-12-01

### Changed
- 4chan: full-size previews are on for every connection unless you switch them off, and are made larger (1080 pixels).
- Reddit: sharper previews (640 pixels wide instead of 320).
- A page loaded in the last ten minutes is shown again without asking the site: after a filter chip, a return to a feed, or reopening the app.
- "Refresh" in the online view's menu asks the site again.

[Details](https://github.com/tritnaha/redgrab/commit/4e886af)

## 13.42 (build 55) · 2026-12-01

### Added
- Online: a "Videos only" chip in the filter row, for every site. It leaves out GIFs and still pictures and keeps videos and WebP.

### Fixed
- 4chan: a full-size preview of a GIF could be kept larger than the 720 pixels previews are made at.

[Details](https://github.com/tritnaha/redgrab/commit/ac96606)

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

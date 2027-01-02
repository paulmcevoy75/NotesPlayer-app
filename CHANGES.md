# NotesPlayer 7.3 (build 91)

- **Month by Month** (Settings › History): a list for every month of each album you heard all the way through and each single track,
  with how many times. It includes what you've already listened to, and a month can be copied or shared. Hold an album for its own count.
- In History, the first song of an album you heard in full no longer also shows up by itself.
- **No more jumping around in a song**: pressing the middle of the wheel, or a thumb resting on it, could move the song by 15 seconds
  or more, even while paused. Now only a real turn does.
- **Long tracks start at the beginning when an album reaches them**. They only carry on where you stopped when you go to them yourself.
- The phone is kept awake for the music while the screen is off, so the sound shouldn't drop out.

# NotesPlayer 7.2 (build 90)

- **Updates from inside the app**: once a day it looks on GitHub for a newer version and offers it. Press **Update Now** and
  Android's own install screen opens; everything you have stays. Settings › Interface & About has **Check for Updates** and a switch.
- **Music downloaded from YouTube**: when a file still says which video it came from, its real title and artist are read from YouTube.
- **YouTube playlists are searched** as soon as iTunes and MusicBrainz have no sure match, with your own free key
  (Settings › Tags & Library › YouTube Key). A playlist only counts when its songs fit yours by name and to the second.
  Google allows 100 searches a day; the rest goes on the next day.
- **Lock Mode opens on its albums and playlists** instead of the artists.
- What wasn't found before is tried once more.

# NotesPlayer 7.1 (build 89)

- **Liner notes are back**: press ⓘ on an album or a song for who plays what, where and when it was recorded, who wrote it,
  and the story of the album and the artist from Wikipedia. Not every album has all of it online.
- They're looked up the first time you open them, kept on the phone, and then open without a connection.
- They only add something to read: names, tags and track order stay as they are.
- Discogs is only asked when you add your own free token, because it no longer answers without one.

# NotesPlayer 7.0 (build 88)

- **Albums downloaded from YouTube** are found by their songs' names and exact lengths, whatever the folder is called.
- The person who uploaded a video is no longer taken for its artist when the file is named "Artist - Song".
- **Unknown Artist opens as a list** of its albums and songs, and nothing plays until you choose.
- **Name an artist and it moves there at once**, and the app asks **Follow Up on the Hint?** to find the real track.
- **Videos can be named too**: hold one › Edit Title & Artist, or Edit Tags. It's kept in the app, since videos can't hold tags.
- Naming the album of one song no longer renames the whole album it was in.
- What wasn't found before is tried once more.

# NotesPlayer 6.9.1 (build 87)

- **Open source**: the code is public under the GPL v3, at github.com/paulmcevoy75/NotesPlayer-app.
- The contact is now that page instead of an email address, and no AcoustID key is built in.

# NotesPlayer 6.9 (build 86)

- **Everything is free**: the paid version, its limits and Google Play's payment part are gone.
- **A small tip card**: shows after five different days of listening, and only when nothing is playing or recording.
  **Maybe later** hides it for two weeks, and it can be turned off for good. A tip unlocks nothing.
- **Support NotesPlayer** (Settings › Interface & About) opens the same thing any time.

# NotesPlayer 6.8 (build 85)

- **Much faster lookups**: albums and songs are looked up on Apple's iTunes Search first, usually in a second or two.
  MusicBrainz, which is often too busy to answer, is only asked when iTunes doesn't surely have it. Apple allows about 20
  requests a minute, so a long list goes at roughly 9 albums a minute. Only names, order and lengths are used, no covers.
- Albums that weren't found before, and albums whose order wasn't settled, get one more try.
- **Tag This** (hold an album or song under Unknown Artist): type the artist, album, title and year yourself. It shows at
  once, and then **Look for This** searches online with what you typed.
- **Videos keep their track order** (Ace, Nighthawks at the Diner): the order is kept in the app, since videos can't hold tags.
- "Mono Version" and guests ("ft. …") in song names no longer hide an album (Milestones), and one album that gets no
  answer can't hold up the others each time the app opens.

# NotesPlayer 6.7 (build 84)

- **Albums are found faster and more often**: a search now needs every word of the album's name ("Miles Davis Milestones"
  used to drown in albums called "Miles Davis") and stops at the first clear match. When MusicBrainz is busy the album is
  tried again next time instead of counting as not found; albums given up on before get another try.
- **Track order**: approving a match keeps its order in the app straight away. Albums with missing or repeated track
  numbers are put in the order of their online track list, only on a sure match. Again any time: Settings › Organization ›
  Recheck Track Order.
- **Not This One – Look Further** searches more widely when the last match shown is wrong.
- **Find Duplicates** (Settings › Organization): identical files, with the extra ones ticked, and the same song in
  different files, not ticked. One copy always stays and takes over in playlists and favorites.
- **Shuffle** is below all the albums on an artist's screen.

# NotesPlayer 6.6 (build 83)

- **The Genius of Django in order**: all 21 discs and 383 songs under Django Reinhardt, in the booklet's order. Songs
  whose original files had been copied back were still treated as changed by the old tagging, so their tags were ignored
  and the discs came out shuffled. Files last changed before 2026 now always use their own tags.
- **Each disc shows its title** from the booklet ("The Genius of Django 10 – Douce Ambiance (1940–1943)"). Other
  numbered sets take the disc titles from their folders' names.
- **Steadier track order** everywhere: a disc number on only some songs, or missing or repeated track numbers, no longer
  shuffle an album when the track numbers or file names make the order clear.
- **Lock Mode lists albums**: press one to open it, hold it to take it out. Only songs added on their own are listed as songs.

# NotesPlayer 6.5.2 (build 82)

- **Delete from your phone** by holding an album (Delete Album…) or a video (Delete Video…). Songs and folders
  already had it. It asks twice, then Android asks too. Not while Lock Mode is on.
- **Delete several videos at once**: hold a video › Select Several…, then press the others (or Select All Here);
  Delete N Selected… or the red Delete bar at the bottom.
- **History: whole albums count again.** Only albums with an online release id were counted, and since 6.3 none
  have one. Now any album of 3 songs or more counts once every song has been heard to the end.
- **History: one row per album.** Songs heard one after another from the same album show as the album
  ("7 of 9 songs"), not a row per song.
- **The blue dots stay** after you've heard a whole album, until you hear one of its songs again.

# NotesPlayer 6.5.1 (build 81)

- **Every artist on a song** shows in the album's song list when it's more than the album's artist ("Django
  Reinhardt, Stephane Grappelli · 3:12" on a Django Reinhardt album). The album stays under its one artist.
- **Bigger second line** under menu rows (artist, length, details): 11.5 → 13.

# NotesPlayer 6.5 (build 80)

- **Lock Mode**: a playlist pinned at the top of Playlists. Hold an album (or a playlist) › Add to Lock Mode.
  Settings › Lock Mode locks the player to it for 15 minutes up to 4 weeks: until then only its songs exist –
  artists, albums, songs, search, shuffle and playlists show just those, and videos, voice memos, files opened from
  other apps and restoring a backup are off. It can't be turned off early; only reinstalling the app ends it.
- **Find Music Online, one by one**: each album's "Is This It?" screen opens as soon as that album is found, and
  Apply moves it to its artist straight away. The tags still go into the files together at the end (Android asks
  once). Loose songs and videos come a dozen at a time as they're found.
- **A running list** in Settings › Organization of everything Find Music Online does: looking up, found, applied,
  skipped, not found, saving.

# NotesPlayer 6.4.1 (build 79)

- **Find Music Online runs by itself**: when the app opens, everything new with no artist is looked up quietly in the
  background, then you're asked once ("Found Online – Check Them Now / Later") and see the usual review screens.
  What isn't found, or what you skip, isn't looked up again automatically (the button in Organization still tries).
- **No more guessed compilations**: an album whose songs each name a different artist (Miles Smiles, with its
  composers in the artist tags) is only Various Artists when the files say it's a compilation. Otherwise it's
  unknown, so Find Music Online looks it up.

# NotesPlayer 6.4 (build 78)

**Finding what has no tags** (steps 2, 4 and 5 of TAGGING_PLAN.md).
- **Find Music Online** (Settings › Organization): albums, loose songs and videos that nothing names an artist for
  are looked up on MusicBrainz by their folder and file names. Nothing changes until you approve it.
  - **Albums**: one "Is This It?" screen per album – artist, album, year and every song's new title and number.
    Apply, Not This One (next match), Skip or Stop. The folder name is read even when artist and album run together
    ("Kurt Rosenwinkel Trio Angels Around"); song names, lengths and the number of songs pick the right release.
  - **Loose songs and videos**: a dozen to an "Are These Right?" screen, each ticked; untick any that are wrong.
    A song needs both its artist and its title in the file name (and the right length) – a title alone never
    decides who it's by. Albums that aren't found are tried song by song.
  - Everything you approve is written into the files at the end: Android asks once. Videos can't hold tags, so
    their names are kept in the app.
  - Also in the menus: Find This Album / Song / Video Online.
- **Live & Videos**: an artist's videos are listed under that name; videos keep their own titles ("Live at …").
- **A box set's discs stay under one artist** (The Genius of Django): numbered disc folders follow the artist most
  discs name, even when a disc is tagged "Django Reinhardt, Stephane Grappelli" or with the set's own name.
- **One artist's album marked as a compilation** (Miles in the Sky, Blow by Blow) stays under that artist.

# NotesPlayer 6.3 (build 77)

**Tagging starts again from scratch** (step 1 of TAGGING_PLAN.md). The old identifying engine is gone.
- **Your library comes from your files' own tags and folders only.** One folder is one album ("CD 1" / "CD 2" folders
  join the album above). Your tags win. Songs play in the order of their track numbers, then the numbers at the start
  of the file names, then the file names. Nothing is renumbered.
- **Why Here?** (hold a song or an album): where its name, artist and position came from.
- **A clean start**: everything the old engine found, guessed or renamed is forgotten (your own name edits too).
  Playlists, favorites, history, notes, PDFs and settings stay.
- **Put Back Original Tags**: asked once when 6.3 first opens, and in Settings › Organization. Files the old engine
  changed get their own tags back; until then their tags are ignored.
- Gone for now: Identify, Check My Guesses, Dig Deeper, Find & Fix, Rebuild, Identify in the Background, YouTube
  lookups. Online lookups (with a review screen), video songs, Live & Videos, the Django booklet and listening come
  back one step at a time.
- Liner notes are empty until online lookups return.

# NotesPlayer 6.2.4 (build 76)

- **An album folder stays one album when guests come and go**: songs credited "Django Reinhardt", "Django Reinhardt
  & Stéphane Grappelli", "… avec Stéphane Grappelli" or "Quintette du Hot Club de France" stay together as one
  album under Django Reinhardt – no more "Various Artists", "Unknown Artist" or a split into Singles. This works
  with or without an album tag. Use Rebuild from Zero to refile them.

# NotesPlayer 6.2.3 (build 75)

- "<Artist> With…" only lists songs with someone else that aren't already on the artist's own albums (Django's
  records with Grappelli). Guests on an artist's own albums – Melissa Aldana's Crash Trio, Cécile McLorin Salvant,
  Linda May Han Oh – no longer show up there as if the album were split.

# NotesPlayer 6.2.2 (build 74)

- The play/pause key is blue only while music is playing; white when paused or after leaving the recorder, so
  pressing it to play turns it blue again.

# NotesPlayer 6.2.1 (build 73)

- Organization: The Genius of Django Booklet is no longer the first line – it's further down, next to Rebuild,
  and disappears once the booklet has been loaded.

# NotesPlayer 6.2 (build 72)

- **Albums filed under the right artist before they're identified**: an artist tag that's only the album's name
  (downloaders often copy the playlist's name into it) gives way to the artist the file names spell out, and a
  guess that's only the folder's name is never used as an artist – THE SLOW RUSH and its B-sides go under Tame
  Impala. Self-titled albums keep their artist. Checked by automatic tests built from those real folders.
- **Identify Now** (hold a folder or album): that folder is identified next, ahead of everything else, even in the
  middle of a long job.
- **The Genius of Django goes last** when many folders are identified, so its 20 discs don't hold up the rest.
- **Settings shows what it's working on** (top line while identifying: folder, step, how far).
- **Identify in the Background** (Settings › Identifying & Tags, asks first): keeps going with the screen off while
  the phone is plugged in, with a notification showing the folder; unplugging stops it.
- **Slow-downer**: turning the wheel after Reset Start / Reset End no longer stops the sound after every click and
  replays snippets – it plays at half speed while you turn and carries on playing when you stop. The waveform
  starts where the song is, so it shows within a second or so.
- Security check of the code and every library (PLAY_STORE.md › 9): nothing suspicious.

# NotesPlayer 6.1.1 (build 70)

- A folder whose files are named "Artist - Song" (most YouTube downloads) is filed under that artist before
  anything is identified, instead of a guess from the folder's name: "THE SLOW RUSH B-SIDES & REMIXES" goes under
  Tame Impala, not an artist called "THE SLOW RUSH". (Display only – identification is unchanged.)

# NotesPlayer 6.1 (build 69)

**Tagging is back to how it worked before 6.0** (the identification of 5.6–5.9.3), as the starting point to improve
from. 6.0 and 6.0.1 are undone: no "one album per folder" re-numbering (it scrambled the order of albums like
Dijon's *Absolutely*), no Check These Albums, no automatic tag writing, no automatic identifying, no video filter.
Everything else since then stays (smooth wheel, menus, History, PDFs…).

- **Rebuild from Zero** replaces the two rebuild choices: forgets every album and artist NotesPlayer found or
  renamed – including song names and artists it took from YouTube, which a rebuild used to keep (that's why wrong
  artists and albums came straight back) – and its saved MusicBrainz answers, puts the files' original tags back
  where it had changed them, and identifies everything again using the files' own tags as clues.
- The old "Rebuild, ignoring all tags" is gone: it switched *Trust Existing Tags* off for good, which made every
  later identification slower and worse. Rebuild from Zero switches it back on.

# NotesPlayer 5.9.3 (build 66)

- Main menu: plain "Favorites" (no star); Recently Played and Newly Added without the explanation lines.
- Albums: just the blue dots – no "played 2×" on songs and no "heard all the way through" line. Both are still
  kept in History.

# NotesPlayer 5.9.2 (build 65)

- **The wheel is smooth again.** Wheel Check found it: every time the knob moved, the whole phone screen was
  redrawn – including the skin's body texture, which for carbon fibre is about 50,000 little shaded squares, so
  the screen only managed two or three pictures a second. The texture is now drawn once and kept as a picture,
  and the knob and keys redraw on their own.

# NotesPlayer 5.9.1 (build 64)

- **Wheel stutter**: the screen could freeze for a moment and then jump ahead while NotesPlayer was saving what it
  found in the background – the library (and the menu on screen) was rebuilt after every single change. Now it's
  rebuilt once things settle.
- **Wheel Check** (Settings › Interface & About): if the wheel still stutters, tap it, turn the wheel up and down
  for 15 seconds, and send the report – it shows exactly what was holding up the screen.

# NotesPlayer 5.9 (build 63)

Nothing new to see in the app – this one tidies the code underneath, so it's easier to change without breaking
things.
- The 3,900-line `AppViewModel.kt` is split by feature: `AppViewModel.kt` (the app's state, 885 lines),
  `Navigation.kt` (screens and menu rows), `Menus.kt`, `VmPlayback.kt`, `VmFiles.kt`, `VmOrganization.kt`,
  `VmListening.kt`, `VmSlowDowner.kt`, `VmPdfs.kt`, `VmRecorder.kt`, `VmPro.kt` (README › Project layout).
  Every function moved unchanged.
- **Automatic checks** (`app/src/test`): how artist shelves, folder names, credits, groups and compilations are
  read – the Melissa Aldana, Cécile McLorin Salvant, Kurt Rosenwinkel, 🎧 Wynton Marsalis cases among them. They run
  with every GitHub build, and a build that breaks one fails.
- Out-of-date drawing calls replaced (no more build warnings for them).

# NotesPlayer 5.8.4 (build 62)

- **Smoother, quicker wheel**: the phone build is now a full-speed build (5.8.3 was a "debuggable" test build,
  which runs the screen much more slowly). Pro stays on in your own build.
- **History** moved from the main menu into Settings (second line, under Organization).
- **Shuffle All Songs** is hidden from the main menu unless you turn it on: Settings › Playback › Shuffle All Songs.
- Builds now run on GitHub: every change is compiled there, and the phone-ready .apk comes out of it.

# NotesPlayer 5.8.3 (build 61)

- Build fix (5 errors in Root.kt and Screens.kt): the PDF double-tap zoom and the video slow-downer's
  waveform drag called two gesture functions by their full name, which Kotlin doesn't allow for this kind of
  function; they're imported now.

# NotesPlayer 5.8.2 (build 60)

- Build fix ("Cannot access AppCompatActivity"): the Open-Source Licenses screen is opened by name, and
  AndroidX AppCompat is added.

# NotesPlayer 5.8.1 (build 59)

- **Compilations, the iTunes / Apple Music way**: "Various Artists" in any spelling ("VA", "Various", "Varios
  Artistas"…) or the compilation flag keeps an album together with album artist *Various Artists*; compilations are
  under Music › Compilations instead of an artist called "Various Artists"; every song shows its own artist;
  everyone on a compilation is in Artists, with the compilations they're on and those songs in All Songs; MENU from
  a compilation's song goes back through Compilations.

# NotesPlayer 5.8 (build 58)

- **Recently Played** and **Newly Added** on the main menu (Newly Added replaces Music › Recently Added).
- **PDFs**: the Claude PDF reader is gone. Instead, hold an artist or album › **Load PDF…** to keep a PDF with
  it; the artist page and the album get a **PDFs** line, and PDFs open on the screen page by page (centre button:
  full screen, double tap to zoom). The Genius of Django booklet still files its notes with every song of the set
  and is now also kept as a PDF with every album of the set. (No Claude key setting any more.)
- **Discogs in the liner notes**: the release's own notes, label and catalogue number, format, styles, series,
  studios (recorded at, mastered at…), and the artist's biography with members and groups.
- **Compilations** stay one album under *Various Artists* (files that share an album tag, say "Various Artists",
  or carry the compilation flag), with a Music › *Compilations* line; Save Tags writes the compilation flag.
- **Unknown Artist cleanup**: folders named "<artist> <album>" without a dash go under a known artist
  (Kurt Rosenwinkel Trio Angels Around → Kurt Rosenwinkel; Pablo Held Trio feat Nelson Veras → Pablo Held);
  voice memos are no longer an "album" there, and your music recordings are under *My Recordings*.
- **YouTube downloads**: emoji (the 🎧 on the Wynton Marsalis album), "Full Album", "Official Audio",
  "Remastered 2009" and similar are taken out of folder and file names, which also helps matching.
- **"Django Reinhardt With…"** lists each group once, however it's spelled; "avec Stéphane Grappelli" counts as Grappelli.
- **Voice memos**: hold one to select it, press others to add them; Delete / Cancel bar along the bottom.
  While a memo plays, the wheel moves through the recording. Shuffle All Songs leaves memos and recordings out.
- INSTALL.md: step-by-step install directions.

# NotesPlayer 5.7.2 (build 57)

- Build fix: the project pins Gradle 8.14.3 (the newest Gradle 8). Android Studio had built it with Gradle 9.6,
  which the Android Gradle Plugin 8.x can't run on ("…InternalProblems, a Gradle internal API that was removed").
  The README's Build section says what to check if it happens again. No changes to the app itself.

# NotesPlayer 5.7.1 (build 56)

- **Albums stay together**: a song in an album folder that was matched to a different release (the same tune
  on another album – e.g. Melissa Aldana & Crash Trio tracks that went to "Melissa Aldana with Cécile McLorin
  Salvant") now stays in its folder's album, and Save Tags writes that album and album artist into it. An album
  folder whose songs were matched to several releases stays one album. Only catch-all folders (Music,
  Download…) are split up by artist.
- "Leader with Guest" / "feat." credits go on the leader's shelf (duos like "Milt Jackson & John Coltrane" keep their own).
- New `STORE_LISTING.md`: app name, descriptions, release notes, the full feature list for ads, pitches and
  screenshot captions – updated with every build. `PLAY_STORE.md` now points to it and has a section on the
  AcoustID options.

# NotesPlayer 5.7 (build 55) – what changed since 5.6

## Google Play requirements
- Targets Android 16 (API 36); build tools updated (Android Gradle Plugin 8.9.1). Needs Android Studio Meerkat or newer.
- Google Play Billing Library 8 (version 7 is no longer accepted for uploads).
- Release builds are signed with your own upload key (keystore.properties or the Generate Signed Bundle wizard), never the debug key.
- Photos permission (READ_MEDIA_IMAGES) removed – it was only used to add up photo sizes in Storage and Play would reject it.
- YouTube is only searched through the official API with your own key (reading YouTube's pages is against its terms and Play policy).
- New: Open-Source Licenses screen, Credits & Data Sources (incl. "Data provided by Discogs"), and an in-app Privacy summary. Library licence files are no longer stripped out of the app.
- PLAY_STORE.md (checklist, store text, Data safety answers, declarations) and PRIVACY_POLICY.md added.

## Bugs fixed
- **Wrong artist shelf (e.g. "Melissa Aldana 27 Harmonic")**: a folder name with numbers in it was taken as the artist, and folder-name guesses beat the files' own Artist / Album Artist tags. Now: what you typed › the identified album › the files' tags › folder-name guesses, and a name never runs into numbers.
- **Tags you edited were ignored** if NotesPlayer had saved tags to those files before. Your own Edit Tags / Tag All Songs values now always count. Tagging a folder with an artist sets the album artist too, so the album moves right away.
- "Melissa Aldana & Crash Trio" (a leader and her named group) now sits on the leader's shelf.
- **Voice memo "saved but didn't show up"**: a ● recording with background music was classed as *music* and filed under Music › Recordings, not Voice Memos. Short recordings with a fair amount of talking are memos now; the message (and the top of both lists) says where it went; Settings › *Record Key Makes* can force voice memos. If saving ever fails, the raw recording is still put in the library.
- Play All videos kept showing the first video's title.
- Saving tags could leave a song cut short if the phone ran out of space or the app was closed mid-write; the original is now kept and put back on any failure, and free space is checked first.
- The recording service could crash the app if Android refused the microphone (no permission / in the background).
- "Make It an Audio File" failed for videos in Movies/ or Download/ (Android only allows audio under Music/…); the new file now goes under Music/ there, and half-written files are cleaned up.
- A backup file could switch Pro on (or reset the free counts) on someone else's phone.
- Requests made before the player connected could be dropped (only the last was kept).
- Long-press menus were kept in memory forever.
- The start-up file-number check rewrote its map on every launch; now only when something changed.

## New
- **Two rows of keys** on every skin: ⏮ ◀◀ ⏯ ▶▶ ⏭ on top; MENU, repeat (all / one), shuffle, slow-downer, ★ below. The ★ is filled only for favorites (a white outline otherwise).
- **When an Album Ends**: stop (default), repeat the album, play the artist's next album, or play your favorites.
- **History**: day by day, play counts and "since when", ★ for albums heard all the way through (real releases only); copy/share 2 months or everything (kept up to 3 years, about 1–2 MB a year).
- **Album progress dots**, opening on the first unheard song, ★ credit when an album is finished.
- **Resume Long Tracks** (over 7 minutes) – Settings › Playback.
- **Recently Added** (Music menu).
- The playing song stays highlighted in its album until you turn the wheel, and its full name shows under the album title.
- **Annotate**: hold the wheel in Now Playing, press ●, speak; the words are added at that moment of the song (one notes file per song, always in song order). Also in Song Info, Music › Songs with Notes, and Documents › NotesPlayer › Annotations.
- **Slow-downer**: Reset Start / Reset End with half-speed jogging; section markers make lettered sections (A, B, C…) – press a box to loop one.
- **Video slow-downer**: on the small screen too; full screen, the controls stay until a short tap hides them (tap again to bring them back); no wheel over the picture when sideways; drag the waveform to move.
- Turning the knob during a video shows a timeline.
- **Visualizer** on/off, and new styles: Kandinsky, Strings, Fractal Tree (plus the Kaleidoscope).
- **Sharing** sends files ("Artist - Title.mp3") with full tags and cover, as documents rather than voice notes.
- Organization moved from the main menu into Settings (first line). Shuffle removed from the hold menus.
- Artists who only have videos (and "Singles" made only of videos) are left out of the music lists – they're in Videos.

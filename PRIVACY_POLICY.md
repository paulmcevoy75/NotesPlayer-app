# NotesPlayer – Privacy Policy

*Last updated: December 30, 2026*

NotesPlayer is a music player. It has no accounts, no advertising and no analytics, and its developer runs no
server: nothing you do in the app is sent to the developer.

## What stays on your phone

- Your music, videos, recordings and voice memos.
- Your listening history, play counts, favorites, playlists and spoken notes on songs.
- PDFs you attach to artists and albums (NotesPlayer keeps a copy; they are never sent anywhere).
- What NotesPlayer has found out about your music (identifications and liner notes).

All of this is kept in the app's private storage on your phone. It is included in Android's own backup to your
Google account if you have that turned on, and in backup files you choose to make. Uninstalling the app deletes
it. Settings › Playback › Clear Listening History deletes the history at any time.

Voice memos and spoken notes are turned into text by your phone's own speech recognizer, on the phone.

## What is sent, to whom, and why

To find out what your songs are and to write their liner notes, NotesPlayer sends a few things to these
services over encrypted connections (HTTPS):

| Service | What is sent | When |
|---|---|---|
| Apple iTunes Search (itunes.apple.com) | Song, album and artist names | When albums and songs are looked up online |
| MusicBrainz (musicbrainz.org) and the Cover Art Archive | Song, album and artist names; album IDs | When you identify music or open liner notes |
| AcoustID (acoustid.org) | An audio fingerprint – a short code describing the sound, not the sound itself | When you identify music by sound |
| Wikipedia (wikipedia.org) | Album, artist and song names | When you open liner notes |
| Discogs (discogs.com) | Album and artist names, Discogs release and artist IDs | Only if you add your own Discogs token: when you open liner notes, and to identify music |
| YouTube (googleapis.com) | Artist and song names | Only if you add your own YouTube Data API key |

These services receive your phone's internet address as part of any connection, and handle data under their
own privacy policies. NotesPlayer does not send them anything that identifies you.

## Tips

NotesPlayer is free and sells nothing. If you choose to leave a tip, it opens PayPal in your browser; PayPal handles it
under its own privacy policy. The app sends nothing and doesn't learn whether you tipped.

## Permissions

- **Music and audio, Videos**: to list and play your music and videos.
- **Microphone**: only when you press the record key, for recordings, voice memos and spoken notes.
- **Notifications**: playback controls, recording in progress, and "songs to check" after identifying.

NotesPlayer does not ask for your location, contacts, photos or any account.

## Children

NotesPlayer is not directed at children.

## Changes

If this policy changes, the new version will be posted at this address with a new date.

## Contact

Questions: open an issue at https://github.com/paulmcevoy75/NotesPlayer-app/issues

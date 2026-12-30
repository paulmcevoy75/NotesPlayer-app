# NotesPlayer

A free music player for Android with hardware-style controls: a big wheel, real keys, liner notes and practice tools.

- Plays the music and videos on your phone, sorted by their tags and folders
- Looks up badly named albums and songs online (iTunes Search, then MusicBrainz) and asks before it changes a file
- Liner notes from MusicBrainz, Wikipedia and Discogs, plus your own PDFs
- Speed & Loop: 25–200% speed at the same pitch, transpose, loops and section markers, for videos too
- Recorder and voice memos, written down on the phone (Android 13 or newer)
- Listening history, playlists, favorites, a duplicate finder and Lock Mode
- No account, no ads, no tracking, nothing to buy

No music is included. Bring your own.

## Download

Get the APK from the [Releases](../../releases/latest) page. It needs Android 8.0 or newer. Open it on the phone and allow
installing from this source if Android asks. Newer versions install over older ones and keep everything.

Online lookups and track order are still being improved, so check a match before you approve it.

## Support

If it's helping your playing, you can [leave a tip](https://paypal.me/paulmcevoyguitars). A tip unlocks nothing: everything is
already in the app.

Problems and ideas: [open an issue](../../issues).

## Build

You need JDK 17 or 21 and the Android SDK (API 36).

    ./gradlew testDebugUnitTest assemblePhone

The app is in `app/build/outputs/apk/phone`. It's signed with your own debug key, so it won't install over the one from
Releases. Back up first (Settings › Interface & About › Back Up to a File…), then uninstall that one.

## Privacy

See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) for what is looked up online and where it goes.

## License

Copyright (c) 2026 Paul McEvoy.

NotesPlayer is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. It comes
WITHOUT ANY WARRANTY. See [LICENSE](LICENSE) for the full terms, and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the
parts made by others.

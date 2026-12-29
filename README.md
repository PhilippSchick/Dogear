<img src="docs/logo.png" alt="Dogear logo" width="128">

# Dogear

Dogear is an Android app that remembers where you stopped in audiobooks on Spotify.
It finds audiobooks published as albums, saves your chapter and position for each book, and resumes
there, on the phone or from Android Auto. Playback itself stays in the Spotify app.

Dogear is an independent project and is not affiliated with or endorsed by Spotify.

## Features

- **Library:** keep several audiobooks, each with its own position and the progress of the whole book.
- **Chapters:** see which chapters are finished or started, mark them as finished yourself, and continue
  each one where you left off.
- **Listening in between:** play music in Spotify without losing your place in the book.
- **Player:** seek within the chapter, or use the notification to skip 15 seconds or a whole chapter.
- **Android Auto:** choose a book from your library, resume it and skip while driving.
- **Privacy:** no ads and no tracking. Your library and positions are stored on your phone.

Dogear finds only albums, not the audiobooks in Spotify's own audiobook section.

## Requirements

- Android 13 or later
- The Spotify app, installed and logged in with a Premium account
- A client ID from the [Spotify developer dashboard](https://developer.spotify.com/dashboard), your own
  or that of someone who has added you to their app

## Installing

Dogear is not in the Play Store. Download the APK from the
[releases page](https://github.com/PhilippSchick/Dogear/releases/latest). [Installing Dogear](docs/INSTALL.md) explains how to install the APK and
turn it on in Android Auto.

## Building

1. Download the Spotify App Remote SDK. It is not included in this repository because Spotify only
   allows distributing it as part of an app:

   ```shell
   curl -L --fail --create-dirs \
     -o app/libs/spotify-app-remote-release-0.8.0.aar \
     https://github.com/spotify/android-sdk/releases/download/v0.8.0-appremote_v2.1.0-auth/spotify-app-remote-release-0.8.0.aar
   ```

   Or download the file by hand from the
   [release page](https://github.com/spotify/android-sdk/releases/tag/v0.8.0-appremote_v2.1.0-auth)
   and put it in `app/libs/`.
2. Run `./gradlew assembleDebug`. The APK ends up in `app/build/outputs/apk/debug/`.
3. Install it and [get a client ID](docs/INSTALL.md#get-a-client-id). The app shows the SHA-1 fingerprint
   of the key it was signed with. Your own build has a different fingerprint than the published APK, so
   add it to your app in the dashboard as well.

No client ID is built into the APK. Sign every published APK with the same key, otherwise updates fail and
the fingerprint that users have registered no longer matches.

To try Android Auto without a car, use the
[Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu). Android Auto shows apps
that were not installed from the Play Store only after you turn on "Unknown sources" in its developer
settings.

## License

Copyright (C) 2026 Philipp Schick

Dogear is free software: you can redistribute it and/or modify it under the terms of the GNU General
Public License, version 3, as published by the Free Software Foundation, with the additional
permission below. It is distributed without any warranty. See [LICENSE](LICENSE) for details.

### Additional permission under GNU GPL version 3 section 7

If you modify this Program, or any covered work, by linking or combining it with the Spotify Android
SDK, including the Spotify App Remote library (or a modified version of that SDK), containing parts
covered by the terms of the Spotify Developer Terms, the licensors of this Program grant you
additional permission to convey the resulting work.

### Spotify SDK

The Spotify Android SDK is not part of Dogear and is not covered by this license. It is subject to
the [Spotify Developer Terms](https://developer.spotify.com/terms). Spotify's
[Developer Policy](https://developer.spotify.com/policy) also restricts commercial use of apps that
control Spotify playback.

The Spotify logo in `app/src/main/res/drawable/ic_spotify_logo.xml` is a trademark of Spotify AB and is
not covered by this license either. It is used to attribute content as required by Spotify's
[design guidelines](https://developer.spotify.com/documentation/design).

## Contributing

[Architecture](docs/ARCHITECTURE.md) gives an overview of the code.

Contributions are welcome. By submitting one, you agree to license it under the GNU GPL version 3
with the additional permission above.

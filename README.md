# Aether Android

A native Android music player for the [Aether server](https://github.com/aether-music-player/aether-server).

- Browse your library, playlists, genres, radio and wishlist, laid out like Aether's mobile web UI.
- Play in the background, with controls on the lock screen, in the notification and on headsets.
- Keep listening without a connection: the songs you play most and the ones you played last stay on the phone.
- Pick up the queue you left on another device.

## Install

You need Android 8.0 or later and a running Aether server.

1. Build the app as described in [DEVELOPMENT.md](DEVELOPMENT.md).
2. Install the APK on your phone.
3. Open Aether and enter the address of your server, for example `http://aether.local:8075`.
4. Sign in with your username and password.

If your server is behind a login portal, create an API key in the web UI under **User settings → Connected apps** and sign in with that.

## Offline songs

Open **User settings → Offline** to choose:

| Setting | Default |
| --- | --- |
| How much storage songs may use, from 512 MB to 32 GB | 2 GB |
| What to keep: most played, recently played, or both | Both |
| Fill free space with the albums you play on other devices | On |
| Download on Wi-Fi only | On |

**On this phone**, on the start page, lists what is stored. Logging out removes it.

Aether for Android is under the [GNU AGPL v3.0](LICENSE), like the server.

The typeface is [Inter](licenses/Inter-OFL.txt), under the SIL Open Font License 1.1.

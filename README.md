# Plex Reforged

A Plex and live TV app, in three versions:

| 📺 Fire TV / Android TV | 🖥️ Windows | 📺 Samsung TV (new) |
| :---: | :---: | :---: |
| NVIDIA Shield, Fire TV and other Android TV boxes | Your PC | Samsung smart TVs from 2022 or newer |
| **[⬇️ Download for Fire TV / Android TV](https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-FireTV-Android.apk)** | **[⬇️ Download for Windows](https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-Windows.msi)** | **[⬇️ Download for Samsung TV](https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-Samsung.wgt)** |
| [How to install](#install-on-a-shield-or-other-android-tv-box) | [How to install](#install-on-windows) | [How to install](#install-on-a-samsung-tv) |

What they do:

- **Plex**: plays your movies and shows at full original quality (4K, HDR, Dolby Vision, lossless audio), with Rotten Tomatoes scores, collections and a Home screen that can keep to major releases.
- **Live TV**: add your own IPTV provider (Xtream Codes login or an M3U link) for channels, a TV guide with search, catch-up, movies and series. On Windows and Android it can cover and mute the ads during football games (beta, off by default).
- **Blu-Ray room**: a cinema-style browsing mode for Plex libraries with "Blu-Ray" or "Remux" in their name.
- **Watch together**: host a room and your Plex friends join it. The host picks something, and everyone can pause, skip and rewind, each at their own quality.

The Samsung version is new and looks the same, but doesn't have everything yet. [What's missing](samsung/README.md#not-in-the-samsung-version-yet).

The app doesn't include any content or IPTV service. You sign in with your own Plex account and add your own provider. It's an independent app, not made by or affiliated with Plex.

Every version is also on the [Releases page](https://github.com/penwal/shield-media/releases/latest).

## Install on a Shield or other Android TV box

1. Open the **Google Play Store** and install **Downloader** (by AFTVnews).
2. Allow Downloader to install apps: **Settings → Device Preferences → Security & restrictions → Unknown sources → turn on Downloader**.
3. Open Downloader and type this address into the URL box:

   ```
   https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-FireTV-Android.apk
   ```

4. Press **Go**. When it finishes downloading, choose **Install**.
5. Open **Plex Reforged** from your apps row. It shows a code; go to **plex.tv/link** on your phone and enter it.
6. To add live TV, open **Live TV**, choose **Add a source** and enter your provider's details.

## Install on a Fire TV

1. Search for **Downloader** on the Fire TV and install it.
2. Allow Downloader to install apps: **Settings → My Fire TV → Developer options → Install unknown apps → turn on Downloader**. If you don't see Developer options, open **Settings → My Fire TV → About** and select your device's name 7 times first.
3. Then follow steps 3 to 6 above.

## Install on Windows

1. [Download **PlexReforged-Windows.msi**](https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-Windows.msi) and run it.
2. Windows may say it "protected your PC" (the installer isn't signed). Click **More info**, then **Run anyway**.
3. Open **Plex Reforged** from the Start menu or the desktop. It shows a code; go to **plex.tv/link** and enter it.

For HDR and Dolby Vision, turn on **Use HDR** in Windows **Settings → System → Display**. More about the Windows version, including its keyboard controls, is in [windows/README.md](windows/README.md).

## Install on a Samsung TV

Samsung doesn't let you install apps from a link, so this is done once from a Windows PC on the same network as the TV. After that the app updates itself.

1. [Download **PlexReforged-Samsung.wgt**](https://github.com/penwal/shield-media/releases/latest/download/PlexReforged-Samsung.wgt) to your PC.
2. On the PC, install [Apps2Samsung](https://github.com/Apps2Samsung/Apps2Samsung), a free tool made by others that puts apps on Samsung TVs.
3. On the TV, open **Apps** and press **1 2 3 4 5** (use the **123** button for an on-screen number pad). Turn **Developer Mode** on and enter your PC's IP address as the **Host PC IP**.
4. Restart the TV: hold the power button until the Samsung logo shows.
5. In Apps2Samsung, pick your TV, choose **Install a file…** on the Install tab, and select the file from step 1. The first time, it asks you to sign in to a Samsung account to sign the app for your TV.
6. Open **Plex Reforged** on the TV. It shows a code; go to **plex.tv/link** on your phone and enter it.

More help is in [samsung/README.md](samsung/README.md).

## Set up live TV on every device at once (optional)

If you have your own Plex server, the app can pick up your live TV login and TMDB key from it, so you don't type them on a TV:

1. Make a Plex library named **App Configurations** with any one short video in it.
2. Edit that video in Plex and put your details in its **Summary**:

   ```
   Server: http://example.com:8080
   Username: yourname
   Password: yourpassword
   TMDB API key: yourkey
   ```

Every device signed in to that server adds them by itself. **Anyone you share that library with can read the login and will get your live TV too**, so share it with care.

## Updating

- **Android TV / Fire TV**: the app offers updates itself when a new version is out. You can also enter the same Downloader address again and install; your sign-ins and settings are kept.
- **Windows**: download the new installer from the Releases page and run it. It replaces the old version and keeps your sign-ins and settings.
- **Samsung TV**: nothing to do. It gets the newest version each time it starts.

Coming from **Shield Media**? It's the same app with a new name, and it updates in place.

## For developers

- The Android TV / Fire TV app is at the root of this repo (Gradle, Kotlin, Jetpack Compose, Media3).
- The Windows app is in [`windows/`](windows/), a separate Gradle build (Kotlin, Compose for Desktop, mpv).
- The Samsung TV app is in [`samsung/`](samsung/) (plain JavaScript). Its built files are in `docs/samsung/`, where TVs get them.
- Watch together uses [Open Watch Party](https://github.com/edde746/openwatchparty) and its public relays.

## License

Plex Reforged is free software under the [GNU General Public License v3.0](LICENSE): you can use, change and share it, and anything built from it must be shared under the same license.

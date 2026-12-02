# Plex Reforged for Windows

The Windows version of Plex Reforged: Plex and live TV on the PC. The Fire TV / Android TV version and the install steps for both are in the [main README](../README.md).

- **Plex**: plays movies and shows at full original quality (4K, HDR, Dolby Vision, lossless audio) with no transcoding.
- **Live TV**: add your own IPTV provider (Xtream Codes login or an M3U link) for channels, a TV guide, catch-up, movies and series.
- **Blu-Ray room**: the cinema-style mode for Plex libraries with "Blu-Ray" or "Remux" in their name, with trailers playing behind.
- **Watch together**: in the side menu. Host a room, or pick a Plex friend who's hosting to join theirs. The host picks what to watch; anyone can pause, skip or rewind.

The app doesn't include any content or IPTV service. You sign in with your own Plex account and add your own provider.

## Install

1. Download `PlexReforged-Windows.msi` from the [Releases page](https://github.com/penwal/shield-media/releases/latest) and run it.
2. Windows may say it "protected your PC" (the installer isn't signed). Click **More info**, then **Run anyway**.
3. Open **Plex Reforged** from the Start menu. It shows a code; go to **plex.tv/link** and enter it.
4. To add live TV, open **Live TV**, choose **Add a source** and enter your provider's details.

For HDR and Dolby Vision, turn on **Use HDR** in Windows **Settings → System → Display**.

## Controls

| While watching | |
| --- | --- |
| Space or K | Play / pause |
| ← → (or J / L) | Back 10 s / forward 30 s |
| ↑ ↓ | Volume (live TV: change channel) |
| F or double-click | Full screen |
| M | Mute |
| S | Skip intro / credits |
| Esc or mouse back button | Back |

Live TV: type a channel number to jump to it, Backspace for the last channel, Enter for the channel list, right-click for audio and subtitles.

## Building

Run these from this `windows/` folder. Needs JDK 17. The video engine (libmpv) is not in the repo because of its size:

1. Download the latest `mpv-dev-x86_64-*.7z` from https://github.com/shinchiro/mpv-winbuild-cmake/releases
2. Extract `libmpv-2.dll` into `native/windows/`.

Then:

- Run: `gradlew :app:run`
- Installer: `gradlew :app:packageMsi` (written to `app/build/compose/binaries/main/msi/`)

Troubleshooting playback: set `SHIELD_MPV_LOG=1` to print mpv's own log.

# Plex Reforged for Samsung TVs

The Plex Reforged TV app for Samsung smart TVs from 2022 or newer (Tizen 6.5 and up). It looks and works like the Android TV version.

This version is new. It has been tested on a PC with a stand-in for the TV's video player, and not yet on every TV model. If something doesn't work on yours, please [open an issue](https://github.com/penwal/shield-media/issues) with your TV's model.

## Install

The steps are in the [main README](../README.md#install-on-a-samsung-tv). You only do them once.

If it doesn't install:

- **The PC can't find the TV.** Both have to be on the same network. Guest Wi-Fi and VPNs often block it.
- **The TV refuses the app.** Check that Developer Mode is on and has this PC's IP address (run `ipconfig` on the PC and look for "IPv4 Address"). Then restart the TV again; standby isn't a restart.
- **"Author certificate not match".** An older copy was signed with another certificate. Delete Plex Reforged from the TV first, then install again. This also clears its sign-ins.
- **The app disappeared after a TV update.** Big Samsung updates can remove apps installed this way. Install it again the same way.

## Remote

| Button | In menus | Watching a movie or show | Watching live TV |
| --- | --- | --- | --- |
| OK | Choose | Pause, or Skip Intro when it's offered | Channel list |
| Hold OK | More options in the guide | | Audio, subtitles and favorites |
| Left / Right | Move; Left at the edge opens the menu | Back 10 s / forward 30 s | What's on |
| Up / Down | Move | Show the controls | Change channel |
| Channel up / down | Jump through the guide | | Change channel |
| Back | Go back, or open the menu | Leave | Keep watching in the guide's window |

## What plays

Movies play as the original file when the TV can play them: 4K, HDR10, HEVC, AV1, Dolby Digital and Dolby Digital Plus. Samsung TVs can't play DTS or TrueHD sound, or Dolby Vision, so:

- DTS and TrueHD sound is converted by your Plex server, with the picture left as it is.
- Dolby Vision films play in HDR10. The few that have no HDR10 picture inside are converted.

## Not in the Samsung version yet

- Watch together
- Pausing and rewinding live TV
- Hiding ads during football
- Movies and series from your IPTV provider
- Lossless sound passthrough, audio delay and frame rate settings
- The Blu-Ray room's music and pre-show

## For developers

```
npm install
npm run build      # docs/samsung (what TVs download) and dist/PlexReforged-Samsung.wgt
npm test           # goes through the whole app in headless Chrome; pictures end up in dist/shots
```

`shell/` is what's installed on the TV: a small loader (`boot.js`) that gets the newest app from GitHub Pages on each start, checks it, and keeps the last version that worked in case a new one doesn't start or there's no internet. So a release is a `npm run build` and a push of `docs/samsung`. People only have to install the `.wgt` again if something in `shell/` changes.

The app is in `src/`, plain JavaScript without a framework. Sizes in `styles.css` are in dp, like the Android app's, and the icons are its vector drawables.

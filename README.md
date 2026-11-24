# Metro

Windows Phone style launcher for the FiiO M21 (Android 12+).

## Start screen
- Turnstile animation when opening apps, tiles swing back in when you return
- Live tiles with flat white glyphs (every app icon is turned into a white Metro glyph; switch to original icons in settings)
- **Now playing tile**: album art, track and artist from whatever is playing (Poweramp, Spotify, FiiO Music, Tidal, Qobuz...) with previous / play-pause / next, track time and a progress bar you can tap or drag to seek. The tile flips like a live tile when the song changes
- **Clock tile** with date and battery
- **Edit mode**: long-press any tile, then drag it anywhere to rearrange. The corner buttons unpin it, resize it (small, medium, wide) or give it its own colour. Tap empty space or press back when done
- Tilt on press, flip-in animation, optional wallpaper behind the tiles, optional 6 column "more tiles" layout

## App list (swipe left)
- Search box at the top, settings button next to it
- Tap any letter to open the A to Z jump grid
- Long-press an app: pin, tile colour, app info, uninstall

## Now playing setup
Play / pause / skip work with any player straight away, and Poweramp (plus Spotify with "Device broadcast status" on) shows its song without any setup.

To show the song and album art from every player, Metro needs notification access. FiiO's Android blocks that switch ("Restricted setting") for apps installed from a file, so unlock it once from a computer with USB debugging on:

```
adb shell appops set com.ludwig.metrostart ACCESS_RESTRICTED_SETTINGS allow
```

Then tap the now playing tile, choose "turn on access" and switch Metro on. Or turn access on directly:

```
adb shell cmd notification allow_listener com.ludwig.metrostart/com.ludwig.metrostart.MediaListener
```

## Build with GitHub
Every push to `main` builds `Metro.apk` and publishes it as a Release (pull requests upload it as a run artifact).
All builds are signed with the same key (`metro.keystore`) and get a higher version number, so a new build installs straight over the old one and keeps your tiles.
Install on the M21, press Home, choose Metro -> Always.

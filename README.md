# Fenêtres

Windows Phone style launcher for any Android phone (Android 8+), built for tall screens like the Galaxy S25 Edge.

Made by Ludwig Stephan Toussaint.

## Start screen
- Live tiles with flat white glyphs (or original icons), notification counts on app tiles
- **Clock tile** in Windows 10 Mobile style: big time over the day, the date slides in
- **Weather in the clock tile**: the clock tile slides between time, date and weather (Open-Meteo, no account); tap its weather side or settings to pick your city
- **Album covers**: when nothing plays, the music tile slides through covers from your music library
- **Slide time**: choose 3 to 60 seconds between live tile slides in settings; tiles hold still while you scroll
- **Tile style**: classic flat Metro tiles or modern frosted glass tiles (rounded, see-through) over an accent glow (settings)
- **Dock**: glass bar at the bottom with a search pill (Google search, browser or Metro app search) and an app on each side; long-press to change them
- **Background**: black, accent glow, ocean, sunset, aurora, graphite or your own picture (drawn by Metro, cropped to the screen once, no system wallpaper)
- **Now playing tile**: album art, track and artist from whatever is playing, previous / play-pause / next, track time and a progress bar you can tap or drag to seek. Album art slides in like a WP live tile
- **Photos tile** (optional): a slideshow of your pictures
- Live tiles slide like Windows Phone; turn it off in settings, or per tile from the edit palette
- **Edit mode**: long-press any tile, then drag it anywhere. Corner buttons unpin or resize it; the colour strip at the bottom recolours it
- Apps open with the Android zoom from the tile you tapped
- Back up and restore your whole layout from settings

## App list (swipe left)
- Search box at the top, settings button next to it
- Tap any letter to open the A to Z jump grid
- Long-press an app: pin, tile colour, app info, uninstall

## Now playing setup
Play / pause / skip work with any player straight away, and Poweramp (plus Spotify with "Device broadcast status" on) shows its song without any setup.

To show the song and album art from every player, Metro needs notification access. Android 13+ marks that switch as a "Restricted setting" for apps installed from a file. Open Fenêtres in Settings > Apps, tap the menu and "Allow restricted settings", or unlock it once from a computer with USB debugging on:

```
adb shell appops set com.ludwig.metrostart ACCESS_RESTRICTED_SETTINGS allow
```

Then tap the now playing tile, choose "turn on access" and switch Metro on. Or turn access on directly:

```
adb shell cmd notification allow_listener com.ludwig.metrostart/com.ludwig.metrostart.MediaListener
```

## Build with GitHub
Every push to `main` builds `Fenetres.apk` and publishes it as a Release (pull requests upload it as a run artifact).
All builds are signed with the same key (`metro.keystore`) and get a higher version number, so a new build installs straight over the old one and keeps your tiles.
Install it, press Home, choose Fenêtres -> Always.

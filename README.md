# Fenêtres

Windows Phone style launcher for any Android phone (Android 8+), built for tall screens like the Galaxy S25 Edge.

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

## Windows 10 Mobile grid and tiles
- **Unit grid**: square cells; small 1x1, medium 2x2, wide 4x2, large 4x4. 6 small tiles per row by default (4 or 8 in settings), 4-6 px gaps, 12dp side margins, tiles flush under the status bar
- **Tile colours**: the phone's own apps use your accent; other apps use their brand colour (built-in list for Spotify, YouTube, Reddit, Deezer, Gmail, Claude, WhatsApp, Telegram, Home Assistant, Discord...), else a vibrant colour picked from the icon (Palette). Any tile can still be recoloured
- **Icons**: global icon pack (ADW / Nova / Lawnchair / Apex packs) plus **edit icon** per tile: white Metro glyph, full-colour icon, any icon from any pack, or reset
- **Live tiles**: medium, wide and large app tiles flip to their newest notification (needs notification access); music apps flip to their song
- **People tile**: round contact photos shuffling in a mini grid
- **Widgets**: put any Android widget in a wide or large tile (settings > widget tile)
- **Tile menu** (edit mode, bottom-left button): the app's Android shortcuts, colour, size, edit icon, unpin
- **Background**: one full-screen layer (your picture, a gradient or the phone wallpaper) behind the whole grid; see-through tiles get a uniform dark tint. AMOLED black toggle for solid tiles on pure black. Optional Material You accent from the wallpaper
- **Motion**: 3D tilt toward your finger on press; apps open from the tile in about 260 ms while Start dims, shrinks and blurs, and settle back softly on close

## App list (swipe left)
- Search box at the top, settings button next to it
- Tap any letter to open the A to Z jump grid
- Long-press an app: pin, tile colour, app info, uninstall

## Install on any phone
1. On the phone, open [Releases](https://github.com/papa-l3gba/metro/releases/latest) and download `Fenetres.apk`.
2. Open it and allow "Install unknown apps" for your browser or Files app when Android asks.
3. Make it your home screen: press Home and pick Fenêtres -> Always. If Android doesn't ask, go to Settings > Apps > Default apps > Home app (Samsung: Settings > Apps > Choose default apps > Home app) and pick Fenêtres.
4. Optional permissions, each asked the first time you use the feature:
   - Notification access: song info on the music tile, notification counts and the Me tile (see "Now playing setup" below for the Android 13+ restricted setting).
   - Calendar and contacts: the calendar page and the People tile.
   - Weather needs no permission: pick your city in settings.
   - Accessibility (Fenêtres lock): only for double-tap to turn the screen off.
5. Updates: Fenêtres checks GitHub for new builds; a new APK installs over the old one and keeps your tiles.

To go back to your old launcher, set it again under Default apps > Home app, or just uninstall Fenêtres.

## Use it with another launcher
You don't have to make Fenêtres your home screen. It also runs as a normal app next to any other launcher (One UI Home, Nova, Pixel Launcher...):
1. Install it as above, but when Android asks for a Home app, keep your current launcher.
2. Open Fenêtres from its icon in your app drawer, or drag that icon onto your launcher's home screen or dock. It opens the full Start screen with your tiles, app list and pages.
3. Press Home to go back to your own launcher. Fenêtres keeps your tiles and settings.

What works this way: all tiles, live tiles, the music card, the Me tile, the app list, search and settings (give notification access as below).
What only works when Fenêtres is the Home app: it opening when you press Home, and swipe down on Start for the notification shade may behave differently inside other launchers.
Fenêtres has no Android widgets of its own yet, so its tiles can't be placed on another launcher's home screen.

To switch later, change Settings > Apps > Default apps > Home app.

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

# DriveOS

Full-screen Android launcher for aftermarket car head units (Android 8+). Live map wallpaper, speed and speed limit
alerts, mileage log, music, phone, weather, and Android Auto/CarPlay on demand.

## Install
1. Open the repo's Releases page and download `DriveOS.apk`. It updates after every build.
2. Copy the APK to the head unit (USB stick works) and open it.
3. Allow location and nearby devices, then Settings > Display > Choose Home app > DriveOS.
4. Settings > Compatibility shows what still needs access.

## Code
- `service/` GPS, trips, speed limits, alerts, weather, media, head unit checks
- `data/` settings, live state, trip database
- `ui/` map, panels, settings. Laid out for 1280x720 and scaled to the screen.

Every new version needs a new first entry in `app/src/main/assets/whatsnew.json`: it sets the version number and the "what's new" list in the app.

Map: OpenFreeMap © OpenMapTiles Data from OpenStreetMap. Weather: Open-Meteo.com (CC BY 4.0).

`app/debug.keystore` is a throwaway test key so new builds install over old ones. Don't use it for a store release.

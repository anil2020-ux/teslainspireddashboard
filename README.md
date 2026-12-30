# DriveOS

Full-screen Android launcher for aftermarket car head units (Android 8+). Live map wallpaper, speed and speed limit
alerts, mileage log, music, phone, weather, and Android Auto/CarPlay on demand.

## Install
1. Open the repo's Releases page and download `DriveOS.apk`. The release workflow updates this APK only from main. For the smart-map build, use the branch workflow artifact described below.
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

## Offline maps and basic local routing

While parked and online, open **Settings → Map & marker → Offline maps → Manage**. Select GPS or a recent destination, choose a square 2, 4 or 10 km wide, then tap Download. Wi-Fi is recommended. Wait for **Available offline** before disconnecting. The app downloads OpenFreeMap vector tiles through MapLibre and a separate OpenStreetMap extract via public Overpass servers. The requested geographic bounds are sent to those services. Downloaded road files stay in app-private storage excluded from Android backup. Removal deletes those files and releases the MapLibre region. MapLibre may retain shared tiles in its ordinary cache.

- The map can use saved tiles without an active route. Offline search covers downloaded street names, mapped address points and businesses. It does not interpolate missing house numbers.
- Try a short route inside one area in airplane mode with GPS enabled. Verify that the preview says **Offline estimate**, start guidance, then safely deviate on another mapped road in that area. Reconnect to restore online requests. The app prefers online results when available.
- Both endpoints and the entire path must fit inside one saved area. The local engine uses road-class speeds, one-way and access tags, basic node turn restrictions and approximate turn angles. It can miss complex junctions, temporary restrictions and private access. It snaps the destination to a nearby road. Follow posted signs. Offline estimates exclude live traffic and current weather.
- Public servers may reject or time out on requests. The app caps road responses at six million characters and stops map downloads above 100 MiB. Try a smaller area in dense cities. Downloads are manual. For an update, download a replacement before removing the old area. Large regional packages, cross-area routing and automatic updates are outside this first version.

## Local and route weather

Tap the weather chip to see the town, current conditions, wind and precipitation chance. The parked view has four six-hour pages and a seven-day outlook including today. The driving view shows the next four hours. Android's geocoder supplies the place name. Coordinates appear when a name is unavailable. The displayed location belongs to the last successful weather update. The app checks for a refresh every minute and requests fresh data after about 15 minutes or a few kilometres of travel.

Starting guidance requests forecasts for up to seven points along the active route, up to two hours ahead. DriveOS uses the route's travel times and the nearest hourly forecast in UTC. The guide shows the first forecast hazard when the next maneuver is more than 500 metres away. Voice directions can announce each hazard type once per route within 15 minutes, subject to alert mute. Timing and duration are estimates based on sampled locations. Short or highly localized events may be missed.

Open-Meteo receives the current forecast coordinates and, during navigation, sampled route coordinates rounded to three decimal places. Android's location provider may use a network service for place names. No new API key is required. Route weather refreshes every ten minutes while connected and expires after twenty minutes. The app clears route weather when guidance ends or a new route replaces the old one.

## Tap a business or map location for its address

### How to use it

1. While parked, pan to any town. You can browse Austin while the tablet is in San Marcos. The lookup uses the place you select, even when it is far from the car.
2. Tap a visible business logo, name or point-of-interest dot. DriveOS uses the business marker's geographic coordinates. For an unmarked building or street, zoom in to street level (zoom 15 or higher) and tap the point. Long-press to select a point at any zoom.
3. A blue dot marks the selection. The card shows the name, then the address when available. Tap **Close** or use Back to dismiss it. Tap another location to replace it.
4. Tap **Directions** to see route options from the car to the selected point. The destination keeps the original coordinates even if the displayed address belongs to a nearby building. Wait for the address before tapping Directions if you want it in the route preview and recent places. Directions is available immediately with coordinates while lookup is pending.

### What the card means

| Display | Meaning |
| --- | --- |
| Business name and numbered address | The closest provider or downloaded record with a matching name and a numbered street address within 100 metres. A match does not verify a storefront, suite or driveway. |
| **Near ·** followed by an address or street | A nearby result within 50 metres. This is an approximation, including when you pin an unmarked spot. |
| **Address unavailable** and coordinates | No suitable result. You can still route to those coordinates when routing data is available. |

Records can omit the house number, locality, state or postal code. DriveOS displays available fields. Tapping a blank space below zoom 15 keeps the existing dashboard peek action. Selection is disabled while moving or choosing routes. Opening a card alone does not start navigation or save a recent destination.

### Data sources and implementation

- `ui/MapLayer.kt` and `ui/MapAddressCard.kt` query the rendered brand, name and POI layers. A label can extend away from its marker, so the feature geometry takes priority over the finger position. `ui/DriveOSApp.kt` displays the card and dismisses it when driving resumes. `ui/NavUi.kt` shows destination details in the route chooser.
- `service/MapAddress.kt` ranks candidates using the selected coordinates and compares names without case, punctuation or spacing. Online lookups can send the selected coordinates and business name to TomTom when a key is configured, then Photon if needed. Photon uses OpenStreetMap data and works without a TomTom key. The lookup does not need the car's GPS position. Each card owns its own asynchronous lookup so an earlier result cannot replace a newer selection.
- `service/OfflineAreas.kt` and `service/LocalRoads.kt` look for address tags in saved areas that contain the selected point. Offline coverage varies. A cached map image alone cannot supply address records.

### Checks on the tablet

Try a distant chain restaurant, a second branch of the same chain, a street without a label, and two taps in quick succession. Verify the selected dot and address change together. Check a downloaded area in airplane mode and compare it to a point outside coverage. Confirm that Close leaves existing guidance alone and Directions previews the selected point.

## Departure, replay and home farewell

Each driver can turn these features on or off in **Settings → Vehicle**. All three are enabled by default.

- **Departure briefing** appears when you start navigation while stopped. It lasts up to ten seconds and closes when you move. It can show a traffic delay of at least three minutes, tolls, forecast hazards as they become available, and whether the current fuel estimate leaves less than 40 miles at arrival. A low, unplugged tablet battery at 20% or less triggers a charging reminder. DriveOS does not receive the vehicle's EV battery level.
- **Trip replay** is under **Trips → tap a drive** while parked. The moving dot follows sampled GPS positions over about twelve seconds. Amber dots mark pauses of at least one minute followed by movement. They may include traffic stops. The replay is approximate. Work and Personal are optional labels. Erasing the trail leaves totals and the label intact. Drives recorded before installation have no trail.
- **Privacy**. The GPS trail, labels and driver mileage shares are in a separate app-private SQLite database excluded from Android backup and trip CSV. Anyone using Trips on the tablet can review saved drives. MapLibre may request background map tiles for the displayed area. Disable recording before departure to keep only trip statistics. Turning recording off does not delete older trails.
- **Home farewell** uses the driver selected during the last accepted movement. Save Home under that profile. Each accepted interval counts toward the selected driver's local calendar day. Today's personal total starts with drives recorded by this version. Previous trips lack driver attribution.
- After a qualifying drive, disconnecting external power while stopped within 100 metres of that driver's Home shows a ten-second farewell. A stopped GPS fix within 30 seconds with accuracy of 35 metres or better is required. Navigation can already have ended. The greeting follows daylight and uses recent weather when available. An active call suppresses it. Speech follows Voice directions, alert mute and alerts-only preferences.
- Automatic lock still needs **Settings → Display → Screen follows car power** and Android device admin permission. Reconnecting power or resuming motion cancels pending lock. The tablet must have battery or retained power. Software cannot delay a physical loss of electricity.

### Tablet checks

Start a route while stopped and verify that movement dismisses the briefing. Drive as one profile, stop safely, switch drivers and continue. At the second driver's Home, disconnect external power. Check the name and personal mileage, then reconnect before ten seconds and verify the screen stays on. Repeat with a completed drive away from Home and with an idle ignition cycle. Neither should show the farewell. While parked, test replay, pause, tagging, and trail removal after restarting the app.

## Offline mileage and highway GPS drift

Trip recording works without internet, downloaded maps or a selected destination. Leave Android location enabled and allow precise GPS access. Set the car's odometer, fuel amount and MPG in **Settings → Vehicle**. DriveOS estimates mileage from accepted GPS movement and fuel consumption from distance divided by MPG. It cannot measure actual tank contents, idling fuel use or distance traveled without a usable GPS signal.

Once a drive qualifies, the initial distance is credited once. Each accepted GPS increment updates the dashboard, navigation odometer, fuel estimates and low-fuel threshold. Display rounding still applies. DriveOS saves mileage locally every 0.05 mile and at trip checkpoints and finish. Abrupt power loss can lose the last unsaved increment. Reconnecting to the internet does not add the same trip again.

During navigation, two close, aligned fixes at about 40 mph or faster establish the highway match. If GPS then shifts sideways by up to 75 metres while the heading stays within 15 degrees, marker and rerouting can hold the planned road for up to six seconds. A clear turn or growing separation releases the hold sooner. A real parallel exit can take a few extra seconds to confirm. The hold affects guidance and display only. The trip recorder continues using GPS.

For regression checks run `./gradlew testDebugUnitTest assembleDebug`. On a tablet, start with Wi-Fi and cellular off, keep GPS on, and drive without starting navigation. Check trip history, odometer and fuel after parking and reopening the app. For highway testing, have a passenger compare a straight stretch alongside a frontage road and a deliberate exit.

## Ignition and trip history

On a tablet wired to switched power, DriveOS uses Android's external power events as the ignition signal. The screen and music power switches are independent. Battery-only devices still use automatic stop detection.

- A drive requires a GPS speed of at least 5 mph to start, two accepted movement intervals and at least 0.1 mile. An idle power cycle leaves the previous parking spot and trip history alone.
- The tracker updates one row during the drive, roughly every 15 seconds while moving and at a stop. A stop also provides a recovery point if the unit shuts down abruptly. Disconnecting power while stopped finalizes the drive and shows the parking spot. A loose cable at speed defers completion until a stop or reconnection. A hard power cut can lose readings since the last checkpoint.
- While parked, open **Trips → Calendar**. Trips belong to the local date they started, even across midnight. Duration includes intermediate stops and excludes waiting after the final stop. Average speed uses moving time. **All trips** clears the filter. **Export all** writes the entire history to CSV without parking coordinates.
- Gallons are estimated from distance and the MPG setting at departure. Existing records without stored fuel estimates use current MPG. Costs use the current price per gallon.

### Head unit checks

1. Note the existing trip count and parking spot. Cycle ignition without moving. Both should stay unchanged.
2. Drive beyond the minimum, stop for several minutes with power on, then continue. Park and turn off the ignition. Verify one drive and the final spot after restart.
3. Check the date totals against the CSV. Change MPG and confirm the new trip retains its gallons. Select an empty date and return to all trips.
4. With a passenger observing, confirm that moving hides the calendar and history.

## Smart map handoff for Claude

### Scope and branch

The work lives on `codex/smart-map`. It started from main at `b41f937`, which already included the fuel editor, garage, trip history, phone favorites and expanded player. No version change, release, merge or change to `whatsnew.json` is part of this work. The app still targets SDK 28 and supports Android 8 and newer.

Start with `git fetch origin` and inspect `git diff b41f937...origin/codex/smart-map`. Review the current main separately before integrating. Another contributor owns camera behavior, zoom, SmartZoom, tilt, snapping and day/night styling. Preserve those changes during conflict resolution. The changes to `MapLayer.kt` are limited to incident images, a source, a symbol layer and its data. The extra OpenStreetMap construction geometry stays outside the speed-limit road matcher.

| Branch milestone | What changed |
| --- | --- |
| `cd67c38` | Stops, continuation, jam alerts, school-zone chime, nearby parking and highway signs |
| `52bdd1f` | Speed-sensitive ETA and per-driver jam and school warning switches |
| `20b9ac5` | Nearby construction and closure map signs with sound controls |
| Closure detours | A reported closure can trigger an automatic switch to a longer available bypass. The criteria and limits are below. |

### What a driver sees

1. While parked, open **Settings → Map & marker**. An optional TomTom key enables the provider requests described below. **Live traffic** controls the traffic color overlay. Route traffic and incident requests have their own logic. Turning off the overlay does not disable those requests.
2. Choose a destination in **Navigate**, select a route and start guidance. The main map shows **Add stop**. If the expanded music player or Trips covers the map, return to the map to use the route controls.
3. Choose **Gas**, **Food** or **Coffee**. Each result shows the estimated extra driving minutes and straight-line distance. Tap a result once. DriveOS prepares both legs before changing guidance. The card names the stop and the original destination. **Skip stop** resumes the destination and requests a route from the current fix.
4. Within one kilometer of the final destination, up to two nearby parking suggestions can appear automatically. The distance shown is straight-line distance from the parking location to the destination. Tap one to make the parking location the endpoint. Dismiss the suggestions to keep the current destination. There is no reservation, walking guidance or live space count.
5. The next-turn card uses a green sign with the exit number, a road-number badge and destination text where available. Turn arrows and lane hints remain. With missing fields, the card keeps the ordinary instruction. A road badge is a generic styled label rather than an official highway shield.
6. During movement above 1 m/s the Navigate panel hides text entry and saved-place editing. Voice search remains available. Search results and recents are limited to three. Stop choices are capped at three and parking at two. Never operate a test device while driving.

### Settings and alert behavior

Open **Settings → Speed alerts** while parked. All seven new switches default to on and are saved in the active driver's preferences. The existing **Speed limit warning** switch controls speeding alerts separately.

| Control | Effect and dependencies |
| --- | --- |
| Roadwork and closure signs | Nearby orange construction diamonds, red closure circles with a white bar, and the closure distance card. |
| Roadwork and closure sound | A ding for an upcoming route report. Respects warning volume and map mute. Detour speech also requires Voice directions. |
| Automatic closure detours | Permits switching to an available bypass without tapping. Disable this separately if you only want warnings. |
| Traffic jam card | Shows distance and delay for the nearest upcoming congestion section. |
| Spoken traffic warning | Uses **Navigate → Voice directions** and the Android speech engine. Turn this switch off to silence jams while retaining turn instructions. |
| School zone card | Shows a reminder on a matched road tagged as a school zone. |
| School zone chime | Uses the existing chime at reduced volume and honors map mute and warning volume. |

The visual and audio switches are independent. To disable all construction and closure behavior, switch off both incident controls and automatic detours. For silent visual guidance, also disable Voice directions. Map mute alone does not silence all navigation speech.

### Providers, data flow and privacy

| Source | Use | Fallback or limitation |
| --- | --- | --- |
| TomTom Routing | Routes, traffic-aware duration, instructions, lanes, tolls and traffic sections | Without a usable key or on request failure, the existing router falls back to OSRM. |
| TomTom Traffic Incident Details v5 | Present incidents in a box extending roughly 2.5 km from the car. Category 8 is a closure and 9 is roadwork. | Requires access to this endpoint. Requests are attempted at most once a minute while a relevant feature is enabled and GPS fixes arrive. A failed request clears the live list. |
| OpenStreetMap through Overpass | Tagged school roads, construction ways, amenities and parking | Coverage and freshness vary. A mapped work site can remain after work ends. A nearby school alone does not imply a school zone. |
| OSRM on routing.openstreetmap.de | Fallback guidance and a directed duration matrix for detour estimates | Matrix estimates exclude live traffic and time spent at a stop. If excluding tolls fails, the matrix query retries without that exclusion. |
| Photon and TomTom Search | Existing destination search | Photon remains the fallback. Stop categories use the separate Overpass corridor query. |

Set credentials only through the app's existing TomTom field on a test device. The key is stored in local SharedPreferences. Never commit keys, real routes, private coordinates, raw request URLs or logs containing query strings. Providers receive location and route information as required by each request. No new backend or reporting account was added. Public endpoints can throttle or reject requests. Missing reports do not establish that a road is open.

### Routing and ETA implementation

- `RoutePlaces.find` samples the remaining route every 400 m for up to the next 12 km. It queries a 500 m corridor, removes approximate duplicates, keeps up to eight nearby candidates and ranks up to three reachable results. A dense area can exhaust the 250-element query limit. Parking uses a separate 650 m radius around the destination.
- Added minutes are computed as `(origin → stop + stop → destination − origin → destination) / 60`, rounded to the nearest minute and clamped to zero. A zero means the rounded estimate is zero. The provider compares its own fastest paths, so the result may differ from the driver's selected scenic or traffic-aware route.
- `NavRepo.addStop` prepares two routes in memory. A generation check discards stale responses after route replacement. Only one intermediate stop is supported. Regular rerouting and traffic refreshes carry the continuation forward. With under 30 m remaining on the stop leg, guidance loads the prepared second leg. No extra confirmation or dwell detection is required. Stopping guidance cancels the trip. The continuation is not persisted across process death.
- `RouteTiming` interpolates elapsed seconds between cumulative time samples. OSRM supplies step durations. TomTom can supply instruction offsets and travel times. Missing or out-of-order samples are ignored, leaving proportional interpolation when only endpoints are known. The provider duration already includes any traffic it priced in.
- `DriveEta` compares GPS speed to the planned pace over the next 300 m. It smooths the ratio over about 22 seconds, clamps it to 0.5–1.5 and applies the adjustment to at most three minutes of remaining travel. It ignores poor accuracy above 35 m and implausible speeds. Stopping below 1 m/s eases the correction toward neutral while the clock continues advancing. A gap over 30 seconds or a replacement route resets the estimate. A same-road traffic refresh preserves the pace history.
- The normal traffic check runs on live routes after roughly 60 seconds when the next turn is more than 400 m away. Ordinary faster-route offers require at least three minutes saved. A closure uses the separate decision below.

### Incident detection and detour decisions

**Congestion.** TomTom traffic sections populate `Route.jams`. For an upcoming congestion section within 3.2 km, the card uses the section delay when available. If only a route-wide delay is known across several sections, the card labels it as a total. Missing delay data displays “Delay unknown.” Speech is deduplicated by location within 250 m for that drive. This can group nearby incidents. Explicit roadwork and closures are handled separately from congestion warnings.

**School zones.** The existing road download reads tags such as `school_zone`, `maxspeed:school` and conditional speed tags containing “school.” The existing matched way ID selects the warning. A 90-second quiet period after leaving suppresses repeated chimes on adjacent sections. DriveOS does not evaluate school calendars, flashing lights or the schedule in conditional tags. Check posted signs for the applicable speed.

**Nearby incidents.** `RoadIncidents.update` combines route traffic sections, available TomTom incident geometry and locally downloaded OSM ways. The OSM parser removes new construction-only ways before they reach the road matcher. It uses a nearby geometry vertex as the sign anchor. Construction plus an explicit access restriction can be marked closed. Ordinary construction does not force a detour.

- Up to 12 signs within 1.5 km of the GPS fix are displayed. Reports within 65 m are grouped, with closures taking priority. These are geographic symbols on the map and may include side roads.
- For sound, `IncidentWarnings` checks the next 10–850 m of the route polyline with a 25 m lateral tolerance. Repeat sounds for the same type within 180 m are suppressed for 15 minutes. No route means no incident ding.
- For automatic detours, `NavRepo.checkClosures` requires a reported closure 10–1,500 m ahead, within 12 m of the route and GPS accuracy of 35 m or better. The card reports distance and whether DriveOS is checking alternatives. A construction report by itself never meets this condition.
- DriveOS requests fresh route options to the active leg's destination. It rejects options marked closed, those passing within 25 m of a known closure point and toll options when tolls are disallowed. It picks the fastest remaining candidate even when it takes longer. The continuation to the original destination remains attached.
- If there is no suitable bypass, guidance keeps the current route and displays “No bypass found · Follow signs” when signs are enabled. A subsequent attempt can run after 60 seconds. If the report disappears, the warning clears. Follow posted closures and directions from road crews even if the app still shows the old route.
- These checks use approximate points and road geometry. They do not resolve lanes, opposing carriageways or bridge levels. A parallel road can trigger a false match. The app filters routes returned by its providers and cannot guarantee a bypass. A provider may omit a closure or return only blocked alternatives.

### File guide

Paths below are relative to `app/src/main/java/com/driveos/`.

| File | Responsibility |
| --- | --- |
| `data/Prefs.kt` | Load and save the seven per-driver switches. |
| `service/NavRepo.kt` | Parse signs, delays and timing. Manage route generations, stops, voice, traffic refresh and closure decisions. |
| `service/DriveEta.kt` | Interpolate route time and smooth pace changes. |
| `service/RoutePlaces.kt` | Find category stops and parking, calculate extra driving minutes. |
| `service/RoadIncidents.kt` | Parse live points and lines, suppress duplicates, measure route proximity and select bypasses. |
| `service/SpeedLimitRepo.kt` | Extract school and construction tags from the OSM download. Preserve road matching. |
| `service/DriveService.kt` | Feed fixes into road, alert and detour checks. |
| `service/SpeedAlertManager.kt` | Play existing ding and chime resources with warning volume controls. |
| `ui/DriveOSApp.kt` | Position route tools on the dashboard. |
| `ui/RouteTools.kt` | Render highway badges, alerts, category buttons, stop results and parking suggestions. |
| `ui/NavUi.kt` | Integrate the highway sign into the turn card and limit text entry and lists while moving. |
| `ui/MapLayer.kt` | Register the two sign bitmaps, GeoJSON source and MapLibre symbol layer. |
| `ui/SettingsScreen.kt` | Expose the new switches under Speed alerts. |

### Build and verification

Use JDK 17, Android SDK platform 35 and the checked-in Gradle wrapper. Keep `targetSdk = 28`. From the repository root, run the following commands to build and inspect the branch.

```sh
git status --short --branch
git diff --check
./gradlew assembleDebug --stacktrace
```

The local APK is `app/build/outputs/apk/debug/app-debug.apk`. For the hosted build, use **Actions → Build APK → Run workflow**, explicitly select `codex/smart-map`, and download the **DriveOS-debug-apk** artifact. The branch job must skip **Update the download**. Do not dispatch on main for testing. No release is needed.

**Checks performed during development**

- Local Android debug builds passed. Hosted branch builds passed for [initial smart navigation](https://github.com/anil2020-ux/teslainspireddashboard/actions/runs/52373531093), [ETA and alert switches](https://github.com/anil2020-ux/teslainspireddashboard/actions/runs/52374608710) and [incident signs and sounds](https://github.com/anil2020-ux/teslainspireddashboard/actions/runs/52375570670). Check the branch's latest Actions run for the subsequent detour and documentation changes.
- Public Berlin sample routes returned gas, food, coffee and parking results through live Overpass and OSRM requests. One short route had no gas results. A longer sample returned three. This validates the query path in that area only.
- Temporary JVM checks covered highway fields, jam speech deduplication, suppressing jam speech via settings, ending a jam warning and switching to the original destination at the stop. Ten ETA checks covered mixed-speed segments, missing samples, slow and fast driving, a brief speed change, stops and poor accuracy.
- Synthetic incident checks covered present versus future reports, point and line geometry, duplicate and distant markers, sound suppression, incidents behind the car, arrival, a longer detour, toll avoidance, no available bypass, construction alone and clearing a closure. These were development harnesses outside the repository. They are not automated CI tests. The hosted workflow builds an APK only.

**Remaining device and integration checks for the next developer**

1. Use an emulator with replayed fixes or a parked head unit. Confirm symbols stay anchored during map motion and style reloads. Check a 1280×720 screen with side panels open, lane hints, two-line sign text and simultaneous alerts. Verify the driver marker and turn instructions remain visible.
2. Test with no key, a valid key authorized for both Routing and Traffic Incident Details, denied access and network loss. Confirm that roadwork does not appear as a closure unless explicitly reported. Check actual incident coverage, directionality and request quotas.
3. Replay a confirmed closure, a nearby parallel road, a bridge, an ordinary work zone, a toll-only alternative and a route with no bypass. Cancel or replace the route during a pending request. Verify that stale results cannot replace the new destination. Confirm that the warning disappears when the report clears.
4. Replay a drive with a stop, a missed turn and a traffic refresh. Test Skip stop, final parking, a stop near the destination and a GPS gap. Compare ETA against actual arrival on both city roads and highways.
5. Toggle each alert independently, change drivers, restart the app and check persistence. Listen for excessively loud or repeated warnings, missed voice prompts and interruptions to music or calls. Check school-zone entry and exit with tagged and untagged roads.

Physical display, audio, real driving, live authenticated TomTom requests and an end-to-end detour around a real closure remain unverified.

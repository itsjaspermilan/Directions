# Directions

An Android maps and turn-by-turn navigation app that works online with live traffic and offline with downloaded areas.

Kotlin, Jetpack Compose, package `dev.directions`, minSdk 31, arm64-v8a only.

## Features

- **Map**: MapLibre map using OpenFreeMap "Liberty" vector tiles, with a dark theme derived from the same style.
- **Search**: places and addresses, merged from several sources:
  - Photon (Komoot, OpenStreetMap data) for general places.
  - Nominatim for street-address queries (throttled to 1 request per 1.1 s, with a backoff after errors).
  - TomTom search, when a TomTom key is configured.
  - Local POI database from downloaded areas (Overture Places), used offline or to supplement online results.
  - Saved and recent places. Results are cached.
- **Routing modes**: Drive, Bike, Walk.
- **Routing engines**:
  - TomTom (Drive only, needs a key): live-traffic ETA, alternatives, speed limits, lane guidance, toll info, congested sections, via stops, "leave at" / "arrive by" planning.
  - Valhalla (public `valhalla1.openstreetmap.de` server): online routing for all modes, with alternatives.
  - BRouter (embedded, v1.7.9): offline routing using downloaded road segments. Profiles: `car-vario`, `trekking`, `hiking-mountain`.
- **Route options**: avoid tolls, multiple stops with "Best order" optimization (TomTom), alternative routes you can switch between by tapping, step-by-step list, "Find along the route" place search (TomTom).
- **Turn-by-turn navigation**: next maneuver and distance, lane and speed-limit display, remaining distance and ETA, automatic rerouting when you leave the route (more than 45 m or 1.5x GPS accuracy), arrival detection, re-centre button. Navigation continues in the background through a foreground service. While navigating a Drive trip with TomTom, the app checks every 5 minutes for a route that is at least 2 minutes faster and offers to switch.
- **Live traffic**: optional TomTom traffic flow overlay on the map.
- **Offline areas**: download a circular area (radius of 25, 50 or 100 km) around your location or a searched place. Each area contains road data for BRouter, Overture places for offline search, and map tiles. A size estimate is shown before downloading. Offline areas are limited to the United States and Canada.
- **Shortcuts and settings**: editable Home and Work shortcuts, favourites, metric/imperial units, "Prefer offline routing", clear recents and shortcuts.
- Android Auto: pick a saved, recent or searched destination on the car display, or start navigating on the phone and the car follows. Guidance uses the same dark map as the phone, with a smooth-moving arrow that points along the road and a camera that zooms out at highway speeds. The turn card shows an icon (turn, keep, exit, merge, roundabout with exit number) with the street or exit name, the next turn under it, and recommended lanes when TomTom has them. On the map: the road you're on, the speed limit, and stop signs and traffic lights along the route from OpenStreetMap (via Overpass), with a chip counting down to the next one. Spoken guidance ducks music and can be muted from the action strip. Open it from the blue Directions icon; the generic nav slot in the rail is Android Auto's own placeholder for Google Maps. If Android Auto shows "encountered an unexpected error" with an Exit button, that placeholder is in the nav slot: tap Exit, open the app grid and pick Directions, and Android Auto remembers it.

## How to use

1. Launch the app and grant location permission (and notification permission when asked).
2. Tap the search bar ("Search places or addresses") and enter a place or address. Tap a result.
3. On the route preview, pick a mode (Drive, Bike, Walk). Tap a grey route on the map to switch to an alternative. Optionally:
   - toggle **Avoid tolls**;
   - add stops with **Add stop** and use **Best order**;
   - set a departure or arrival time (Drive with TomTom);
   - open **Step-by-step directions**;
   - use **Find along the route** to look for places along the way.
4. Tap **Start** for navigation. Tap the bottom panel for the directions list, **End** (tap twice to confirm) to stop.
5. To use the app without data: open Settings, then **Offline maps**, tap **Add area**, choose a centre (My location or a searched place) and a radius, check the size estimate, and tap **Download**. Progress runs in a foreground service and can be cancelled or retried.
6. Settings also hold units, avoid tolls, prefer offline routing, live traffic, and Home/Work shortcuts.

## Online vs offline behavior

Route selection (`routing/Router.kt`):

- Offline routing is used when downloaded road segments cover the whole trip and either you have no connection or "Prefer offline routing" is on. If it fails and you are online, it falls back to Valhalla.
- Otherwise, when online: TomTom first (Drive mode, key present, daily budget left), then Valhalla, then BRouter if the trip is covered.
- With no connection and no covering area, the app reports that you are offline and no downloaded area covers the trip.

Search merges online results with the offline POI database; street addresses favour online results.

External services contacted:

| Service | Used for | When |
| --- | --- | --- |
| tiles.openfreemap.org | Map style and vector tiles | Viewing the map; offline area map download |
| photon.komoot.io | Place search | Searching online |
| nominatim.openstreetmap.org | Address search | Address-like queries |
| valhalla1.openstreetmap.de | Routing | Online routing |
| api.tomtom.com | Routing, search, along-route search, waypoint ordering, traffic flow tiles | Only if a TomTom key is configured |
| brouter.de (`segments4`) | BRouter road segments | Downloading an offline area |
| tiles.overturemaps.org | Overture Places PMTiles | Downloading an offline area |

### TomTom API key

TomTom features (live-traffic routing, TomTom search, traffic overlay, best stop order, along-route search, timed trips) are disabled unless a key is supplied at **build time**. The app has no in-app field for it. Provide it either way:

- In `local.properties` (git-ignored) at the project root: `tomtom.key=YOUR_KEY`
- Or via the environment variable `TOMTOM_KEY`.

`local.properties` takes precedence. The key is compiled into `BuildConfig.TOMTOM_KEY`. Without a key the app still works using Valhalla, BRouter, Photon, and Nominatim. The app counts TomTom requests and stops using them after 2,200 per day (sized for the free tier's 2,500) and caches repeated requests.

TomTom requests are sent with the `Referer` header `https://directions.jasper.app/`. If your TomTom key is restricted by referrer, allow that value or change `TomTom.REFERER` in `routing/TomTom.kt`.

## Permissions

| Permission | Why |
| --- | --- |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Show your position, start routes from it, navigate, centre offline areas |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Online search, routing, tiles; detect whether you are online |
| `POST_NOTIFICATIONS` | Notifications for the foreground services below |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION` | `NavigationService` keeps location updates running while navigating in the background |
| `FOREGROUND_SERVICE_DATA_SYNC` | `DownloadService` downloads offline areas with a progress notification |

## Build and install

Requirements: JDK 17 or newer, Android SDK (compileSdk 37; Gradle will use the SDK path in `local.properties` as `sdk.dir=...` or `ANDROID_HOME`). The Gradle wrapper (9.9.3) fetches Gradle; dependencies come from Google, Maven Central and JitPack (for BRouter).

```
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. To install on a connected device or emulator (arm64, Android 12 / API 31 or newer):

```
./gradlew installDebug
```

Optional: add `tomtom.key=...` to `local.properties` first (see above). The release build type is minified and signed with your key (see Signing below).

### Signing

Android only installs an update if it is signed with the same key as the installed app, so builds look for your own key in `~/Developer/tools/signing.properties`:

```properties
storeFile=/home/you/Developer/tools/local.keystore
storePassword=...
keyAlias=eclipse
keyPassword=...
```

The [Eclipse installer](https://itsjaspermilan.com/eclipse) creates this key the first time it runs. To make one by hand, use `keytool -genkeypair -keystore ~/Developer/tools/local.keystore -alias eclipse -keyalg RSA -keysize 4096 -validity 10000`. If the file is missing, Gradle falls back to the standard Android debug key. No key is stored in this repo, and builds are never signed with anyone else's key. Back your key up: if you lose it, you have to uninstall the apps (which wipes their data) before you can update them.

## Project structure

```
app/src/main/
  AndroidManifest.xml
  assets/brouter/            BRouter profiles and lookup table
  kotlin/dev/directions/
    MainActivity.kt, DirectionsApp.kt, AppModel.kt   entry points, app state, search merging
    NavigationService.kt                             foreground service for navigation
    data/       models, settings store, location tracker, search cache
    routing/    Router (engine selection), TomTom, ValhallaClient, BRouterEngine, Guidance
    search/     PhotonClient, NominatimClient
    offline/    areas, DownloadService, PMTiles/MVT decoding, POI database, size estimates
    net/        HTTP helper
    ui/         Compose screens, map pane and style, traffic UI, pins and shortcuts
```

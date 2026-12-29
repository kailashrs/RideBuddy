# Architecture (1.2)

The backend is a flat set of process-scoped objects built in `AppContainer`. Each has one job;
they talk through `StateFlow`s and a few constructor-injected interfaces.

| Area | Owner | What it does |
|---|---|---|
| Bike link | `ble/AndroidBikeConnection` | Bonds (before GATT, as the OEM app does), connects through Nordic's `BleManager`, answers the protection challenge or uses the stored acceptance, subscribes, and reports `Connected` only once the cluster sends something. Three attempts per cycle, 1 s then 2 s apart. |
| Pairing | `core/companion/BikeCompanionManager` | The companion association is the only record of the paired bike. Presence events arrive in `BikeCompanionDeviceService`; `BikeConnectionDemandController` decides whether they may reconnect. |
| Cluster output | `core/tft/ClusterDisplay` | Computes the navigation and call screens the cluster should show, and one writer sends whatever differs from what the cluster acknowledged, in the OEM driver's order. |
| Phone battery | `service/PhoneBatteryReporter` | The OEM app-event packet on `8110` with no event: sent on connect, on a cluster restart, and on a level change at most once a minute. |
| Navigation | `core/navigation/NavigationController` | Owns the Navigation SDK navigator and the route: prepare, start (phone Go or handlebar GO), skip, stop (phone or handlebar EXIT), arrival, and stop on link loss. The map screen is a view of it. |
| Calls | `service/RideBuddyInCallService` | Reads calls from Telecom and hands them to `ClusterDisplay`, which also acts on the handlebar answer/reject. |
| Rides | `data/RideRecorder`, `data/RideRepository` | Detects and records rides from telemetry. Summaries live in `ridebuddy.db` (backed up) alongside recent/saved destinations (`data/DestinationRepository`) and trips (`data/TripRepository`), with `PolyUtil`-encoded route previews (legacy `;` rows still decode); each ride's samples are one gzipped ProtoBuf blob in `ride_telemetry_raw.db` (not backed up). |
| Networking | `AppContainer` (`OkHttpClient`) | Shared `OkHttpClient` powers `DestinationParser` short-link expansion (upgrading legacy `http://` links to `https://`) and `WeatherAlertProvider` Open-Meteo forecasts decoded with `kotlinx.serialization`. |
| UI navigation | `MainActivity`, `ui/MainScreen`, `ui/AppNavigation` | Single-Activity Navigation 3 (`NavDisplay`) inside `NavigationSuiteScaffold` hosts the 4 top-level tabs plus `NavigationSettings`, `Diagnostics`, `RideDetail`, and `TripDetail`. `NavigationActivity` stays separate for Google `NavigationView`. |
| Settings | `data/AppSettingsRepository` | One `@Serializable` value in a DataStore (`settings.json`, backed up). Link state — protection acceptance, bike identity, connection demand — is a second DataStore (`link_state.json`, not backed up). |

## Schema versions

`ridebuddy.db` is at version 2 (adding `Trips`), and `ride_telemetry_raw.db` is at version 1. Their schemas are exported to
`app/schemas`; a change to either needs a new version, a migration, and the new exported schema.

## Sources of truth

Protocol behaviour is checked against the decompiled OEM Aprilia India app, and platform
behaviour against AOSP. The decision records in this folder explain *why*; where they disagree
with those sources, the sources win.

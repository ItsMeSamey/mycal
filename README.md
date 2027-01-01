# MyCal

Android and desktop calendar with an offline agenda, local reminders and automatic private event sync via [MySync](https://github.com/ItsMeSamey/mysync). No external accounts.

## Repeat

Use daily, weekly, monthly or yearly schedules with an optional last date. Invalid calendar dates are skipped. Recurring events follow each device’s local time. Edit and delete affect the entire series. Update both clients before syncing repeating events.

## Android

Switch between Month and Week. Swipe to move by one month or week. Spread horizontally for Week and pinch inward for Month. Spread vertically to expand the rows or pinch vertically to shrink them. Each view remembers its own height. Tap the month to jump, then tap the year to browse years. Tap a day to see events or hold it to create one. Tap an event to change its time, reminder, category or notes. Enable notifications for reminders.

[MyClock](https://github.com/ItsMeSamey/myclock) shows the next three events under Alarms. Install both apps signed with the same key. The read-only Android provider checks the signature and excludes notes. Tapping an event opens MyCal.

## Desktop

See [desktop setup](desktop/README.md) for Linux, Windows and macOS. Keep MyCal running for desktop alerts.

## MySync

On devices linked to the same MySync account, MyCal uses the provider’s own-resource API. Android reconciles on resume, after edits and view changes, and on verified MySync resource wakes. A failed pass or unavailable observer can schedule one delayed recovery job. Concurrent wakes share one active pass and one pending follow-up. Linux reconciles on startup, activation and changes, with a manual retry and bounded recovery. Neither platform uses its clock refresh to poll MySync. No folder selection is required. Previously linked folders remain untouched. Local changes stay on the device when the provider is unavailable. A different account or device identity stops synchronization.

The clients use the private KeyValue resource `mycal-v1` with display name `MyCal`. Each device publishes its own sorted list of winning event revisions at `head/<device>`, together with the Month or Week preference. Revision data lives at `event/<revision name>`. The greatest update timestamp wins per event with revision names breaking ties. Deletions are retained. Zoom, agenda visibility and notification history stay local. A fresh install reads the roster and existing heads before publishing anything.

**Provider requirement.** The upstream client APIs are pinned to MySync `463603db`. That revision has the generic API but derives different identities for Linux and Android. Cross-platform delivery needs a compatible provider that binds installed `/usr/bin/MyCal` to the verified `dev.mycal` principal for this resource. The proposed mapping is under review. Merely installing a client build cannot enable it.

**Source-only compatibility work.** A fresh read-only DescribeOwnerResourceV1 response on the same client generation must identify verified scope 1, capability bit 0 with no bits outside mask 31, a 32-byte binding, family `dev.mycal` and resource `mycal-v1`. Missing or incompatible responses stop the pass before registration, observation or access to events. Even a working ordinary KV service can point at the wrong namespace. No proof is cached. The desktop adapter expects the proposed optional `mysync_v1_resource_describe` ABI with an ODR1 Value. The pinned Kotlin SDK lacks typed discovery, so the Android production adapter stays offline pending the provider owner's binding. The existing Android observer requires a verified receiver wake. The pinned Linux library has no generic own-resource watch. A specialized Control watch cannot subscribe to Calendar. Neither live cross-platform delivery nor a provider release is qualified by the synthetic tests.

## Build

Use JDK 21, Android SDK 37 and Build Tools 37.0.0. The upstream Android UI library also runs build-time asset checks.

```sh
git clone --recurse-submodules https://github.com/ItsMeSamey/mycal.git
cd mycal
cmake -S desktop -B build/desktop
cmake --build build/desktop --parallel 2
ctest --test-dir build/desktop
QT_QPA_PLATFORM=offscreen ./build/desktop/MyCal --exchange-test app/build/qt-exchange
MYCAL_DESKTOP="$PWD/build/desktop/MyCal" ./gradlew :app:testDebugUnitTest --rerun :app:assembleRelease
QT_QPA_PLATFORM=offscreen ./build/desktop/MyCal --exchange-test app/build/qt-exchange
```

Setting `MYCAL_DESKTOP` runs the paired Kotlin and Qt sync test with synthetic API values over stdin and stdout. The two exchange commands around the test run check a desktop to Android to desktop round trip in the ignored build directory. Release APKs require signing. The Android UI uses [SmallThingz/ui](https://github.com/SmallThingz/ui). The desktop client is C++17 with SmallThingz Qt Widgets.

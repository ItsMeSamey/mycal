# MyCal

Android and desktop calendar with an offline agenda, local reminders and shared event files via [MySync](https://github.com/ItsMeSamey/mysync). No external accounts.

## Repeat

Use daily, weekly, monthly or yearly schedules with an optional last date. Invalid calendar dates are skipped. Recurring events follow each device’s local time. Edit and delete affect the entire series. Update both clients before syncing repeating events.

## Android

Switch between Month and Week. Swipe to move by one month or week. Pinch horizontally inward for Week and outward for Month. Spread vertically to expand the rows or pinch vertically to shrink them. Each view remembers its own height. Tap the month to jump, then tap the year to browse years. Tap a day to see events or hold it to create one. Tap an event to change its time, reminder, category or notes. Enable notifications for reminders.

[MyClock](https://github.com/ItsMeSamey/myclock) shows the next three events under Alarms. Install both apps signed with the same key. The read-only Android provider checks the signature and excludes notes. Tapping an event opens MyCal.

## Desktop

See [desktop setup](desktop/README.md) for Linux, Windows and macOS. Keep MyCal running for desktop alerts.

## MySync

1. Pair devices in MySync and configure a dedicated private two-way folder available locally on each device.
2. In Android MyCal, choose Settings → MySync. Select that folder in the system picker. The folder must support reading, writing and renaming files.
3. In desktop MyCal, choose Options → Link MySync and select the matching folder.

MyCal merges local data into the selected folder. MySync handles device pairing and file transport separately. MyCal does not start MySync, require its account credentials or verify that the selected folder is managed. Changes are checked at launch, after edits and periodically. Android background polling is best effort. Open MyCal before relying on a recently synced reminder.

Use a trusted folder. Files contain plain JSON, including notes, old versions and deletions. Disconnecting keeps both copies. Each change creates one immutable revision. The greatest millisecond update time wins per event, with filenames breaking ties. Keep device clocks aligned. Times are stored as instants and displayed in local time.

## Build

Use JDK 21, Android SDK 37 and Build Tools 37.0.0. The upstream Android UI library also runs build-time asset checks.

```sh
git clone --recurse-submodules https://github.com/ItsMeSamey/mycal.git
cd mycal
cmake -S desktop -B build/desktop
cmake --build build/desktop --parallel 2
ctest --test-dir build/desktop
QT_QPA_PLATFORM=offscreen ./build/desktop/MyCal --exchange-test app/build/qt-exchange
./gradlew :app:testDebugUnitTest :app:assembleRelease
QT_QPA_PLATFORM=offscreen ./build/desktop/MyCal --exchange-test app/build/qt-exchange
```

The two exchange commands around the test run check a desktop to Android to desktop round trip in the ignored build directory. Release APKs require signing. The Android UI uses [SmallThingz/ui](https://github.com/SmallThingz/ui). The desktop client is C++17 with SmallThingz Qt Widgets.

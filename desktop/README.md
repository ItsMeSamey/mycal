# MyCal desktop

Native C++17, Qt 6 Widgets and [SmallThingz UI](https://github.com/SmallThingz/ui). Build with CMake 3.21+ and a Qt 6.3+ development kit. Set CMAKE_PREFIX_PATH to the Qt installation when necessary. From the repository root run

```sh
git submodule update --init mysync
# Supply a local Git repository containing the exact pinned SmallThingz UI commit.
bash desktop/prepare-ui-source.sh /path/to/smallthingz-ui
mkdir -p build/desktop-ui
tar -xf mycal-desktop-ui-93f2a8da199f1fcaa49b5b344bd9655dd8389e0c.tar -C build/desktop-ui
cmake -S desktop -B build/desktop -DCMAKE_BUILD_TYPE=Release \
  -DMYCAL_DESKTOP_UI_ROOT="$PWD/build/desktop-ui/widgets"
cmake --build build/desktop --config Release --parallel 2
ctest --test-dir build/desktop -C Release --output-on-failure
```

The generated source tar contains only the pinned desktop Qt closure and licenses, not the Android UI submodule. The Arch package uses the same tar: prepare it in the repository root before ordinary makepkg. Linux native palette builds require KConfigCore 6.23 or newer.

Launch MyCal from the build directory. Windows multi-configuration generators use the Release directory. macOS builds an app bundle. The Linux executable needs the Qt 6 Widgets, Core and GUI libraries and a display plugin.

- Double-click an event title to edit. Double-click empty space or press Ctrl+N to add an event. Activate an agenda entry to edit or delete it. Ctrl+Return saves.
- Choose Month or Week in the toolbar. Page Up and Page Down move by one month or week. Ctrl+T returns to today.
- Double-click a week event to edit it or an empty half-hour slot to create an event. The arrow keys select a slot and Enter opens it.
- Drag over empty time slots to set a duration. Escape cancels. Ctrl+L toggles the agenda. Click the month heading to jump to a date.
- Repeat an event daily, weekly, monthly or yearly. Until includes the chosen date. Editing or deleting affects the whole series.
- Keep MyCal running for reminders. It uses tray notifications or a native message window.
- On Linux, MyCal uses the installed MySync provider through ABI 1 of `libmysync.so.1`. It checks at launch, activation and after edits. A failed check allows up to three delayed reconnects. The ten-second timer updates local reminders and the display only. Options → Sync now with MySync triggers another check. MyCal remains usable offline.
- Both devices must be linked to the same MySync account, with a provider that gives the verified desktop and Android apps access to the same private `mycal-v1` resource. Only a live verified family response permits the first provider identity to be saved locally. See the [MySync requirements](../README.md#mysync). If the account or device changes, sync stops to protect existing events.
- MyCal merges event revisions, including series and deletions, and the Month or Week selection. Agenda visibility and notification history stay local. Existing local entries are retained. Previously linked folders are left untouched and are no longer read or written.
- The data directory and settings.ini use the same location as MyCal 1.0. All times display in local time.

The desktop app links SmallThingz::Widgets and uses DesktopUi, Panel, IconButton, FlatHeader, Pane, SummaryDelegate and FormRows. Qt supplies the native model, keyboard handling, widgets and dialogs.

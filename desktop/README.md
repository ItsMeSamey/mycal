# MyCal desktop

Native C++17, Qt 6 Widgets and [SmallThingz UI](https://github.com/SmallThingz/ui). Build with CMake 3.21+ and a Qt 6.3+ development kit. Set CMAKE_PREFIX_PATH to the Qt installation when necessary. From the repository root run

```sh
git submodule update --init --recursive
cmake -S desktop -B build/desktop -DCMAKE_BUILD_TYPE=Release
cmake --build build/desktop --config Release --parallel 2
ctest --test-dir build/desktop -C Release --output-on-failure
```

Launch MyCal from the build directory. Windows multi-configuration generators use the Release directory. macOS builds an app bundle. The Linux executable needs the Qt 6 Widgets, Core and GUI libraries and a display plugin.

- Double-click an event title to edit. Double-click empty space or press Ctrl+N to add an event. Activate an agenda entry to edit or delete it. Ctrl+Return saves.
- Choose Month or Week in the toolbar. Page Up and Page Down move by one month or week. Ctrl+T returns to today.
- Double-click a week event to edit it or an empty half-hour slot to create an event. The arrow keys select a slot and Enter opens it.
- Drag over empty time slots to set a duration. Escape cancels. Ctrl+L toggles the agenda. Click the month heading to jump to a date.
- Repeat an event daily, weekly, monthly or yearly. Until includes the chosen date. Editing or deleting affects the whole series.
- Keep MyCal running for reminders. It uses tray notifications or a native message window.
- Select Options → Link MySync to merge a dedicated MySync folder, including past revisions and deletions. The app checks for changes every ten seconds and after edits. Disconnecting leaves both copies intact.
- The data directory and settings.ini use the same location as MyCal 1.0. All times display in local time.

The desktop app links SmallThingz::Widgets and uses DesktopUi, Panel, IconButton, FlatHeader, Pane, SummaryDelegate and FormRows. Qt supplies the native model, keyboard handling, widgets and dialogs.

# MyCal desktop

Use Python 3.11 or 3.12 with a graphical desktop on Windows, macOS or Linux. From this directory run the commands for your platform.

### macOS and Linux

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python mycal.py
```

### Windows PowerShell

```powershell
py -m venv .venv
.venv\Scripts\python.exe -m pip install -r requirements.txt
.venv\Scripts\python.exe mycal.py
```

- Pick a day and select **New event** or press Ctrl+N. Ctrl+T selects today. Click an agenda item to edit or delete it.
- Keep MyCal running for reminders. Enable desktop notifications. Without tray support, MyCal opens a reminder window. Quitting stops reminders and sync.
- Events use local display time and absolute timestamps. MyCal saves revisions under the system app data directory for MyCal.
- For cross-device sync, set up MySync separately. Select **Link MySync** and choose a dedicated folder managed by MySync on both devices. Confirm the merge. MyCal checks every 10 seconds and after edits. MySync handles transport between devices.
- The folder stores plain JSON including prior versions and deleted events. Share it only with trusted devices. The latest timestamp wins, then the last filename in lexicographic order. Keep device clocks aligned.
- To disconnect, click **MySync linked** or **MySync offline**. Both copies remain. Linking a different folder merges all local history into it.

Run tests with the virtual environment's Python and `-m unittest -v`. They use temporary folders and an offscreen window.

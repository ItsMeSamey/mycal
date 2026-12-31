"""Run before then after the Android unit tests to check both serializers."""
from pathlib import Path
from events import Calendar

folder = Path(__file__).resolve().parents[1] / "app/build/exchange"
store = Calendar(folder)
if not store.events():
    store.save(dict(title='Café', start=1900000000000, end=1900003600000, reminder=15,
                    color=2, notes='日本語', deleted=False))
    print("Desktop revision written")
else:
    event, = store.events()
    assert (event['title'], event['reminder'], event['notes'], event['start']) == ('Brunch', 30, '日本語', 1900000000000)
    print("Desktop accepted Android edit")

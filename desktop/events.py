import json
import os
import time
from datetime import datetime
from pathlib import Path
from uuid import UUID, uuid4


def millis():
    return time.time_ns() // 1_000_000


def valid(e, name=None):
    try:
        if not isinstance(e, dict) or str(UUID(str(e['id']))) != e['id']:
            return False
        if set(e) != set('id title start end reminder color notes updated deleted'.split()):
            return False
        if name:
            nonce = UUID(name[:-6].split('_')[-1])
            if name != f"{e['id']}_{e['updated']}_{nonce}.mycal":
                return False
        if any(type(e[k]) is not int for k in ('start', 'end', 'updated', 'reminder', 'color')):
            return False
        datetime.fromtimestamp(e['start'] / 1000)
        datetime.fromtimestamp(e['end'] / 1000)
        return (isinstance(e['title'], str) and len(e['title']) <= 160
                and isinstance(e['notes'], str) and len(e['notes']) <= 4096
                and (e['deleted'] or e['title'].strip())
                and 0 <= e['updated'] <= 253402300799999
                and -62135596800000 <= e['start'] < e['end'] <= 253402300799999
                and type(e['deleted']) is bool and 0 <= e['color'] <= 4
                and -1 <= e['reminder'] <= 10080 and e['end'] > e['start'])
    except (KeyError, ValueError, OverflowError, OSError):
        return False


def publish(target, data):
    temp = target.with_name(f'.{uuid4()}.tmp')
    try:
        with temp.open('xb') as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        if not target.exists():
            temp.replace(target)
    finally:
        temp.unlink(missing_ok=True)


class Calendar:
    def __init__(self, directory):
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True)
        self.latest = {}
        self.seen = set()
        self.sync()

    def save(self, event):
        key = event.get('id') or str(uuid4())
        previous = self.latest.get(key, ({'updated': 0}, ''))[0]
        revision = dict(event, id=key, updated=max(millis(), previous['updated'] + 1))
        if not valid(revision):
            raise ValueError('Invalid event')
        name = f"{key}_{revision['updated']}_{uuid4()}.mycal"
        publish(self.directory / name, json.dumps(revision, ensure_ascii=False).encode())
        self.latest[key] = revision, name
        self.seen.add(name)
        return revision

    def sync(self, folder=None):
        changed = False
        for directory in (self.directory, folder):
            if directory is None:
                continue
            names = {p.name for p in directory.iterdir() if p.suffix == '.mycal' and not p.is_symlink() and p.is_file()}
            for name in names - self.seen:
                try:
                    data = (directory / name).read_bytes()
                    event = json.loads(data)
                except (ValueError, FileNotFoundError, RecursionError):
                    continue
                if not valid(event, name):
                    continue
                if directory != self.directory:
                    publish(self.directory / name, data)
                self.seen.add(name)
                key = event['id']
                old, oldname = self.latest.get(key, ({'updated': -1}, ''))
                if (event['updated'], name) > (old['updated'], oldname):
                    self.latest[key] = event, name
                    changed = True
            if directory != self.directory:
                for name in self.seen - names:
                    publish(directory / name, (self.directory / name).read_bytes())
        return changed

    def events(self):
        return sorted((e for e, _ in self.latest.values() if not e['deleted']),
                      key=lambda e: (e['start'], e['title'], e['id']))


def due(event, now):
    return (event['reminder'] >= 0 and not event['deleted']
            and event['start'] - 60000 * event['reminder'] <= now < event['end'])


def on_day(events, day):
    return [e for e in events if datetime.fromtimestamp(e['start'] / 1000).date() <= day
            <= datetime.fromtimestamp((e['end'] - 1) / 1000).date()]

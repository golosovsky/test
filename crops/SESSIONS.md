# Saved sessions

An edit is kept from its first IN mark on, in the app's private storage: `files/sessions/<id>.json`, about 1 KB each. The video isn't copied, only referred to.

**When it is saved:** after every edit (off the main thread, only if something changed), when another video is opened, and in `onStop`, which Android
calls whenever the app leaves the screen. After `onStop` Android may end the process without calling anything else, so nothing is left for later.

**Coming back:** if Android itself ended the app, returning to it restores the edit by itself (`onSaveInstanceState` keeps the session's id). Otherwise tap it in
the Sessions tab. If the video can't be opened any more (moved, deleted, or only shared to Crops once), Crops asks for it, and takes it only if it has the same
number of frames and the same last frame time.

## Format

JSON, written and read with Android's `org.json` and replaced whole or not at all with `AtomicFile`. `SavedSession` in [Sessions.kt](app/src/main/java/dev/crops/Sessions.kt) is the only code that knows it.

```json
{
  "crops_session": 1, "id": "20261222-091500-1a2b", "saved": 1798013700000,
  "video": { "uri": "content://…", "name": "20261219_114857.mp4", "path": "/storage/…", "frames": 5743, "lastUs": 192419000 },
  "clips": [ { "id": 1, "from": 27, "to": 155 } ],
  "picks": [1], "multi": false, "pendingIn": 296, "nextId": 2,
  "frame": 296, "zoom": 5, "tab": "studio",
  "studio": { "edited": true, "at": 900000, "zoom": 4.5, "open": true,
    "rows": [ { "id": 1, "from": 27, "to": 155, "soundFrom": 900000, "soundTo": 5201000, "offset": -900000, "seen": true, "heard": true } ] }
}
```

Frames are numbers in the source, ends included. Times are µs, except `saved` (ms since 1970). `rows` run from the top; `offset` is where the source's time 0 falls on the timeline.

**Extending it:** add an optional field with a default. Older files then still open, and older apps ignore it. Raise `crops_session` only if an older app would get the edit wrong; it then leaves the file alone.

Why not SQLite: there is one writer, a handful of small records and nothing to query. Why not OpenTimelineIO, the editors' exchange format: it can't hold marks,
picks or zooms without private extensions, and has no Android library. It would suit an "open in DaVinci Resolve" export later.

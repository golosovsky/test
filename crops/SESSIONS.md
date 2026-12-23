# Projects (saved sessions)

Every video that is opened is a project, kept from the moment it is read, in the app's private storage: `files/sessions/<id>.json`. The folder and the format keep
their first name, "session", so older files open. The video isn't copied, only referred to. Installing an update over the app keeps them; uninstalling it, or clearing
its data, removes them.

**When it is saved:** when the video opens, after every edit (off the main thread, only if something changed), when another video is opened, and in `onStop`, which Android
calls whenever the app leaves the screen. After `onStop` Android may end the process without calling anything else, so nothing is left for later. All writing runs on one thread
(`Sessions.io`), whichever window it comes from.

**Coming back:** if Android itself ended the app, returning to it restores the project by itself (`onSaveInstanceState` keeps its id). Otherwise tap it in
the projects, behind the file name. If the video can't be opened any more (moved, deleted, or only shared to Crops once), Crops asks for it, and takes it only if it has the same
number of frames and the same last frame time.

**Removing:** only the owner does. The file is renamed to `<id>.json.removed`, which Undo reverses, until the next one is removed. A file that can't be read is listed as such and never changed.

## Format

JSON, written and read with Android's `org.json` and replaced whole or not at all with `AtomicFile`. [Sessions.kt](app/src/main/java/dev/crops/Sessions.kt) is the only code that knows it.

```json
{
  "crops_session": 1, "id": "20261222-091500-1a2b", "saved": 1798013700000,
  "video": { "uri": "content://…", "name": "20261219_114857.mp4", "path": "/storage/…", "frames": 5743, "lastUs": 192419000 },
  "clips": [ { "id": 1, "from": 27, "to": 155 } ],
  "picks": [1], "pendingIn": 296, "nextId": 2,
  "frame": 296, "zoom": 5, "tab": "studio",
  "studio": { "edited": true, "at": 900000, "layers": true,
    "rows": [ { "id": 1, "from": 27, "to": 155, "soundFrom": 900000, "soundTo": 5201000, "offset": -900000, "seen": true, "heard": true } ] },
  "jobs": [ { "id": "20261222-091702-9f3c", "at": 1798013822000, "clips": [ { "id": 1, "from": 27, "to": 155 } ],
    "stages": [ { "what": "export", "state": "failed", "error": "FFmpeg's last lines" } ] } ]
}
```

`tab` is `studio` while the result is in view, and `edited` says that clips were placed by hand rather than back to back; the names are older than the one screen. `soundFrom` and `soundTo` differ from the picture only in projects of 0.17.0
and before; they still sound the same.

Frames are numbers in the source, ends included. Times are µs, except `saved` and `at` of a job (ms since 1970). `rows` run from the top; `offset` is where the source's time 0 falls on the timeline.

**The song and volumes** (optional, since 0.22.0): `music` in `studio`, and in a job's copy, holds the song: `file` (Crops' own copy in `files/music`), `name`, `length`, `offset`, `from`, `to`, `heard`, `volume`. `volume` of a row is in percent, 100 if missing.
A row with `id` 0 is the whole video, while nothing is cut. A song that no project uses is deleted at a later start, a day after it was added at the earliest.

**The crop** (optional, since 0.24.0): `crop` in the project, and in a job's copy, is the part of the picture that is kept: `x`, `y`, `w`, `h` as shares (0 to 1) of the upright picture.

**`jobs`** (optional, since 0.16.0): what was saved or tried, oldest first. Each holds a copy of what it was asked for: `rows` (a timeline), or `clips` (joined in this order), or
neither (the whole video), and a `preset` if it compresses. A stage's `what` is `export` or `compress`; its `state` is `waiting`, `running`, `saved` (with `file`, `name`, `bytes`), `failed` (with `error`) or `cancelled`.
A job that says `running` while this app isn't running it was cut short. The file `sessions/working` names the project being worked for, so a start only has to look at that one to notice.

**Extending it:** add an optional field with a default. Older files then still open, and older apps ignore it. Raise `crops_session` only if an older app would get the edit wrong; it then leaves the file alone.
`testdata/session-0.15.0.json` was written by that version and must keep opening unchanged.

## How many

The list reads every file, several at a time, off the main thread: 500 projects of 12.7 KB (20 clips, 20 rows and 4 jobs each, far more than most) took 142 to 240 ms on the desktop once warm (`SessionsTest.fiveHundredProjects`). Not measured on the phone.

Android lets an app keep reading at most 512 picked videos. Crops stays at 480 (`Access`): past that it gives up first the videos of no project, then those of the projects not used for longest. Their projects stay and
ask for the video. Videos opened with "Open with" or "Share" usually come without lasting permission, so their projects ask too.

Why not SQLite: there is one writer, small records and nothing to query, and one damaged file can't take the others with it. Why not OpenTimelineIO, the editors' exchange format: it can't hold marks,
picks or zooms without private extensions, and has no Android library. It would suit an "open in DaVinci Resolve" export later.

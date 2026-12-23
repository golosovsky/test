# Crops

A minimal Android video clipper. FFmpeg 9.1 runs on the phone and does all the work; the app is a thin layer of glue code.

Version 0.25.0. Where the project stands: [STATE.md](STATE.md). What changed in each version: [CHANGELOG.md](CHANGELOG.md).

**Install:** download [`Crops.apk`](Crops.apk) on the phone, open it, and allow "Install unknown apps" for your browser or file manager when Android asks. The APK is arm64-only and targets the Galaxy S25 FE (Android 11+).

## Use

Crops opens on your projects. A project is one screen, from top to bottom: the preview, the **strip** (what was filmed), the zoom ring, the **result** (what will be saved), and three controls. The design and its reasons: [design/2-second-redesign](design/2-second-redesign/README.md).

| Job | Touches |
|---|---|
| New project, of one video or several | 1: *New Project*, then Android's picker |
| Go on with a project | 1: tap it |
| Add videos | 1: the plus, then the picker |
| Go to another video | 1: tap its tab |
| Full path and details | 1: tap the filled tab; with one video, hold the name |
| Join whole videos | 1: Save, with nothing cut |
| Photo of a frame | 1: tap the shutter |
| Compress the whole video | 1: press Compress, slide up to a preset, let go |
| Cut one clip and save it | 2: hold the shutter; press Save, slide up, let go |
| Cut two clips and save them joined | 3: hold, hold; Save |
| Swap them first | 1 more: hold one in the result and drag it |
| A smaller file as well | none more: slide further up to a preset |
| Put a song under it | 3: the stack button, *Add Sound*, the file |
| Turn a sound down | 1, with the layers open: hold its speaker and slide |

1. **Open:** tap a project to go on with it, or *New Project* and pick one video or several; a name can be typed above it. "Open with" or "Share" from Gallery or My Files (several at once too) make a new project at once. In a project, tap its **name** to rename it, see its videos, and go to another one. With one video, hold the name for its full path and FFmpeg's details.
   **Several videos:** see [below](#projects-of-several-videos).
2. **Scrub (like Samsung Gallery):** drag the strip under the fixed white line. The video follows frame by frame, using ExoPlayer's scrubbing mode. Tap the preview, or ▶, to play.
3. **Zoom:** turn the **ring** under the strip like a lens's focus ring: ridges tick under your thumb, a click marks each zoom level, and a thud tells you you're at either end. You can also pinch. The strip's **time ruler** shows the scale. One tile covers 60 s at the widest, then 30, 10, 5, 2, 1 s, 500, 250, 100 ms, and finally a **single frame**.
4. **Listen with your eyes:** the line along the bottom of the strip is the sound. Each point is pinned to a moment of the video, so you can land on a clap or a word. Its look is in Settings › Timeline › Audio lane: **events** (default: only what rises above the background, see below), a filled **loudness area**, mirrored **bars** of peak level, or a **pencil line**.
5. **Photo:** tap the shutter. It saves the frame in the preview to `Download/crops/snapshots/<name>_snapshot_<yyyyMMdd-HHmmss>_f<frame>.png`: the exact frame, full size and upright, as a **lossless PNG** (16-bit for 10-bit video). Its EXIF date is when that moment was filmed (see [Dates](#dates-when-was-it-filmed)). For an export or a compressed video, the frame comes from the **original** when it's still there and unchanged (see [Origin](#origin-artifacts-know-where-they-came-from)).
6. **Clip, quick:** hold the shutter. The video plays into a clip; let go to end it.
7. **Clip, exact:** hold the shutter and slide up to the lock. The video stops and the finger can go. Scrub to the last frame and tap the shutter. Both ends are included; Back throws the clip away.
8. **The result:** each clip joins it at the end, in its own colour, on the strip as well. Touch it to preview what will be saved: scrub it, play it; the strip above goes along and shows where in the video that is, with a jump at each cut. **Hold** a clip and drag it to change the order.
9. **One clip:** tap it, on the strip or in the result. White grips on the strip trim it, the **bin** at the left removes it, and Save saves only that clip. Tap it again to let go.
10. **Layers** (the stack button): a row for each clip. Hold a clip to move it along, or to another row; the highest row's picture is what you see, and all sound is mixed. The **eye** hides a clip's picture, the **speaker** mutes it; hold the speaker and slide to set how loud it is. More in [STUDIO.md](STUDIO.md).
    **Music:** the row below the clips takes a song. Tap *Add Sound* and pick a file. It is heard as long as there is picture; drag it left past the start to skip its intro, tap it for its grips and the bin. The whole video can have one too, with nothing cut.
11. **Undo**, at the top right, takes back the last edit, one after another.
12. **Save:** press it, slide up to a choice and let go; or tap it, then a choice. Nearest the thumb is the **original**; above it your presets, smaller and smaller, each with about how big the file gets. A preset makes the smaller file straight from the camera's frames (see [Compress](#compress-shrink-a-video-without-a-visible-loss)). With nothing cut the button is **Compress**: the presets alone, for the whole video.
    A card shows each file: next, how far in percent, saved with its size, or failed. Tap it away if it covers something: editing can go on. When all is saved it offers Share and goes by itself. If it fails, it says so and has **Try Again**. Tap Save while it works to cancel: what is saved stays.
13. **Everything made** is behind the button at the left, which shows the latest: photos, exports and smaller files in one grid, newest first, each marked with its length and preset. Tap one to share it, to open it in another app, or to open it in Crops and go on from there.
14. **Projects** ([SESSIONS.md](SESSIONS.md)): every video you open is a project and saves itself from that moment. Tap one to go on with it, hold it to remove it (Undo brings it back). A project whose last work failed, or was cut short because the app was closed, says so and has a **Try Again** button, which runs it as it was asked for then.
15. **Settings** (the gear at the top right): which presets Save offers (at most four), the audio lane, storage, and this run's **log**, to copy or to save in `Download/crops/logs/`. A log over 400k characters (Android's clipboard is limited to about 1 MB) is copied without Android's own chatter.

Files are named `<original name>_<yyyyMMdd-HHmmss>_c<ids>.mp4` in `Download/crops`; a result with clips placed by hand goes to `Download/crops/studio`, compressed ones to `Download/crops/compressed`. Nothing is ever overwritten.

## Projects of several videos

The plus adds videos at any time. From the second on there is a row above the strip with a tab for each: a letter, a picture, its name and its colour. The filled one is on the strip and in the preview; each keeps its place. Tap the filled one for full path, size, length, date, picture and sound, to use all of it as one clip, or to remove it (Undo brings it and its clips back).

- **The result is one,** across all videos: one row of clips, one song, one Save. Scrub or play it and the row, the strip and the preview go along over each cut. With nothing cut it is every video, one after another.
- **Colours** (`Tints.kt`): a video has one of eight hues, 45° apart in OKLCH, a colour space where lightness can change without the hue shifting. Its clips differ only in lightness. Chroma is lowered until the colour exists in sRGB, never clipped, which would bend the hue. `TintsTest` looks at 8040 tints, plain, lighter and darkened: each lies nearest its own video's hue. A ninth video starts the hues over; letters tell them apart. One video alone keeps the palette it had.
- **Shape:** the first video gives it. Others are turned, fitted and set in black in the same single encode; a crop, one per video, catches on the result's shape, so the black goes with one drag. Videos of the first one's shape go through the filters of a single one, unchanged.
- **Speed:** videos are read at the same time, the first before anything else; going to another reads nothing again (desktop: 3 to 14 ms). All share one 64 MB of thumbnails. One video is made by exactly the commands of 0.24.0 (`SameCommandsTest`).
- **Names and dates:** a file of several is called after the project and dated like the first video seen in it; a file or photo of one is called and dated after that one.
- HDR and normal video don't mix: the one that doesn't match the first is refused, with the reason.

## Thumbnails: exact frames, made on demand, kept in memory

At 1 s per tile or finer, the app asks FFmpeg for the frames around what's on screen: one screen-width on either side, at most 450 frames.
- FFmpeg decodes them with the hardware decoder (software if that fails), shrinks each to half the tile's pixel size, turns it upright, and streams raw RGB565 pixels through an in-memory pipe.
- Each picture becomes a Bitmap in Android's `LruCache` (64 MB, oldest dropped first). Nothing is written to storage, and there's no image encoding or decoding.
- Until a frame arrives, its tile shows the nearest keyframe, which Android decodes instantly.
- The thumbnail window uses the same frame-exact cut as the export.

## Audio lane: events above the background

A plain loudness meter is accurate but busy: a street, wind or a hum fills the lane all the time, and a voice is a small bump on top. The **events** look finds the background and shows what rises above it, on FFmpeg's EBU R128 loudness (one point per 100 ms, the same data as the area look, so no extra FFmpeg run):

1. **Baseline (noise floor):** for every point, the 20th percentile of the loudness within ±5 s. That's the local background, drawn as nothing. Being local, it follows the video from a quiet room to a busy street.
2. **Gate:** only what rises more than 2.5 LU (dB) above that floor counts.
3. **Compress:** the rise *r* becomes *r*² / (*r*² + 5²). Speech, 5 to 15 LU over the background, takes most of the height, and a bang still stands above a word. Dividing by the running background and then compressing is the idea of [PCEN](https://arxiv.org/abs/1607.05666), made for hearing speech from afar.

Until 0.22 the line was scaled to the video's loudest events and then *expanded*, which pushed voices down; everything under −60 LUFS was thrown away too, and quiet phone clips lie at −70 to −43. Scored on clean speech at known moments mixed into eight real noises (traffic, park, café, square, bus, car, kitchen, air conditioner; [MS-SNSD](https://github.com/microsoft/MS-SNSD)), the share of moments drawn over a visible height:

| | Speech as loud as the noise | 5 dB louder | 12 dB louder | Noise alone |
|---|---|---|---|---|
| until 0.22 | 0% | 17% | 86% | 1% |
| now | 88% | 97% | 100% | 14% |

The price is the last column: passing cars and clatter show more often. Tried and left out: RNNoise (FFmpeg's `arnndn`), 3 points better in an earlier round at five times the time and with a model to ship; `dynaudnorm`, `speechnorm`, `compand` and `afftdn`, which lit up plain noise 64–76% of the time.

The loudness meter is already on a decibel (log) scale, the scale Premiere Pro's "Logarithmic Waveform Scaling" timeline option switches to. Steps 1–3 run once when the meter's points arrive, off the UI thread: 69–81 ms for an hour of audio on the desktop JVM, a few ms for a typical clip; drawing costs the same as the area look. `ModelTest` checks it on a synthetic quiet room then busy street: the background is ground in both, and the room's events are as tall as the street's.

## Compress: shrink a video without a visible loss

One FFmpeg run per video, the whole file, with the phone's own decoder (MediaCodec) feeding the encoder so the CPU is left to x265/x264. FFmpeg's own decoder steps in if the phone refuses or loses a frame (the finished file's frames are counted), and always for H.264, where the phone lost some: about 6% more CPU time than x264 needs anyway (desktop, 1080p). Every preset:
- keeps the frames as the camera coded them (`-noautorotate`, rotation stays a flag; the app checks it survived and restores it with a stream copy if not),
- keeps the phone's own frame timing (`-fps_mode passthrough`), never upscales and fits 4K into 1080p,
- **copies the AAC soundtrack untouched** (`-c:a copy`: no second generation of loss, no time; other audio becomes AAC 192k),
- keeps the file's tags (`-map_metadata 0`: date, location) and writes the index first (`+faststart`),
- keeps HDR (PQ/HLG) video 10-bit; 8-bit presets are greyed for it and say why.

**Cutting and compressing are one run.** FFmpeg decodes, sends the frames through a chain of filters (cut, join, scale) and encodes them once, so doing it all together costs one encode; doing it in steps costs one for each. Measured with a cut, a crop and Everyday on the three clips below:

| | SSIM | Time (desktop) |
|---|---|---|
| Cut, then crop, then compress: three files | 0.963–0.976 | 2.6–3.4 s |
| Cut and crop, then compress: two files | 0.971–0.979 | 1.7–2.0 s |
| **All in one run** | **0.976–0.982** | **1.0–1.2 s** |

The one run's files are also 7–12% smaller. Many clips still go in batches of four, joined by stream copy without another encode ([below](#export-pipeline-youtube-recommended-upload-settings-sdr-1080p)). The presets keep B-frames there (without them the files are 17–118% bigger); `WorkTest.manyClipsWithEveryPresetJoinExactly` checks that such batches join on the exact tick.

Presets, all in 1080p (the owner's choice: no 720p). Size is the share of the original's bytes; SSIM is luma SSIM against the original, frame for frame (1 = identical); speed is desktop FFmpeg on 4 Xeon cores:

| Preset | FFmpeg video options | Size | SSIM | Speed | For |
|---|---|---|---|---|---|
| **Original** (after a cut) | the export pipeline below | | 0.982–0.987 | | best quality, YouTube |
| **Everyday** | `libx264 -preset veryfast -crf 21` High | 35–38% | 0.979–0.982 | 50–58 fps | looks the same, plays anywhere |
| **Light** | `libx264 -preset veryfast -crf 23` High | 23–25% | 0.973–0.980 | 48–62 fps | sending; softer only up close |
| **Archive** | `libx265 -preset fast -crf 26` Main 10, `hvc1` | 13–18% | 0.975–0.979 | 17–19 fps, about 4 without NEON as on the phone | smallest, very slow; also takes HDR |
| **Cool** (off at first) | `hevc_mediacodec -bitrate_mode vbr -b:v 7M` (10.5M above 30 fps), 1 s GOP | ~50% | phone only | phone only | the phone's video chip: little battery, bigger |

- The expected sizes in Save's menu come from these measurements (`CompressTest.sizesAreAboutRight`). After a preset's first run on the phone, the menu also says how long it will take.
- **Never bigger:** x264 and x265 may not use more bits than the video has (`-maxrate`), and a whole video that is as small already is refused, "Already this small".
- **Gone in 0.23:** Small and Night (x265 at CRF 24: as big as Light, no better to look at, and very slow on the phone) and YouTube (Original has its settings). Old projects that used one are made with Archive or Everyday.
- x264 `faster`, `fast` and `medium` were no better for the size than `veryfast`. The clips: S25 FE, night indoor portrait with motion, morning portrait, morning landscape; 1080p HEVC ~14 Mbit/s, 4–5 s; close-ups compared by eye at 1:1.
- The phone's FFmpeg has no AV1 or Opus encoder and no GPU filters. **Its x265 is built without NEON (ARM SIMD) and only for 10-bit** (`noasm 10bit`): that's why Archive is Main 10, and why it runs about 4.4× slower than a normal x265 (desktop, `asm=0`: 13.1 → 3.0 fps).

## Crop: keep a part of the picture

A frame with thirds over the preview; [design/4-crop](design/4-crop/README.md) says how it feels. It holds for all that is saved from the video, photos too.

- **FFmpeg's `crop` filter, in the same run** as cutting and compressing, before the picture is fitted into 1080p: never an encode of its own. Frames are cut as the camera stored them (sideways) and keep their rotation flag, so the rectangle is turned instead of the picture. `CropTest` compares the result with the source for all four rotations (SSIM 0.982–0.983).
- **Sizes are even,** as video's colour needs. Expected sizes and bit rates fall with the pixels. With a crop and nothing cut, Original has to encode: the camera's picture can only be copied whole.
- **The preview costs nothing extra:** Android moves, scales and clips the player's view; Media3's `Crop` effect would send every frame through the GPU. Without a crop nothing is touched.
- **Photos** are cut after the step to RGB, to the exact pixel. A file remembers its crop (`Origin`), so a photo of a cropped video still comes from the camera's original, cut the same.

## Settings: Timeline, Storage and About

The gear at the top right (or Android's Settings › Apps › Crops, which links to it) opens **Settings**, an AndroidX Preference list in Android's own settings style. **Timeline › Audio lane** picks the loudness area (EBU R128, default), bars or the pencil line (both peak level); the change shows as soon as you go back. **About** shows the version (tap for the changelog) and the FFmpeg build. **Storage:**
- **Phone storage:** free space of total.
- **Crops (as in Android Settings › Apps):** app size, user data and cache from `StorageStatsManager`: the same numbers Android shows for the app.
- **Private folders:** every folder in the app's private storage, plus each folder in its cache (for example `cache/work`, where FFmpeg writes, which is only filled while something is made). Size and file count each.
- **Shared folders:** `Download/crops` (exports) and `Download/crops/logs` (saved logs), size and file count, from MediaStore. Android shows an app only the files that install saved itself.
- **Memory:** thumbnails in RAM (frames, up to 64 MB) and Coil's keyframe preview cache, both freed when the app closes.

Every visit also writes the full breakdown to the log (`storage: ...` lines).

## Dates: when was it filmed

Phone videos carry a `creation_time` (plus Samsung's UTC offset), but Android's camera writes it when recording **stops**: the S25 FE's `20261220_210543.mp4` (named at 21:05:43) is stamped 21:05:49 and lasts 4.73 s. So for files Android's camera wrote (tag `com.android.version`) filming started at stamp − duration; other files are taken as stamped at the start. Crops dates what it makes from that start (`Taken.kt`, tested in `TakenTest`; details in [devices/galaxy-s25-fe/README.md](devices/galaxy-s25-fe/README.md)):

A test helper (`Dates.kt`) checks this rule on every file that the UI and work tests save, so a new way of saving can't forget it.

| Artifact | Date |
|---|---|
| Snapshot of frame *f* | start + *f*'s time in the video (the time the app shows), to the millisecond: EXIF `DateTimeOriginal` + `SubSecTimeOriginal` + `OffsetTimeOriginal`, and MediaStore `DATE_TAKEN` |
| Export of one clip | start + the clip's first frame time |
| Export of several clips joined | the original's `creation_time`, unchanged |
| Compressed video | the original's `creation_time`, unchanged |

Every artifact's origin record also stores when its clips were filmed, so a snapshot of a join, of a compressed video, or of an export of an export is dated at its own moment, even when the original is gone.

Filmed 1 Oct 1991 at 20:00 (recording started) and snapshotted 2.5 s in: 20:00:02.500. The camera's own start-up and finishing leave 1–2 s between the button press (the file name) and the computed start; nothing in the file records it more precisely. MP4 stores whole seconds, so a video's milliseconds are cut by the container (20:00:02); a snapshot keeps them. FFmpeg's automatic metadata copy leaves `creation_time` out, so the app always sets it (`-metadata creation_time=…`). A video without a creation time gives artifacts without one; nothing is invented.

## Origin: artifacts know where they came from

Every export and compressed video carries, in its own MP4 `comment` tag, a small JSON record: the source's URI and full path, its frame count and last frame time (to recognise it), and the source frames the artifact holds, in order (`Origin.kt`). It lives in the file, so there's no database to fall out of step and nothing is lost on reinstall. (Sharing an artifact shares that path too.)

A snapshot of an artifact follows the record back: frame *j* of the artifact is one exact source frame (exports and compression keep every frame). It uses the original only if the artifact still has exactly the frames recorded and the original is readable with the same frame count and timing, and follows chains (an export of a compressed video) up to 4 steps. Anything off, and the snapshot comes from the artifact itself. The log says which, step by step. Originals picked with Open stay readable across restarts (`takePersistableUriPermission`).

## Files: only ever new ones

- The picked video is opened **read-only**.
- FFmpeg writes only into the app's private cache. The finished export is saved through **MediaStore** (`MediaStore.Downloads`): `insert()` always creates a new entry, and if the name is taken Android names the new file `name (1).mp4`.
- The app requests **no storage permission**, so Android's scoped storage blocks it from modifying or deleting any file it didn't create. The only deletes in the code are of its own cache scratch folder.
- Exports and compression keep running when the app is minimized or the screen is off: `WorkService`, Android's foreground service for media processing, shows their progress as a notification.

## Logs

Everything goes to Logcat, which an app can read for itself with `logcat -d -v threadtime` (millisecond timestamp, process and thread on every line). Every line of the app has the tag `crops` and begins with its topic, so one grep finds all there is about it; `LogCopyTest` checks this list against the code.

- `app:` version, phone, SoC, Android, FFmpeg; launched, minimized, notifications. Then the phone in detail (`system:`, `cpu:`, `memory:`, `screen:`, `vibrator:`, `codec:`).
- `startup:` first frame drawn, ms after the process started.
- `video:` what was opened, and its streams.
- `access:` lasting read access to it.
- `probe:` frames, rate, rotation, first and last time.
- `info:` the details asked for by holding the name.
- `project:` one project: saved, restored, tried again, removed.
- `projects:` the list, and how long reading it took.
- `play:` from where, on the strip or the result.
- `pause:` where it stopped: the clock's frame and the one on screen (a frame or two ahead).
- `player:` first picture, errors.
- `cuts:` how each cut of the result played: gaps between frames, the longest wait, when its decoder started.
- `scrub:` from, to, time, seeks.
- `zoom:` the scale, and what the ring played.
- `view:` the strip or the result is looked at.
- `shutter:` locked; how long after the press the video played.
- `clip:` begun, picked, dropped.
- `result:` every edit, and the whole result after it.
- `sound:` the result's mix.
- `song:` a song added: its name, length and size, how long reading it and its curve took; or that it can't be used.
- `crop:` the frame was let go: FFmpeg's crop filter and the size that is kept
- `lane:` the loudness meter and the peaks under the strip.
- `thumbs:` each batch: frames, size, time to the first and to the last.
- `snapshot:` a photo: frame, source, size.
- `work:` each stage of saving: attempt, result, bytes, cancel.
- `export:` the shots and each FFmpeg run.
- `compress:` preset, source, target.
- `background:` whether Android protects the work while minimized.
- `made:` the list of files.
- `says:` every message shown on the screen.
- `frames:` AndroidX JankStats, for each scrub, wheel turn, playback and save: frames, janky ones, median, 95th percentile and worst time.
- `ffmpeg:` one line per run: return code, time, CPU time (user + system), the app's peak memory, then `|` and the command.
- `ffprobe:` the same for reading a file's facts.
- `storage:` where the bytes are, on every visit to Settings.
- `log:` copied or saved.

FFmpeg's own output has the tag `ffmpeg`, in whole lines: always while a file is made, otherwise (thumbnails, the lane, the mix) only when the run fails. Media3's player log has the tags `EventLogger` (the strip; off while scrubbing) and `StudioEvents` (the result).

`tools/log.sh saved.log` shows the app's lines and every error with their time only; `tools/log.sh saved.log pause clip` shows those topics.

Settings › Log copies all of that, plus any crash, or saves it as a new file. A log too long for the clipboard loses Android's lines first, then its middle.

## Frame-exact by construction

- Every frame's real timestamp comes from `ffprobe` (packet index only, no decoding).
- Clips are stored as frame numbers. When you pause or scrub, the player parks exactly on the frame on screen, so the frame you see is the frame you mark.
- Each clip's FFmpeg window starts 0.1 ms before its IN frame and ends halfway between its OUT frame and the next one. FFmpeg measures `-t` from the first frame it keeps, so the end is computed relative to the IN frame. That leaves half a frame of margin on both sides, so timestamp jitter and rounding can't move a cut.

## Tests (no phone needed)

The app's logic is plain Kotlin with no Android dependencies: `Export` (probe, frame timing, FFmpeg commands), `Timeline` (zoom levels, scrub geometry) and `Studio` (clips and how they lie in the result). FFmpeg sits behind the small `Engine` interface: FFmpegKit on the phone, a desktop FFmpeg 9.1 binary in tests. The desktop engine hands out **single-use** input URLs, as FFmpegKit's `saf:` URLs are, so reusing one fails a test. That makes every feature testable on a computer:

- `ModelTest`: waveform peaks exact at every span, strip time matching frame times and time ↔ strip position round-trips at every zoom level, FFmpeg's loudness output parsed, frame mapping, strip position round-trips at every zoom level, marks starting exactly at the playhead, IN/OUT and selection numbering.
- `CompressTest`: runs every software preset's own command line on the camera clip (in parallel) and checks every output frame against the source in order, the phone's frame timing, the rotation flag, codec / 10-bit (every x265 preset, like the phone's 10-bit-only x265) / `hvc1`, the AAC soundtrack copied bit for bit, `+faststart`, a smaller file and SSIM above 0.975. FFmpeg's own progress reports must only go forward and end at the last frame. Plus the hardware preset's command line and HDR handling.
- `ExportTest`: runs the app's own command lines on a real camera clip. It identifies **every output frame** against the source (13 single-frame to full-clip cuts, plus a 4-clip join in pick order) and checks for no gaps, A/V lengths, rotation, H.264 High / AAC 384k / faststart. Thumbnail windows streamed through memory must be byte-identical to the same frames from a whole-clip run, and upright. The waveform must cover the clip, be silent before the camera's audio starts (59 ms in) and loud after it; the loudness meter must give a point every 100 ms whose loudest moment lines up with the loudest peak; the (i) details must list codec, size, frame rate and rotation.
- `TakenTest`: the date math with hand-written expected values: the 1991 example, milliseconds kept (never rounded up), roll-over of second, minute, hour, day, month and year at once, leap days (2024, 2000, not 1900 or 2023), dates before 1970, 5000 irregular frame times against `java.time`, one-clip vs joined exports, no creation time (nothing invented, MP4's zero date ignored), Samsung's UTC offset tag, EXIF local time across midnight and the year boundary, and the phone's zone (with summer time) when the video has no offset.
- `OriginTest`: the origin record round-trips through the comment tag; export frames map to source frames in pick order; chains of artifacts; every fallback (original gone, changed frame count, changed timing, artifact re-cut, not an artifact, loops).
- `RulerTest`: ruler labels never crowd at any zoom level, the scale follows the zoom, labels carry just the digits they need.
- `ArtifactTest`: on the camera clip, a one-clip export is dated at its first frame (through the rotation fix-up copy too), a join and a compressed video keep the original's date, both carry their origin; snapshots of 5 frames are **bit-identical** to the same frame decoded independently, 1080×1920 upright PNG; a snapshot of a join resolves to the right original frame, and the fallback from the export itself is that same moment.
- `SeveralUiTest`, `SeveralTest`, `TintsTest`, `SameCommandsTest`: projects of several videos. By finger from the start screen to the saved file, adding, switching, removing and Undo, details, refusals, a missing video; frames against their own source across shapes; the colours; and that a single video is still made by the same commands.
- `StudioTest`: the rules of the result (joining, reordering, trimming, walls, one shared offset for picture and sound, rows covering each other, undo), 300 random edit sessions against brute force, clip colours, and FFmpeg's audio mix against one computed in the test.
- `StudioExportTest`: exported results taken apart: every frame identified against the source and in its place to 25 µs, black where the timeline is empty, sound in sync with the preview's mix; overlaps, gaps, hidden and muted clips, 20 clips, random edits.
- `ResultUiTest`: the result by finger on the real activity: scrubbing, reordering in one row, layers, 20 clips scrolled to the last row, the white line on every pixel row, eye and speaker, saving; and the sound that reaches the speaker is the mix, sample for sample, across a cut; muting while it plays reloads nothing and never moves the position.
- `CropTest`: the crop: its arithmetic, FFmpeg's output against the source in all four rotations, photos, projects, and the frame under a finger.
- `WorkTest`: cutting, joining and compressing as one run and one file, with every preset; failing, cancelled, or cut short by the app being killed, it saves nothing, and Try again makes it anew. Cancel is over at once though FFmpeg needs seconds to stop.
- `SessionsTest`: the save format (every field back, unknown ones ignored, damaged files shown and left alone), a file written by 0.15.0 opening unchanged, and on the real activity: a project from the moment a video opens, one that survives Android ending the app, a missing video, a wrong one, removal and Undo, a failed and a cut-short export run again after the edit has moved on, and the list read with 500 projects.
- `UiTest`, `SaveUiTest`, `CompressUiTest`: the real activity on Robolectric (Android 16, S25 FE screen size), with real frames as thumbnails, everything through a finger (`Phone`) that counts its touches. `UiTest`: the strip, ruler and zoom ring detent by detent; the audio lane pinned to its moments for all four looks and at single-frame zoom; every tile showing its exact FFmpeg frame; holding, locking and too short a hold; trimming with the grips. `SaveUiTest`: how many touches each job in the table above takes; saving one clip and all of them, frame by frame; photos bit for bit against FFmpeg's own frame, dated to the millisecond; what was made. `CompressUiTest`: compressing, cancelling, opening the result; Settings and the log. Saving goes through a fake MediaStore that fails the test on any update or delete. A screenshot of each step goes to `app/build/screens/`.

```
crops/tools/setup.sh                 # once per machine/session: JDK 21, Android SDK, FFmpeg 9.1, checks testdata/
cd crops && ./gradlew testDebugUnitTest
```

`tools/setup.sh` installs the desktop FFmpeg the tests use: **9.1, the phone's own release**, pinned package by package (`tools/env/ffmpeg-9.1-linux-64.lock`, conda-forge) into `.tools/ffmpeg/bin`. Gradle finds it and the reference clip `testdata/20261220_210543.mp4` (the three S25 FE clips are committed in `testdata/`) by itself; `FFMPEG_DIR` and `CROPS_TEST_VIDEO` still override them.

Four test classes run at a time, each in its own process, and the cut checks on separate threads. More at once gains nothing on 4 CPUs (measured: 180 s with six, 194 s with four).

Most of the time went into FFmpeg making the same files again, so what it made is kept in `app/build/known` and used again while the command, its input files and FFmpeg itself are the same (`Known.kt`). Change any of them and it really runs. What is tested by watching or cancelling a save always runs. The whole suite, 122 tests on 4 CPUs, took 8 min 11 s before; it now takes about 2 min 25 s, or 6 min 30 s with nothing kept. `CROPS_FRESH=1` has everything really run, every time, for a release or when in doubt (10 min with the release build); `app/build/known/log.txt` lists what ran and took long.

Without FFmpeg or the clip, the FFmpeg-backed tests are skipped (not failed). Not covered off-device: MediaCodec itself, the on-screen video (Robolectric can't decode it), Android's real MediaProvider, and `logcat`.

## Performance

`tools/profile.py` replays the exact FFmpeg command lines the tests ran (`ExportTest` saves them to `app/build/ffmpeg-commands.jsonl`, `CompressTest` to `app/build/ffmpeg-commands-compress.jsonl`): `hyperfine` for wall time, `perf` for CPU time per FFmpeg thread.

```
FFMPEG_DIR=... CROPS_TEST_VIDEO=... ./gradlew testDebugUnitTest --tests dev.crops.ExportTest --tests dev.crops.CompressTest
FFMPEG_DIR=... CROPS_TEST_VIDEO=... python3 tools/profile.py            # or: python3 tools/profile.py compress:hevc
```

Desktop software decode/encode, 4.7 s 1080p HEVC camera clip, 4-core Xeon:

| Command | Wall time | Where the CPU goes |
|---|---|---|
| Thumbnails, whole clip (142 frames) | 583 ms (was 638) | ~95% HEVC decoder, ~3% scale + turn + RGB565, ~0.2% pipe |
| Software export, whole clip | 2.04 s | ~70% x264 (its threads show as `fc0`), ~25% HEVC decoder |
| Rotation remux (stream copy) | 29 ms | file I/O |

Decoding is the floor for thumbnails, so the one flag worth having was `-skip_loop_filter all`: the decoder skips HEVC deblocking (about 9% less time; PSNR 41 dB against the deblocked thumbnails, invisible at tile size). On the phone, hardware decoding runs first and ignores that flag; its timings come from the phone's log (thumbnail and export lines, plus FFmpeg's `-benchmark`).

## Design

Black, white and grey, always dark: the only colours are the video's and the clips'. The typeface is Geist, bundled, because the app has no network permission. Underneath it is Google's [Material 3 Expressive](https://m3.material.io/) through Material Components, its roles mapped to the app's greys in `themes.xml`, so sheets, dialogs and lists follow. From Vercel's [Web Interface Guidelines](https://vercel.com/design/guidelines), the parts that apply to an app: fixed-width digits for timecodes, no layout shift, designed empty states, colour never the only cue (clips have numbers, choices a check), labelled icons, and locale-aware sizes and dates. Before changing it: [DESIGN.md](DESIGN.md). The concept and its pictures are in [design/2-second-redesign](design/2-second-redesign/README.md).

## Building blocks (no custom UI widgets)

| Need | Piece |
|---|---|
| FFmpeg 9.1, 16 KB page-aligned, MediaCodec + libx264, `saf:` content-URI protocol | [`com.antonkarpenko:ffmpeg-kit-min-gpl:3.0.0`](https://github.com/sk3llo/ffmpeg_kit_flutter_android) |
| File picker | `ActivityResultContracts.OpenMultipleDocuments` (system DocumentsUI) |
| Probe parsing | `ffprobe -of json` + Android's built-in `org.json` |
| Saving to Download/crops (never overwrite) | `MediaStore.Downloads` insert |
| Logs | Logcat (`android.util.Log`, FFmpegKit's own printing) + `logcat -d`; copy via `ClipboardManager` |
| Frame timing | AndroidX JankStats (`androidx.metrics:metrics-performance`) |
| Sheets (projects, what was made) | Material `BottomSheetDialog` |
| Their lists | MediaStore query + RecyclerView rows; frames from Coil `coil-video` |
| Settings | AndroidX Preference, `StorageStatsManager` |
| Time display | `DateUtils.formatElapsedTime` |
| Preview + exact seeking + scrub bar | AndroidX Media3 ExoPlayer + `PlayerView` |
| Scrub strip | RecyclerView with a centre playhead; marks via `RecyclerView.ItemDecoration` |
| Exact thumbnails | FFmpeg → `ParcelFileDescriptor.createPipe()` → `Bitmap` in `android.util.LruCache` |
| Instant previews | Coil 3 `coil-video` (hardware `MediaMetadataRetriever`, nearest keyframe) |
| Frame-by-frame scrubbing | Media3 `ExoPlayer.setScrubbingModeEnabled` |
| Pinch zoom | `ScaleGestureDetector` |
| Zoom ring | RecyclerView + `LinearSnapHelper` (drag, fling, detents) + the system's stretch overscroll and `EdgeEffect` (end stops) + Vibrator composition primitives `LOW_TICK`/`CLICK`/`THUD` (fallback: `HapticFeedbackConstants`); only the ridges are drawn here. Material `Slider`, Wear rotary pickers and GitHub wheel/ruler pickers were reviewed: none has detents with haptics |
| Time ruler | `RecyclerView.ItemDecoration`, 1-2-5 spacing plus 15/30 s and minute steps (`Ruler` in `Timeline.kt`); Media3's `DefaultTimeBar` has no ticks or zoom |
| Snapshots | FFmpeg: exact frame → PNG (`-c:v png`, swscale `accurate_rnd+full_chroma_int`), EXIF via Jetpack `ExifInterface`. Media3's frame extractor and `MediaMetadataRetriever` give 8-bit only |
| Photos in them | RecyclerView `GridLayoutManager` with a `SpanSizeLookup`; thumbnails via Coil |
| Compress | FFmpeg `libx265` / `libx264` / `hevc_mediacodec`, FFmpegKit's statistics callback for progress, `FFmpegKit.cancel()`, the same MediaStore insert as exports |
| Audio lane | Events: the area's loudness points, with a rolling-percentile baseline, gate and compression (`Events` in `Wave.kt`). Bars and line: FFmpeg `aresample=8000:async=1:first_pts=0` → 16-bit PCM through the same in-memory pipe. Area: FFmpeg `ebur128` + `ametadata` (EBU R128 momentary loudness every 100 ms). Drawn in a `RecyclerView.ItemDecoration` (`drawLines` for bars, one `Path` with `CornerPathEffect` for line and area); the look is an AndroidX `ListPreference`. [Amplituda](https://github.com/lincollincol/Amplituda) (bundles a second FFmpeg) and [WaveformSeekBar](https://github.com/massoudss/waveformSeekBar) (not timeline-aligned) were reviewed. |
| File info (i) | `ffprobe -show_format -show_streams -of json` + `MaterialAlertDialogBuilder` |
| Typeface | [Geist and Geist Mono](https://github.com/vercel/geist-font), bundled: the app has no network permission |
| Row of videos | `HorizontalScrollView` with a layout per tab (`FileTabs`) |
| Colours of several videos | OKLCH to sRGB in a page of arithmetic (`Tints`): Android's `ColorUtils` has only HSL and Lab, where lightness shifts blue towards purple |
| Shutter, result row | Two views of our own (`Shutter`, `ResultView`), on `GestureDetector`, `OverScroller` and `ScaleGestureDetector` |

**Reviewed again for 0.23, every file.** The date's UTC offset is now read and written by `java.time`. Kept by hand, with the reason:
- The noise floor's quickselect: Android's `Arrays.sort` took 106 ms instead of 72 for an hour of sound.
- The timeline model, the ruler, the shutter and the result row: nothing ready-made does what they do.
- The mix for the preview: Media3's `CompositionPlayer` would replace it, but is still experimental ([STUDIO.md](STUDIO.md)).
- For the crop: FFmpeg's `crop` filter cuts; the frame is our own view (`CropView`), as the known crop libraries (uCrop, Android-Image-Cropper) work on still pictures.

## Export pipeline (YouTube recommended upload settings, SDR 1080p)

One clip goes through one encode, below. Several go through batches of four, which take less memory and time, joined by stream copy together with FFmpeg's mix of the sound: [STUDIO.md](STUDIO.md#measured-so-far-desktop-ffmpeg-91-the-142-frame-reference-clip). Hardware path, tried first (paths are in the app's cache):

```
ffmpeg [-c:v hevc_mediacodec -ndk_codec 1 -noautorotate -ss IN₁ -t LEN₁ -i saf:…]  … one per clip …
  -filter_complex "[0:v][0:a][1:v][1:a]…concat=n=N:v=1:a=1[cv][ca];
                   [cv]scale=<fit 1920x1080 / 1080x1920, never upscale>,format=nv12[v]"
  -map [v] -map [ca] -fps_mode passthrough
  -c:v h264_mediacodec -ndk_codec 1 -profile:v high -bitrate_mode vbr -b:v 8M|12M -g <1 s>
  -c:a aac -b:a 384k -ar 48000 -ac 2 -aac_rc abr  encoded.mp4
ffmpeg -display_rotation:v:0 -90 -i encoded.mp4 -map 0 -c copy -movflags +faststart final.mp4
→ copied into a new MediaStore.Downloads item in Download/crops
```

- `-noautorotate` keeps frames as the camera coded them (landscape plus a rotation flag), so nothing gets rotated per frame. For your 1080p files the scale step does nothing, so frames go straight from the hardware decoder to the hardware encoder.
- The concat filter drops the rotation flag. A second step restores it with `-display_rotation`; that step is a stream copy with no re-encode, plus `+faststart`.
- Bitrate follows YouTube's table: 8 Mbps at 1080p up to 30 fps, 12 Mbps above 30 fps (5/7.5 Mbps at 720p).
- The hardware decoder is FFmpeg's `<codec>_mediacodec`. If it doesn't exist or the hardware codec refuses the job, the same job runs in software: `libx264 -preset veryfast -crf 20 -maxrate … -bf 0 -g <½ s>`: YouTube's closed GOP of half the frame rate, but no B-frames, so that batches join on the exact tick.

## Reference input (Galaxy S25 FE camera, Android 17)

Everything known about the phone (codecs, FFmpeg build, screen, camera files, on-device timings, the three reference clips) is in [devices/galaxy-s25-fe/README.md](devices/galaxy-s25-fe/README.md).

`20261220_210543.mp4`: HEVC Main (8-bit) `hvc1`, 1920×1080 (coded 1088), SDR BT.709, 30 fps, about 14 Mbps, B-frames, display matrix rotation −90 (portrait). Audio: AAC-LC 48 kHz stereo at 256 kbps, starting 59 ms after the video.

Tested with FFmpeg 9.1 (desktop build, software encoder) on this file. A 1.000–3.000 s cut gives exactly 60 frames and 2.000 s of video and audio, both starting at 0. The output is H.264 High 1920×1080 with rotation −90 and 384 kbps audio, and joining parts keeps the rotation.

## Credits

App icon: 🌾 "sheaf of rice" from [Noto Emoji](https://github.com/googlefonts/noto-emoji) by Google, Apache License 2.0. Typeface: Geist by Vercel, SIL Open Font License 1.1 (in the APK under `assets/licenses`).

## Build

```
crops/tools/setup.sh && cd crops && ./gradlew assembleRelease   # JDK 21 + Android SDK (platform 37.2)
```

The APK is signed with the key in `signing/crops-debug.keystore`, so a build from any machine installs as an update.

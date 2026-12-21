# Crops

A minimal Android video clipper. FFmpeg 9.1 runs on the phone and does all the work; the app is a thin layer of glue code.

Version 0.7.0. What changed in each version: [CHANGELOG.md](CHANGELOG.md).

**Install:** download [`Crops.apk`](Crops.apk) on the phone, open it, and allow "Install unknown apps" for your browser or file manager when Android asks. The APK is arm64-only and targets the Galaxy S25 FE (Android 11+).

## Use

1. **Open:** the system file picker opens on launch. You can also use "Open with" or "Share" from Gallery or My Files.
2. **Scrub (like Samsung Gallery):** drag the thumbnail strip left or right under the fixed white playhead. The video follows frame by frame, using ExoPlayer's scrubbing mode.
3. **Zoom:** turn the **zoom wheel** like a lens's focus ring (one haptic click per level; tap a level to jump to it), or pinch the strip. One tile covers 60 s at the widest zoom, then 30 s, 10 s, 5 s, 2 s, 1 s, 500 ms, 250 ms, 100 ms, and finally a **single frame**. A one-tile swipe moves that much, so you can cross minutes zoomed out and nudge single frames zoomed in.
4. **Listen with your eyes:** the line along the bottom of the strip is the audio, like an editor's audio lane. It follows the zoom, so you can spot a clap or a word and land on its exact frame. Each point is pinned to a moment of the video, so it slides with the thumbnails without changing shape. Choose its look in ⚙ Settings › Timeline › Audio lane: a filled **loudness area** (default), mirrored **bars** of peak level, or a **pencil line** of peak level.
5. **Set IN / Set OUT:** marks the frame under the playhead (both inclusive). The red IN mark and the clips (`#1`, `#2`) are drawn over exactly their frames at every zoom level, so a mark starts right at the white line. Zoomed out, a frame is just a few pixels wide; at one frame per tile it fills the tile. Each clip also gets a chip below the strip. Selected clips turn green, on the strip and on their chips.
6. **Select:** tap a chip to select it on its own (the player jumps to its first frame). Long-press to start multi-select; chips then show their pick order ① ② ③ … Tap the ✕ on a chip to delete it.
7. **Export:** writes to `Download/crops/<original name>_<yyyyMMdd-HHmmss>_c<ids>.mp4`. With several clips selected, they're joined into one file in pick order, e.g. `…_c2-c1.mp4`.
8. **Viewing room 🎦:** every export, newest first. Tap one to play it in the same player; back on **Crops 🌾**, your video returns at the same frame. New exports show a badge on the tab.
9. **Logs 🪵:** this session's live log, a row that saves it as a file in `Download/crops/logs/`, and every saved log. Tap a row to copy its contents, then paste it anywhere (an agent, a chat). Very long logs keep their newest 400k characters, because Android's clipboard is limited to about 1 MB.
10. **(i):** the full path and FFmpeg's details of the video on screen (source or export), with Copy.

## Thumbnails: exact frames, made on demand, kept in memory

At 1 s per tile or finer, the app asks FFmpeg for the frames around what's on screen: one screen-width on either side, at most 450 frames.
- FFmpeg decodes them with the hardware decoder (software if that fails), shrinks each to half the tile's pixel size, turns it upright, and streams raw RGB565 pixels through an in-memory pipe.
- Each picture becomes a Bitmap in Android's `LruCache` (64 MB, oldest dropped first). Nothing is written to storage, and there's no image encoding or decoding.
- Until a frame arrives, its tile shows the nearest keyframe, which Android decodes instantly.
- The thumbnail window uses the same frame-exact cut as the export.

## Settings: Timeline, Storage and About

The ⚙ button (or Android's Settings › Apps › Crops, which links to it) opens **Settings**, an AndroidX Preference list in Android's own settings style. **Timeline › Audio lane** picks the loudness area (EBU R128, default), bars or the pencil line (both peak level); the change shows as soon as you go back. **About** shows the version (tap for the changelog) and the FFmpeg build. **Storage:**
- **Phone storage:** free space of total.
- **Crops (as in Android Settings › Apps):** app size, user data and cache from `StorageStatsManager`: the same numbers Android shows for the app.
- **Private folders:** every folder in the app's private storage, plus each folder in its cache (for example `cache/export`, the export scratch, which only exists during an export). Size and file count each.
- **Shared folders:** `Download/crops` (exports) and `Download/crops/logs` (saved logs), size and file count, from MediaStore. Android shows an app only the files that install saved itself.
- **Memory:** thumbnails in RAM (frames, up to 64 MB) and Coil's keyframe preview cache, both freed when the app closes.

Every visit also writes the full breakdown to the log (`storage: ...` lines).

## Files: only ever new ones

- The picked video is opened **read-only**.
- FFmpeg writes only into the app's private cache. The finished export is saved through **MediaStore** (`MediaStore.Downloads`): `insert()` always creates a new entry, and if the name is taken Android names the new file `name (1).mp4`.
- The app requests **no storage permission**, so Android's scoped storage blocks it from modifying or deleting any file it didn't create. The only deletes in the code are of its own cache scratch folder.

## Logs

Everything goes to Logcat, which an app can read for itself with `logcat -d -v threadtime` (millisecond timestamp, process and thread on every line):
- Tag `crops`: device, SoC, Android and FFmpeg versions; the phone's H.264/HEVC codecs; the opened file; ffprobe results and how long each took; first frame on screen (ms since open); every zoom, scrub (frames covered, time, seeks), IN/OUT mark and selection; each thumbnail batch (frames, size, time to first and last frame, hardware or software); each export attempt with its timing and result, and the copy to Downloads.
- Tag `ffmpeg-kit`: FFmpeg's complete output for every run, plus the command line, return code and duration. Every run has `-benchmark`, so FFmpeg also reports its own user/system/real time and peak memory.
- Tag `EventLogger`: Media3's player log (decoder chosen, video size, dropped frames), off while scrubbing so it doesn't flood.

- `frames [...]` lines (AndroidX JankStats): for each scrub, wheel turn, playback, export and tab, the frame count, janky frames, and median / 95th percentile / worst frame time. Plus `startup: first frame drawn N ms after process start`.

The Logs tab copies all of that, plus any crash, or saves it as a new file.

## Frame-exact by construction

- Every frame's real timestamp comes from `ffprobe` (packet index only, no decoding).
- Clips are stored as frame numbers. When you pause or scrub, the player parks exactly on the frame on screen, so the frame you see is the frame you mark.
- Each clip's FFmpeg window starts 0.1 ms before its IN frame and ends halfway between its OUT frame and the next one. FFmpeg measures `-t` from the first frame it keeps, so the end is computed relative to the IN frame. That leaves half a frame of margin on both sides, so timestamp jitter and rounding can't move a cut.

## Tests (no phone needed)

The app's logic is plain Kotlin with no Android dependencies: `Export` (probe, frame timing, FFmpeg commands), `Timeline` (zoom levels, scrub geometry) and `Session` (marks, clips, selection order). FFmpeg sits behind the small `Engine` interface: FFmpegKit on the phone, a desktop FFmpeg 9.1 binary in tests. The desktop engine hands out **single-use** input URLs, as FFmpegKit's `saf:` URLs are, so reusing one fails a test. That makes every feature testable on a computer:

- `ModelTest`: waveform peaks exact at every span, strip time matching frame times and time ↔ strip position round-trips at every zoom level, FFmpeg's loudness output parsed, frame mapping, strip position round-trips at every zoom level, marks starting exactly at the playhead, IN/OUT and selection numbering.
- `ExportTest`: runs the app's own command lines on a real camera clip. It identifies **every output frame** against the source (13 single-frame to full-clip cuts, plus a 4-clip join in pick order) and checks for no gaps, A/V lengths, rotation, H.264 High / AAC 384k / faststart. Thumbnail windows streamed through memory must be byte-identical to the same frames from a whole-clip run, and upright. The waveform must cover the clip, be silent before the camera's audio starts (59 ms in) and loud after it; the loudness meter must give a point every 100 ms whose loudest moment lines up with the loudest peak; the (i) details must list codec, size, frame rate and rotation.
- `UiTest`: the real activity on Robolectric (Android 16, S25 FE screen size), with real frames as thumbnails. It drags the strip with touch events, turns the zoom wheel detent by detent, marks, multi-selects (chips must turn green), exports, checks the exported frames, plays an export in the Viewing room, copies and saves logs in the Logs tab, returns to the source at the same frame, checks Settings (including the Audio lane choice), proves the audio lane is pinned (scrolled a few pixels, every drawn moment keeps its height, for all three looks and at single-frame zoom), and saves a screenshot of each step to `app/build/screens/`. Saving goes through a fake MediaStore that fails the test on any update or delete. A second export of the same clips must produce a new file and leave the first one's bytes unchanged. Every tile on screen must show its exact FFmpeg frame. The test also checks what the log records.

```
FFMPEG_DIR=/path/to/ffmpeg-9.1/bin CROPS_TEST_VIDEO=/path/to/camera-clip.mp4 ./gradlew testDebugUnitTest
```

Tests run in parallel: one JVM per test class, and the cut checks on separate threads (about 27 s for the whole suite on 4 CPUs).

Without those two variables, the FFmpeg-backed tests are skipped. Not covered off-device: MediaCodec itself, the on-screen video (Robolectric can't decode it), Android's real MediaProvider, and `logcat`.

## Performance

`tools/profile.py` replays the exact FFmpeg command lines the tests ran (`ExportTest` saves them to `app/build/ffmpeg-commands.jsonl`): `hyperfine` for wall time, `perf` for CPU time per FFmpeg thread.

```
FFMPEG_DIR=... CROPS_TEST_VIDEO=... ./gradlew testDebugUnitTest --tests dev.crops.ExportTest
FFMPEG_DIR=... CROPS_TEST_VIDEO=... python3 tools/profile.py
```

Desktop software decode/encode, 4.7 s 1080p HEVC camera clip, 4-core Xeon:

| Command | Wall time | Where the CPU goes |
|---|---|---|
| Thumbnails, whole clip (142 frames) | 583 ms (was 638) | ~95% HEVC decoder, ~3% scale + turn + RGB565, ~0.2% pipe |
| Software export, whole clip | 2.04 s | ~70% x264 (its threads show as `fc0`), ~25% HEVC decoder |
| Rotation remux (stream copy) | 29 ms | file I/O |

Decoding is the floor for thumbnails, so the one flag worth having was `-skip_loop_filter all`: the decoder skips HEVC deblocking (about 9% less time; PSNR 41 dB against the deblocked thumbnails, invisible at tile size). On the phone, hardware decoding runs first and ignores that flag; its timings come from the phone's log (thumbnail and export lines, plus FFmpeg's `-benchmark`).

## Design

Google's [Material 3 Expressive](https://m3.material.io/) through Material Components 1.14, which the app already shipped: `Theme.Material3Expressive.DynamicColors.Dark` (spring motion, shape-morphing buttons, colours from the wallpaper), always dark like an editing suite, the expressive bottom navigation bar and the wavy progress bar. From Vercel's [Web Interface Guidelines](https://vercel.com/design/guidelines), the parts that apply to an app: fixed-width digits for timecodes, a tap alternative for every gesture (wheel labels), no layout shift (the tabs share one area at the editor's height), designed empty states, colour never the only cue (selected clips also have a check and a pick number), labelled icons, and locale-aware sizes and dates.

The redesign doesn't touch FFmpeg: the 77 command lines the tests build are byte-identical before and after it. On the phone, the `frames [...]` log lines measure whether the UI keeps up.

## Building blocks (no custom UI widgets)

| Need | Piece |
|---|---|
| FFmpeg 9.1, 16 KB page-aligned, MediaCodec + libx264, `saf:` content-URI protocol | [`com.antonkarpenko:ffmpeg-kit-min-gpl:3.0.0`](https://github.com/sk3llo/ffmpeg_kit_flutter_android) |
| File picker | `ActivityResultContracts.OpenDocument` (system DocumentsUI) |
| Probe parsing | `ffprobe -of json` + Android's built-in `org.json` |
| Saving to Download/crops (never overwrite) | `MediaStore.Downloads` insert |
| Logs | Logcat (`android.util.Log`, FFmpegKit's own printing) + `logcat -d`; copy via `ClipboardManager` |
| Frame timing | AndroidX JankStats (`androidx.metrics:metrics-performance`) |
| Tabs | Material `BottomNavigationView` (Expressive style), badge via `BadgeDrawable` |
| Exports and logs lists | MediaStore query + RecyclerView rows; frames from Coil `coil-video` |
| Settings | AndroidX Preference, `StorageStatsManager` |
| Time display | `DateUtils.formatElapsedTime` |
| Preview + exact seeking + scrub bar | AndroidX Media3 ExoPlayer + `PlayerView` |
| Scrub strip | RecyclerView with a centre playhead; marks via `RecyclerView.ItemDecoration` |
| Exact thumbnails | FFmpeg → `ParcelFileDescriptor.createPipe()` → `Bitmap` in `android.util.LruCache` |
| Instant previews | Coil 3 `coil-video` (hardware `MediaMetadataRetriever`, nearest keyframe) |
| Frame-by-frame scrubbing | Media3 `ExoPlayer.setScrubbingModeEnabled` |
| Pinch zoom | `ScaleGestureDetector` |
| Zoom wheel | RecyclerView ruler + `LinearSnapHelper` + system haptic ticks + fading edges (no maintained library exists) |
| Audio lane | Bars and line: FFmpeg `aresample=8000:async=1:first_pts=0` → 16-bit PCM through the same in-memory pipe. Area: FFmpeg `ebur128` + `ametadata` (EBU R128 momentary loudness every 100 ms). Drawn in a `RecyclerView.ItemDecoration` (`drawLines` for bars, one `Path` with `CornerPathEffect` for line and area); the look is an AndroidX `ListPreference`. [Amplituda](https://github.com/lincollincol/Amplituda) (bundles a second FFmpeg) and [WaveformSeekBar](https://github.com/massoudss/waveformSeekBar) (not timeline-aligned) were reviewed. |
| File info (i) | `ffprobe -show_format -show_streams -of json` + `MaterialAlertDialogBuilder` |
| Clips, selection, buttons, progress | Material 3 `Chip`/`ChipGroup`, `MaterialButton`, `LinearProgressIndicator` |

## Export pipeline (YouTube recommended upload settings, SDR 1080p)

All selected clips go through one encode. Each clip is its own trimmed input of the same file (with a fresh read-only `saf:` URL each), the `concat` filter joins them in pick order, and one encoder writes the result. There are no intermediate parts, so A/V sync is exact at every join. Hardware path, tried first (paths are in the app's cache):

```
ffmpeg [-c:v hevc_mediacodec -ndk_codec 1 -noautorotate -ss IN₁ -t LEN₁ -i saf:…]  … one per clip …
  -filter_complex "[0:v][0:a][1:v][1:a]…concat=n=N:v=1:a=1[cv][ca];
                   [cv]scale=<fit 1920x1080 / 1080x1920, never upscale>,format=nv12[v]"
  -map [v] -map [ca] -fps_mode passthrough
  -c:v h264_mediacodec -ndk_codec 1 -profile:v high -bitrate_mode vbr -b:v 8M|12M -g <1 s>
  -c:a aac -b:a 384k -ar 48000 -ac 2  encoded.mp4
ffmpeg -display_rotation:v:0 -90 -i encoded.mp4 -map 0 -c copy -movflags +faststart final.mp4
→ copied into a new MediaStore.Downloads item in Download/crops
```

- `-noautorotate` keeps frames as the camera coded them (landscape plus a rotation flag), so nothing gets rotated per frame. For your 1080p files the scale step does nothing, so frames go straight from the hardware decoder to the hardware encoder.
- The concat filter drops the rotation flag. A second step restores it with `-display_rotation`; that step is a stream copy with no re-encode, plus `+faststart`.
- Bitrate follows YouTube's table: 8 Mbps at 1080p up to 30 fps, 12 Mbps above 30 fps (5/7.5 Mbps at 720p).
- The hardware decoder is FFmpeg's `<codec>_mediacodec`. If it doesn't exist or the hardware codec refuses the job, the same job runs in software: `libx264 -preset veryfast -crf 20 -maxrate … -bf 2 -g <½ s>`. That matches YouTube's closed GOP of half the frame rate and 2 B-frames.

## Reference input (Galaxy S25 FE camera, Android 17)

`20261220_210543.mp4`: HEVC Main (8-bit) `hvc1`, 1920×1080 (coded 1088), SDR BT.709, 30 fps, about 14 Mbps, B-frames, display matrix rotation −90 (portrait). Audio: AAC-LC 48 kHz stereo at 256 kbps, starting 59 ms after the video.

Tested with FFmpeg 9.1 (desktop build, software encoder) on this file. A 1.000–3.000 s cut gives exactly 60 frames and 2.000 s of video and audio, both starting at 0. The output is H.264 High 1920×1080 with rotation −90 and 384 kbps audio, and joining parts keeps the rotation.

## Credits

App and tab icons: 🌾 "sheaf of rice", 🎦 "cinema" and 🪵 "wood" from [Noto Emoji](https://github.com/googlefonts/noto-emoji) by Google, Apache License 2.0.

## Build

```
cd crops && ./gradlew assembleRelease   # needs JDK 21 + Android SDK (platform 37.2)
```

The APK is signed with the build machine's debug key. If a future build comes from a different machine, uninstall the old app first. The app keeps no data, so nothing is lost.

# Crops

A minimal Android video clipper. FFmpeg 9.1 runs on the phone and does all the work; the app is a thin layer of glue code.

**Install:** download [`Crops.apk`](Crops.apk) on the phone, open it, and allow "Install unknown apps" for your browser or file manager when Android asks. The APK is arm64-only and targets the Galaxy S25 FE (Android 11+).

## Use

1. **Open:** the system file picker opens on launch. You can also use "Open with" or "Share" from Gallery or My Files.
2. **Timeline:** pinch the thumbnail strip to zoom. One tile covers 60 s at the widest zoom and 0.1 s at the closest. Tap a tile to jump the player there, then fine-tune with the player's scrub bar.
3. **Set IN / Set OUT:** marks the player's current position. Each IN/OUT pair becomes a clip chip (`#1`, `#2`, …).
4. **Select:** tap a chip to select it on its own (the player jumps to the clip). Long-press to start multi-select; each chip then shows its pick order ① ② ③ … Tap the ✕ on a chip to delete it.
5. **Export:** writes to `Download/crops/<original name>_<yyyyMMdd-HHmmss>_c<ids>.mp4`. With several clips selected, they're joined into one file in pick order, e.g. `holiday_20261220-153000_c3-c1.mp4`.

## Building blocks (no custom UI widgets)

| Need | Piece |
|---|---|
| FFmpeg 9.1, 16 KB page-aligned, MediaCodec + libx264, `saf:` content-URI protocol | [`com.antonkarpenko:ffmpeg-kit-min-gpl:3.0.0`](https://github.com/sk3llo/ffmpeg_kit_flutter_android) |
| File picker | `ActivityResultContracts.OpenDocument` (system DocumentsUI) |
| Preview + exact seeking + scrub bar | AndroidX Media3 ExoPlayer + `PlayerView` |
| Timeline thumbnails | RecyclerView + Coil 3 `coil-video` (hardware `MediaMetadataRetriever`; keyframe seeks when zoomed out, exact frames when zoomed in) |
| Pinch zoom | `ScaleGestureDetector` |
| Clips, selection, buttons, progress | Material 3 `Chip`/`ChipGroup`, `MaterialButton`, `LinearProgressIndicator` |

## Export pipeline (YouTube recommended upload settings, SDR 1080p)

Hardware path, tried first:

```
ffmpeg -c:v <hevc|h264|av1|vp9…>_mediacodec -ndk_codec 1 -noautorotate -ss IN -t LEN -i saf:… \
  -map 0:v:0 -map 0:a:0? -sn -dn \
  -vf "scale=<fit inside 1920x1080 landscape / 1080x1920 portrait, never upscale>,format=nv12" \
  -fps_mode passthrough \
  -c:v h264_mediacodec -ndk_codec 1 -profile:v high -bitrate_mode vbr -b:v 8M|12M -g <1 s> \
  -c:a aac -b:a 384k -ar 48000 -ac 2 -movflags +faststart out.mp4
```

- Input `-ss`/`-t` seeks straight to IN. Because the video is re-encoded, the cut is frame-accurate.
- Bitrate follows YouTube's table: 8 Mbps at 1080p up to 30 fps, 12 Mbps above 30 fps (5/7.5 Mbps at 720p).
- `-noautorotate` keeps the phone's rotation flag (portrait = −90°) instead of rotating every frame. Players and YouTube show the video upright. A 1080p source then needs no scaling at all, so frames go straight from the hardware decoder to the hardware encoder.
- `+faststart` puts the moov atom at the front, as YouTube recommends.
- If the hardware codec refuses the job, the same clip is re-encoded in software: `libx264 -preset veryfast -crf 20 -maxrate … -bf 2 -g <½ s>`. That matches YouTube's closed GOP of half the frame rate and 2 B-frames.
- With several clips, each one is encoded as above, then joined with `-f concat -c copy`. The join is a stream copy, so it takes no time.

## Reference input (Galaxy S25 FE camera, Android 17)

`20261220_210543.mp4`: HEVC Main (8-bit) `hvc1`, 1920×1080 (coded 1088), SDR BT.709, 30 fps, about 14 Mbps, B-frames, display matrix rotation −90 (portrait). Audio: AAC-LC 48 kHz stereo at 256 kbps, starting 59 ms after the video.

Tested with FFmpeg 9.1 (desktop build, software encoder) on this file. A 1.000–3.000 s cut gives exactly 60 frames and 2.000 s of video and audio, both starting at 0. The output is H.264 High 1920×1080 with rotation −90 and 384 kbps audio, and joining parts keeps the rotation.

## Build

```
cd crops && ./gradlew assembleRelease   # needs JDK 21 + Android SDK (platform 37.2)
```

The APK is signed with the build machine's debug key. If a future build comes from a different machine, uninstall the old app first. The app keeps no data, so nothing is lost.

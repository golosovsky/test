# The phone Crops runs on: what we know

Crops is built for one phone. Everything here comes from its own files and logs (logcat the owner shared,
the camera clips, the APK's FFmpeg), not from spec sheets. Check end-to-end tests, presets and timings against it.
Anything marked **unknown** is logged by the app at start-up (`Device.kt`: chip, cores, memory, screen, vibrator, every H.264/HEVC codec and its
limits; the log is in Settings):
fill it in from the next shared log.

## Phone

| | |
|---|---|
| Model | Samsung Galaxy S25 FE |
| Android | 17 (camera files carry `com.android.version=17`) |
| SoC | Samsung s5e9945 (board `r13s`, model SM-S731B); 10 cores: 4 × 0xd80 at 1.96 GHz, 5 × 0xd81 at 2.6 to 2.9 GHz, 1 × 0xd82 at 3.2 GHz |
| Memory | 7204 MB; 256 MB heap for an app |
| Vibration motor | strength can be set; click, tick and low tick 20 ms, thud 300, spin 130, quick rise 150, slow rise 500, quick fall 100 |
| Screen | 1080 × 2340 px, 2.625 px/dp (420 dpi); window 1080×2340 (`VRI[MainActivity]` relayout) |
| Player surface | 698 × 1241 px for a portrait 1080p video, at x=191 y=97 (SurfaceView in the Crops tab) |
| Time zone | UTC+1 in December (`com.samsung.android.utc_offset=+0100`) |
| Display | `HdrRenderState mRenderHdrSdrRatio=1.0` while Crops is open (SDR) |

UiTest sizes its Robolectric screen to match (`RulerTest`: a 56 dp tile = 147 px).

## Codecs seen in the logs

| Job | Codec |
|---|---|
| HEVC decode (MediaCodec through FFmpeg `hevc_mediacodec -ndk_codec 1`) | `c2.exynos.hevc.decoder` (Codec2) |
| AAC decode (ExoPlayer) | `c2.android.aac.decoder` (Google software) |
| Hardware encoders | `hevc_mediacodec` / `h264_mediacodec` work (the "HEVC hardware" preset succeeded); `c2.exynos.hevc.encoder` and `c2.exynos.h264.encoder` offer VBR and CBR, **no constant quality** (only Google's slow software HEVC encoder has CQ), so Fast keeps its bit rate (log of 0.22.0) |

Log noise that is expected and harmless: `Codec2Buffer: ConstGraphicBlockBuffer::canCopy: wrapped ; buffer ref doesn't exist`
(every decoded frame), `BufferPoolAccessor2.0` evictor lines, and swscaler's
`full chroma interpolation for destination format 'rgb565le' not yet implemented` (thumbnails use `fast_bilinear`
into RGB565 on purpose; the warning is per thread).

## FFmpeg inside the APK

`com.antonkarpenko:ffmpeg-kit-min-gpl:3.0.0` = **FFmpeg 9.1** (libavformat 63.16.100, libavcodec 63.24.100). Built with
NEON/asm, MediaCodec, libx264, libx265, `--enable-small`, GPL.

- **libx265 is the `[noasm] 10bit` build**: it encodes only 10-bit (Main 10). Asking for Main (8-bit) fails with
  `Invalid or incompatible profile set: main` (this broke "HEVC balanced" in 0.10.0). Every x265 preset uses
  `-pix_fmt yuv420p10le`.
- **noasm makes x265 slow**: on the desktop, x265 with assembly off ran 4.4× slower (13.1 → 3.0 fps). Expect the
  software HEVC presets to take minutes per minute of 1080p. HEVC hardware is the fast path.
- libx264 has its assembly; the PNG and MJPEG encoders and the image2 muxer are in (snapshots).
- Progress comes from FFmpeg's statistics callback. Its time can step back when audio is re-encoded (desktop FFmpeg
  9.1 reported 4.7 s, then 2.6 s); the app's bar follows FFmpeg's frame count instead.

Desktop tests use the same release: conda-forge `ffmpeg 9.1.0 gpl_h6aad29e_902` (libx264 164.3095, libx265 3.5,
8+10-bit, with assembly), pinned package by package in `tools/env/ffmpeg-9.1-linux-64.lock` and installed by
`tools/setup.sh` into `.tools/ffmpeg/bin`.

## Camera files (MP4 written by Android's MPEG4Writer)

- Container `mp42` (`isommp42`), video HEVC Main 8-bit `hvc1`, 1920×1080 (coded 1088), `yuv420p`, BT.709 SDR,
  30 fps (`com.android.capture.fps=30.000000`; long clips average 29.84 fps, so frame times are irregular),
  ~14 Mbit/s, B-frames.
- Portrait clips are landscape frames with a display-matrix rotation of −90°.
- Audio AAC-LC 48 kHz stereo, ~256 kbit/s, starting 55–70 ms after the video.
- Tags: `creation_time`, `com.android.version`, `com.android.capture.fps`, `com.samsung.android.utc_offset`.
  No GPS tag in these clips.
- **`creation_time` is when recording STOPPED** (when the writer finalised the file), in whole seconds UTC. Filming
  started one duration earlier. The file name is the local start time to the second:

  | File (local start) | `creation_time` (local) | Duration | stamp − duration |
  |---|---|---|---|
  | 20261220_210543.mp4 | 21:05:49 | 4.733 s | 21:05:44.27 |
  | 20261221_102538.mp4 | 10:25:43 | 3.874 s | 10:25:39.13 |
  | 20261221_102546.mp4 | 10:25:52 | 3.867 s | 10:25:48.13 |

  The remaining 1.1–2.1 s gap is the camera's start-up and finalisation; `Taken.start` uses stamp − duration
  (tested in `TakenTest`). Crops' own artifacts carry no `com.android.version` tag, so they are told apart.
- Biggest file seen in a log: `20261219_114857` (5743 frames, 29.841 fps, 335,528,991 bytes ≈ 3:12, rotation −90).

## Reference clips

Shot on this phone by the owner for tests and benchmarks, committed in `crops/testdata/` (the owner chose to
publish them with the repository). `tools/setup.sh` checks their md5s.

| File | Bytes | md5 | Content |
|---|---|---|---|
| 20261220_210543.mp4 | 8,441,310 | `26035ecc53c41bed8f8063337d0832bc` | night, indoor, portrait, lots of motion; 142 frames, 4.733 s. **The test clip** (`CROPS_TEST_VIDEO` default) |
| 20261221_102538.mp4 | 6,967,037 | `a5d9272f4345e9993b7bc121e3959de9` | morning, landscape (no rotation), little motion; 116 frames, 3.874 s |
| 20261221_102546.mp4 | 6,886,382 | `6bd0644e7c01680447e69effc3d58167` | morning, portrait, little motion; 116 frames, 3.867 s |

## On-device numbers from the logs (0.10.x)

| What | Measured |
|---|---|
| Thumbnails: 15 frames 78×134 through `c2.exynos.hevc.decoder` | first after 175–292 ms, all 15 in 269–414 ms |
| Strip frames, Compress tab | median 8.6 ms, p95 76.7 ms (one janky frame on tab switch) |
| HEVC balanced on the 3:12 clip (0.10.0) | failed after 580 ms: 8-bit profile on the 10-bit-only x265 (fixed in 0.10.1) |

## Signing

Every APK is signed with `signing/crops-debug.keystore` (committed; standard debug-key passwords, alias
`androiddebugkey`), whatever machine builds it. Certificate SHA-256:
`9745b2426053847c4680504f9c6451aca655a5c73bf0de014ef8f8f10c93b82c`
(`apksigner verify --print-certs crops/Crops.apk`), the same as 0.10.1–0.11.1 on the phone.

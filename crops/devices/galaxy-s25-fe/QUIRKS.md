# Galaxy S25 FE: quirks

What this phone does that the code has to live with. Each entry says how we know. Facts and numbers are in [README.md](README.md).

## Camera files

### Switching cameras while filming holds one frame for about a second
- **Seen:** in `20261219_114857.mp4`, frame 296 (at 9.87 s) stays on screen for about 1.05 s, then comes the other camera's first picture.
  The owner says it happens every time one switches cameras while filming (front to back, for example).
- **It is in the file:** no frames are recorded while the cameras change, so the last one before the switch lasts until the next.
- **What went wrong:** the IN mark covered the whole held frame and looked like a red clip (fixed in 0.15.0: never wider than a normal frame).
  Reloading Studio's preview went back to the frame's start, a jump of up to a second (fixed in 0.15.0: goes on from the exact moment).
- **Watch out:** never assume `1 / fps` between frames; use the frame times (`Export.Probe.pts`). A clip whose IN is on the held frame starts
  with that second of still picture. The log says `fN stands still for M ms` when a mark lands on one.
- **Tests:** `UiTest.theInMarkIsThinOnAFrameThatLastsASecond` puts such a pause into the reference clip. None of the clips in `testdata/` has a real one.

### `creation_time` is when recording stopped
Not when it started. `Taken.start` subtracts the duration; the numbers are in [README.md](README.md#camera-files-mp4-written-by-androids-mpeg4writer).

### Frame times are irregular
Long clips average 29.84 fps, not 30.

## Playing

### The picture is ahead of the player's clock
- **Seen:** every pause went back one or two frames (owner's recording and log, 0.21.0: paused at 11845 ms, Crops went to 11822 ms, f324, while f326 was on screen).
- **Why:** ExoPlayer gives the screen each frame up to 50 ms before its time, and what was given still appears after a pause. Its position says nothing about that.
- **Now:** the last frame given (`setVideoFrameMetadataListener`) is where a pause rests. Asked for behind the playback thread, which may give one more before it hears of the pause.
- **Tests:** `PauseTest`, with Robolectric's pretend decoder; it runs ahead of the clock just the same.

### A player that reached the end is still set to play
- **Seen:** minimized while playing, the video ran to its end unseen; then play and pause flickered and the last frame's sound repeated, seven times a second (owner's recording and log, 0.21.2).
- **Why:** ExoPlayer keeps `playWhenReady` at the end, so any seek away from there plays on. Crops seeks to the last frame to rest on it. Not the phone's doing: it happens in the tests just the same.
- **Now:** both players are paused when they end, and when the app leaves the screen (`onStop`).
- **Tests:** `PauseTest.atTheEndItStops`, `PauseTest.minimizedItIsSilentAndWaitsWhereItWas`.

### One decoder freezes at cuts
- **Seen:** Studio's preview (0.12.0) stood still for 1250 ms at one cut and 150 ms at another: the HEVC decoder first had to catch up from the previous keyframe.
- **Now:** a second decoder warms up ahead of the cut (ExoPlayer's pre-warming). Later log: longest wait 42 ms, nothing dropped, and the owner finds cuts smooth.

### Reloading the player costs 100 to 190 ms without a picture
- **Seen:** each reload of Studio's playlist disabled the video decoder, and the preview went black for 5 to 12 screen frames, twice per mute (owner's recording, 0.14.0).
- **Now:** sound changes don't reload at all (`MixSound`), and edits that must reload keep the last picture up until the new one is there.

## FFmpeg in the APK

### The phone's H.264 decoder loses frames through FFmpeg
- **Seen:** a smaller file made from an export had 517 of its 521 frames (owner's log, 0.21.2: `h264_mediacodec`, c2.exynos.h264.decoder). x264 counted 517 as well, so they never reached it. FFmpeg said nothing. Which four is not known.
- **Not seen with HEVC:** in the same log `hevc_mediacodec` gave all 521.
- **Now:** H.264 is always decoded by FFmpeg itself (`Export.Probe.decoder`), and `Work.either` counts the finished file's frames, whichever decoder was used.
- **Tests:** `WorkTest.framesLostInThePhonesDecoderAreNoticed`, with a pretend decoder that loses some.

- libx265 encodes 10-bit only and has no assembly (slow): see [README.md](README.md#ffmpeg-inside-the-apk).
- The AAC encoder's default mode can hang forever at 384 kbps (found on the desktop, same release): exports use `-aac_rc abr`.

## Logs

One minute of playing writes about a megabyte of Android's own codec lines, more than the clipboard takes. `Library.copy` drops those first.

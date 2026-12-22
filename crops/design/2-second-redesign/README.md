# Second redesign

2026-12-22. Designed from scratch at the owner's request, for the fewest taps. One rule: **a video is a scene, and Crops is the camera
pointed at it.** Everyone knows a shutter: tap for a photo, hold for a clip.

One screen, no tabs, no modes. From top to bottom: preview, the strip (unchanged: what was filmed), the result (what will be saved,
drawn like Studio's blocks), and three controls: what was made, the shutter, Save.

| Job | Touches today | Here |
|---|---|---|
| Photo of a frame | 1 | 1: tap the shutter |
| Compress the whole video | 2 | 1: with nothing cut, Save is Compress |
| Cut one clip and save it | 4 | 2: hold the shutter, then press Save, slide, release |
| Cut two clips and save them joined | 7 | 3 |
| Two clips, swapped, saved | 8 | 4: hold and drag one in the result |
| Any of these, compressed too | save, then compress the file | no extra touch: slide to Small, not Full |

A touch is one press, however long; scrubbing isn't counted on either side. Today's counts come from reading `MainActivity.kt`.

- **Cutting:** hold the shutter and the video plays into a clip; release to end it. For exact frames, slide up to lock, scrub, tap.
- **One clip:** tap it: white grips on the strip trim it, the left button becomes a bin, Save saves only that clip.
- **Layers:** the stack button opens Studio's rows (eye, speaker, overlap); the top row is what you see.
- **Undo** appears once there is something to undo; nothing asks "are you sure".
- **From Premiere:** source above, result below, the playhead as the tool. Its tool palette, panels and modes are left out.

**Haptics:** a tick on press, a firm click when a clip starts, a click and thud when it ends, a notch on lock and on each Save choice, two
beats when a file is saved.

**To settle before building**

- Small's figures assume the H.264 quick preset (33-36% of the original on the reference clips). The hardware HEVC preset aims at
  7 Mbit/s, hardly under an export's 8, so it can't be Small as it is. Speed on the phone is not measured, and H.264 refuses HDR.
- Compressing clips while exporting them is new work: Compress takes whole videos today.
- Hold to cut plays at normal speed, so long clips need the lock. Whether the preview starts fast enough on press is not measured.
- Compress starts on one tap; it needs a clear way to cancel, which the prototype doesn't have.
- Six compress presets become one. The others would go to Settings, or go.

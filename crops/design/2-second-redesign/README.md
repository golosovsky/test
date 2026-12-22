# Second redesign

2026-12-22. Designed from scratch at the owner's request, for the fewest taps. One rule: **a video is a scene, and Crops is the camera
pointed at it.** Everyone knows a shutter: tap for a photo, hold for a clip.

The owner's verdict the same day: "absolutely amazing", "you just nailed it". This is the direction; nothing is built yet.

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

- **Cutting, two ways:**
  - Quick: hold the shutter, the video plays into a clip, release to end it.
  - Exact: hold the shutter and, still holding, slide the finger up. The video stops, the shutter becomes a square and the finger can go.
    Scrub the strip to the end frame and tap the square.
- **One clip:** tap it: white grips on the strip trim it, the left button becomes a bin, Save saves only that clip.
- **Layers:** the stack button opens Studio's rows (eye, speaker, overlap); the top row is what you see.
- **Undo** appears once there is something to undo; nothing asks "are you sure".
- **From Premiere:** source above, result below, the playhead as the tool. Its tool palette, panels and modes are left out.

## Layers: a clip is one thing

Decided with the owner, who called it "a perfect simplification". Picture and sound of a clip are never split:

- A clip moves and is trimmed whole. No separate trim for its sound, no double-tap to get there, no Discard / Apply.
- **Picture:** at every moment the highest row that has a clip there, and isn't hidden, is what you see. Pictures never mix.
- **Sound:** at every moment all clips there are heard together, whatever their row, except muted ones.
- So sound overlaps by overlapping clips: let one run on under the next, and its sound continues below the new picture.
- The eye hides a clip's picture (the row below shows through), the speaker mutes its sound. Where there is no clip: black and silent.

Studio's model, preview and export already follow these picture and sound rules ([STUDIO.md](../../STUDIO.md)); building this mostly takes
the separate trims away. Given up: sound longer or shorter than its own picture. Eye and speaker act on a whole clip, so the way
round that is a second clip of the same moment, hidden or muted.

**Haptics:** a tick on press, a firm click when a clip starts, a click and thud when it ends, a notch on lock and on each Save choice, two
beats when a file is saved.

**To settle before building**

- Small's figures assume the H.264 quick preset (33-36% of the original on the reference clips). The hardware HEVC preset aims at
  7 Mbit/s, hardly under an export's 8, so it can't be Small as it is. Speed on the phone is not measured, and H.264 refuses HDR.
- Compressing clips while exporting them is new work: Compress takes whole videos today.
- The slide-up lock is hard to find: the owner saw the square and couldn't tell how to get there. While the shutter is held, a lock should
  appear above it, where the finger has to go; the small line of text under the shutter isn't enough.
- Saved sessions can hold clips whose sound was trimmed apart from the picture. They must still open and sound the same.
- Hold to cut plays at normal speed, so long clips need the lock. Whether the preview starts fast enough on press is not measured.
- Compress starts on one tap; it needs a clear way to cancel, which the prototype doesn't have.
- Six compress presets become one. The others would go to Settings, or go.

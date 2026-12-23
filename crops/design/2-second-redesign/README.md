# Second redesign

2026-12-22. Designed from scratch at the owner's request, for the fewest taps. One rule: **a video is a scene, and Crops is the camera
pointed at it.** Everyone knows a shutter: tap for a photo, hold for a clip.

The owner's verdict the same day: "absolutely amazing", "you just nailed it". This is the direction; nothing is built yet.
**Building it? Start with [HANDOFF.md](HANDOFF.md).**

One screen, no tabs, no modes. From top to bottom: preview, the strip (unchanged: what was filmed), the result (what will be saved,
drawn like Studio's blocks), and three controls: what was made, the shutter, Save.

| Job | Touches today | Here |
|---|---|---|
| Photo of a frame | 1 | 1: tap the shutter |
| Compress the whole video | 2 | 1: with nothing cut, Save is Compress: press, slide to a preset, release |
| Cut one clip and save it | 4 | 2: hold the shutter, then press Save, slide, release |
| Cut two clips and save them joined | 7 | 3 |
| Two clips, swapped, saved | 8 | 4: hold and drag one in the result |
| Any of these, compressed too | save, then compress the file | no extra touch: slide further, to a preset |

A touch is one press, however long; scrubbing isn't counted on either side. Today's counts come from reading `MainActivity.kt`.

- **Cutting, two ways:**
  - Quick: hold the shutter, the video plays into a clip, release to end it.
  - Exact: hold the shutter and, still holding, slide the finger up to the lock that shows above it. The video stops, the shutter becomes a square and the finger can go.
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

## Save: Original and up to four presets

- Press Save, slide up, release on a choice. **Original** is nearest the thumb; the further the slide, the smaller the file. A tap opens the
  same menu to tap in. Each choice shows its expected size.
- Beside Original there are **at most four** compress presets. Settings lists all of them, and which are on; a fifth is refused with a
  reason. The owner wants to try them out and keep what works, so none is dropped yet.
- With nothing cut, the button says Compress and the menu holds only the presets.

## Two stages: export, then compress

The owner's rule: these are two acts, never one. **Replaced in 0.23.0:** one run makes one file ([why](../../README.md#compress-shrink-a-video-without-a-visible-loss)).

1. **Export** runs first and is saved as a file of its own, at once.
2. **Compress** then makes a second, smaller file from that export.

- A card shows both as numbered rows: Next, 40%, Saved with its size, or Failed.
- **Compress fails:** row 1 stays Saved, row 2 says Failed, and the card says the export is saved. Try Again runs only stage 2.
- **Export fails:** row 1 says Failed, stage 2 never starts, Try Again starts at stage 1.
- **Cancel** (tap Save while it runs) stops the running stage; a finished export stays.
- Original has only stage 1, compressing a whole video only the compress stage.

## Projects: everything is kept

Every video opened is a project and is saved by itself from that moment, whether or not anything was cut. The file name opens the list, last used first;
a tap goes back to exactly where it was. A project also remembers what it saved and what failed, so a failure can be run again later,
after an update that fixes it too. Projects outlive app updates. Only the owner removes one, and that can be undone.

**Haptics:** a tick on press, a firm click when a clip starts, a click and thud when it ends, a notch on lock and on each Save choice, two
beats when a file is saved.

**To settle while building**

- "Original" is today's export: a re-encode at 8 Mbit/s (12 above 30 fps) and at most 1080p, not the camera's own data. Name it so only if
  it can't be told from the original on the phone; otherwise raise its bitrate.
- Sizes in the prototype are estimates from the presets' figures on camera files. A preset now gets an export as its input, so measure again.
  Fast aims at 7 Mbit/s, hardly under the export's 8: it may save next to nothing.
- Compressing an export encodes the picture twice. Measure the loss against compressing the source directly.
- x265 is slow on this phone (built without NEON), so stage 2 can take many minutes for long videos.
- Saved sessions can hold clips whose sound was trimmed apart from the picture. They must still open and sound the same.
- Hold to cut plays at normal speed, so long clips need the lock. Whether the preview starts fast enough on press is not measured.

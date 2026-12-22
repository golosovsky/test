# Design philosophy

Read this before changing anything the owner sees or touches. It says what the interface is and why, so that no change has to invent it again
or wears it down. The owner uses the app as it is and calls it "just amazing": **add to it, never rework it unasked.**

## The idea

**A video is a scene, and Crops is the camera pointed at it.** Tap the shutter for a photo, hold it for a clip.
One screen, always about one video, no tabs and no modes. Top to bottom: the preview; the **strip** (what was filmed); the **result**
(what will be saved); and three controls: what was made, the shutter, Save.

## Principles

1. **Count touches.** A design is judged by how often a finger comes down per job. Photo 1, compress the whole video 1, cut and save 2, two clips
   joined 3, swapped first 4; compressing as well costs none. `SaveUiTest.touchesPerJob` holds the line; it may only go down.
2. **No new button until every way without one has failed.** First try the thing itself (tap, hold, drag it), then a longer slide in a menu that is
   there, then Settings. A control shows only while it can do something: Undo, the bin, the layers button.
3. **One gesture, one meaning.** Tap picks or plays, hold takes, drag scrubs, pinch zooms. A quick way (hold, slide, let go) has a slow one beside it
   (lock the shutter and scrub; tap Save, then tap a choice).
4. **What you see is what you get.** The frame on screen is the frame that is marked, photographed and saved. Pausing, coming back to the app or
   an edit never moves it. The two timelines always show the same moment.
5. **Nothing is lost, nothing asks.** Every video opened is a project, saved by itself. Undo instead of "are you sure?". A failure says
   what was saved all the same, and Try Again does only the rest.
6. **A clip is one thing.** Picture and sound move and are trimmed together.
7. **The video is the only light.** Black, white and grey; colour belongs to the video and the clips, red to what went wrong. Never colour alone: clips
   have numbers, choices a check.
8. **Nothing jumps.** Fixed-width digits, space kept for what comes and goes, the last picture held until the next is there.
9. **You feel it.** Each action has its own vibration; the more often it happens, the fainter it is.
10. **Fast is part of the look.** Measure before and after; a slower screen is a worse design. Android, Material and FFmpeg before views of our own.
11. **Few words.** Buttons say what they do ("Save #2"), hints fit one line, empty screens say what to do first.

## Leave alone

- The strip, its sound curve, the ruler and the zoom ring: "perfect as is".
- The order of the screen and the three controls.
- Export and compress as two acts: the export is a file of its own before the smaller copy begins.
- At most four presets beside Original.

## Tried or considered, and dropped

| Not this | Because |
|---|---|
| Six tabs, a Cut / Arrange switch | the same video in several places, touches spent on getting there |
| Set IN / Set OUT, and the first redesign's two katanas | two buttons for what one hold does |
| Trimming a clip's sound apart from its picture, Apply / Discard | a mode; overlapping clips does the job |
| Premiere's tools, panels and modes | only its source above, result below and playhead were kept |
| Wallpaper colours, emoji icons | they compete with the video |

## Where it lives in the code

| What | Where |
|---|---|
| Colours, type, Material's roles | `res/values/colors.xml`, `themes.xml`; add no colour or text size without need |
| Clip colours | `Studio.color`: purple first, then the hue turns by the golden angle |
| Vibrations, all in one table | `Haptics.kt`; still to be tuned with the owner |
| Shutter, result, Save's menu, stage card, sheets | `Shutter.kt`, `ResultView.kt`, `SaveMenu.kt`, `JobCard.kt`, `Lists.kt` |
| Words | `res/values/strings.xml` |

## Before you hand over a change to the interface

1. Which job gets fewer touches, or what gets clearer? If neither, don't.
2. Is it still one screen, without a new mode? Does every gesture still mean one thing?
3. Do the touch counts hold? Give a new job its own count in the test.
4. Look at the screenshots the tests write to `app/build/screens/`, beside the [pictures of the design](design/2-second-redesign/pictures/).
5. Empty, long name, failed, and in the middle of saving: does each look designed?
6. Tell the owner what only their phone can show: movement, vibrations, how it feels under a thumb.
7. A big change is drawn first, as a new folder in [design/](design/README.md), and built once the owner says yes. Keep every concept.

## Sources

**Ours:** [second redesign](design/2-second-redesign/README.md) (what was built, and why) · [handoff](design/2-second-redesign/HANDOFF.md) (how) ·
[first redesign](design/1-first-redesign/README.md) (what it grew from) · canvases to click through, private to the owner:
[second](https://claude.ai/artifact/YW8voUxTRoW5Kwp3oWv9y1), [first](https://claude.ai/artifact/5QEQmmjhWFRcCS9XZyUs83).

**Others', and what we took:**
- [Vercel's Web Interface Guidelines](https://vercel.com/design/guidelines): the model for the look. Undo or confirm, no dead ends, all states designed,
  fixed-width digits, never colour alone, labelled icons, a tap for every gesture, 44 px touch targets. Its rules for keyboards and web pages don't apply.
- [Android's haptics principles](https://developer.android.com/develop/ui/views/haptics/haptics-principles): less is more; strength follows importance,
  frequent means subtle; rather nothing than a buzz; a fallback for phones without the fine effects.
- [Material 3 Expressive](https://m3.material.io/): sheets, dialogs, lists and settings, in our greys.
- [Geist and Geist Mono](https://github.com/vercel/geist-font): the typeface, bundled because the app has no network permission.
- A phone's camera (the shutter, the lock) and Adobe Premiere (source and result): known by hand, no link.

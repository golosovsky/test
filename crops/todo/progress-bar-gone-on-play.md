# The progress bar disappears on play

| | |
|---|---|
| **What** | While an export or compress runs, pressing play on the preview makes its bar disappear |
| **Status** | Reported, not reproduced, not begun. The owner: "you can file as todo first" |
| **Reported** | 2026-12-22, by the owner, on the phone; the installed version was 0.21.x. No log or recording of it yet |
| **Where** | `JobCard.kt`, `MainActivity.showWork`, `MainActivity.play`, `activity_main.xml` (`job` lies over `player`) |

## What was asked

In the owner's words: "if an export/compress takes place and i hit play on the preview - the bar disappears". It should stay for as long as the work runs.

## Found out, by reading the code only

- `play()` touches neither the card nor the progress line around the button at the left, so playing by itself should hide nothing.
- **Main suspect, not proven:** the card lies over the lower part of the preview. A tap on the preview plays; a tap on the card puts it away (`JobCard.putAway`), and it stays away until the next stage or the end. A tap meant for the preview, or one just above the play pill, 12 dp below the card, would do exactly this. But then the video would not start playing: ask whether it did.
- **If it did play:** the video's surface or the layout could be covering the card. Robolectric has no real decoder and can't show that; it needs a screen recording.
- "The bar" is taken to be the card with the percentage. It could also mean the line around the button at the left.

## Handoff: how to begin

1. Ask the owner, or look at a recording: did the video start playing, and was the tap on the picture or on the play pill?
2. Write the failing test first: start a save in `WorkTest` or `SaveUiTest` with the engine held at 50%, tap the picture, the card and the pill in turn, and check `a.card.isShown`.
3. If the suspect is right, the likely fix is small: while work runs, a tap on the card doesn't put it away for good. How it is then moved out of the way is a change to the interface: [DESIGN.md](../DESIGN.md) first, and README's "Tap it away if it covers something" has to follow.

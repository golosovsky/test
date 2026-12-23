# Design philosophy

For any change to the interface. Only what the other files don't say: the concept, touch counts and layers are in the
[second redesign](design/2-second-redesign/README.md), colours and type in [README](README.md#design), vibrations in `Haptics.kt`.

**The owner loves it as it is: add to it, never rework it unasked.** The strip, sound curve and zoom ring are "perfect as is".

## Deciding

1. **Fewer touches wins.** `SaveUiTest.touchesPerJob` may only go down; a new job gets its own count there.
2. **A new button is the last resort.** First the thing itself (tap, hold, drag), then a longer slide in a menu that exists, then Settings.
   Controls show only while they can do something.
3. **One gesture, one meaning:** tap picks or plays, hold takes, drag scrubs, pinch zooms. Every quick slide also works as taps.
4. **No modes, no tabs, no "are you sure?"** Undo instead.
5. **What you see is what you get.** Nothing but the owner's finger or playback moves the frame on screen, and both timelines show the same moment.
6. **Nothing jumps:** space is kept for what comes and goes, the last picture stays until the next is there.
7. **The more often it happens, the fainter it feels.** Rather no vibration than a buzz.
8. **How loud a row is folds away:** it lies behind its speaker (hold and slide), never as a control of its own.
9. **One save, one file.** Whatever is cut, joined and made smaller goes through one encode (0.23; before, export and compress were two acts). Everything stays 1080p.
10. **One crop for everything made of a video,** photos too; its frame is folded away when not in use (0.24).
11. **One video looks as if there could be no more** (0.25): only a plus. What several need shows from the second on.
12. **A video has one hue, its clips only tints of it,** and a letter as well: colour is never the only sign (0.25).
13. **Settings has its own gear;** nothing else hides behind something it has nothing to do with (0.25).
14. **Few words:** buttons say what they do ("Save #2"), empty screens say what to do first, failures say what to do next.

## Before handing over

- Compare the tests' screenshots (`app/build/screens/`) with the [design's pictures](design/2-second-redesign/pictures/); also empty, long name, failed, saving.
- Tell the owner what only their phone can show: movement, vibration, feel.
- Something big is drawn first, as a new folder in [design/](design/README.md), and built after their yes.
- What the owner newly decides about the interface goes in here, in one line.

## Sources

- [Vercel's Web Interface Guidelines](https://vercel.com/design/guidelines): the model for the look; skip its keyboard and web parts
- [Android's haptics principles](https://developer.android.com/develop/ui/views/haptics/haptics-principles)
- [Material 3 Expressive](https://m3.material.io/): sheets, dialogs, lists, in our greys
- [Geist](https://github.com/vercel/geist-font): the typeface
- Clickable designs, private to the owner: [second](https://claude.ai/artifact/YW8voUxTRoW5Kwp3oWv9y1) (built), [first](https://claude.ai/artifact/5QEQmmjhWFRcCS9XZyUs83)

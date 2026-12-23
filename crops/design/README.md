# Design concepts

The app is the second one, as of 0.20.0, with what came after. Each folder keeps a whole concept, so none is lost when the next one is made.

| Folder | What | Live version |
|---|---|---|
| [1-first-redesign](1-first-redesign/) | One screen, Cut / Arrange switch, two katanas for In and Out, Export with Compress inside, Library | [canvas](https://claude.ai/artifact/5QEQmmjhWFRcCS9XZyUs83) (private to the owner) |
| [2-second-redesign](2-second-redesign/) | From scratch, for the fewest taps: a shutter (tap for a photo, hold for a clip), the result under the strip, one Save. **Built: [handoff](2-second-redesign/HANDOFF.md)** | [canvas](https://claude.ai/artifact/YW8voUxTRoW5Kwp3oWv9y1) (private to the owner) |
| [3-music](3-music/) | A song under the clips: one more row in the stack, from the phone or from YouTube. **Built in 0.22.0, but for [YouTube](../todo/youtube-import.md)** | [canvas](https://claude.ai/artifact/XqxpGB1okoQDTLetZPp2WT) (private to the owner) |
| [4-crop](4-crop/) | Crop the picture: a frame with thirds over the preview. **Built in 0.24.0** | [page](https://claude.ai/artifact/PZvBF3fEnyJtSdQmF6vb2D) (private to the owner) |
| [5-projects](5-projects/) | Projects of many videos: a start screen, a row of coloured tabs, a gear. **Built in 0.25.0** | [page](https://claude.ai/artifact/Fj3AMjSnp38gSKsNa4chLV) (private to the owner) |

In each folder: `pictures/` to look at, `project/` the source of the clickable canvas (one file per screen, `Main.dc.html` holds the
logic), `assets/` (first concept only, all use it) the pictures it shows. The canvas loads those by upload address (`/_blob/…`: `frames.jpg` and `strip.jpg`
in the first concept's `assets/`, both made from `testdata/20261220_210543.mp4`), so the source needs the canvas, or new uploads, to run.

# Design concepts

Concepts only: nothing here is in the app yet. Each folder keeps a whole concept, so none is lost when the next one is made.

| Folder | What | Live version |
|---|---|---|
| [1-first-redesign](1-first-redesign/) | One screen, Cut / Arrange switch, two katanas for In and Out, Export with Compress inside, Library | [canvas](https://claude.ai/artifact/5QEQmmjhWFRcCS9XZyUs83) (private to the owner) |

In each folder: `pictures/` to look at, `project/` the source of the clickable canvas (one file per screen, `Main.dc.html` holds the
logic), `assets/` the pictures it shows. The canvas loads those by upload address (`/_blob/72051e…` is `frames.jpg`, `/_blob/36cd9f…`
is `strip.jpg`, both made from `testdata/20261220_210543.mp4`), so the source needs the canvas, or new uploads, to run.

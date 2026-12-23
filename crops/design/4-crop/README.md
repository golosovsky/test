# Crop

2026-12-23. **Built in 0.24.0, as drawn.** Clickable: [page](https://claude.ai/artifact/PZvBF3fEnyJtSdQmF6vb2D) (private to the owner), or open
`index.html`, which holds everything it needs.

## How it works

- A crop button at the right of the time pill. A tap unfolds a frame with thirds over the picture.
- Drag a corner, a side, or the middle to move it. It catches on 9:16, 4:5, 1:1, 4:3 and 16:9; the time pill says the size and shape.
- Another tap, or play, folds it away, and the preview shows what will be saved. Undo undoes it.
- One crop for everything saved from this video.

## How it is built

- FFmpeg's `crop` filter in the same run as cut and compress, before the scale ([measured](../../README.md#compress-shrink-a-video-without-a-visible-loss)): never an encode of its own.
- The frames are coded sideways (`-noautorotate`, the rotation is a flag): turn the rectangle, not the picture. Even sizes and places (4:2:0).
- The frame is `CropView`, the arithmetic `Crop`. A tap on the picture plays, as ever, and folds the frame away.
- With a crop and nothing cut, Original can't copy the picture: it needs an encode.
- The rectangle goes in the project ([SESSIONS.md](../../SESSIONS.md)), undo and photos. The expected size falls with the pixels.

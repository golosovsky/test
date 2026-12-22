# Music track

2026-12-22. A song under the clips. **Built in 0.22.0 with files from the phone; YouTube waits in [todo](../../todo/youtube-import.md).** Clickable: [canvas](https://claude.ai/artifact/XqxpGB1okoQDTLetZPp2WT)
(private to the owner). It is the second redesign's prototype with one row added; everything else is as approved. `node check.js` runs its logic.

## How it works

- **The stack button opens it.** Under the clips' rows lies one empty row, *Add Sound*. The empty row is the button, so there is no plus, and no second one on the new track.
  The stack button now also shows while nothing is cut, so a whole video can get music.
- **Press the row, slide, release** (or tap, tap), as in Save's menu: *From This Phone* or *From YouTube*. More sources, video too, become more lines there.
- **It is sound only:** a speaker, no eye, and the same curve as every other clip, over the full height. Its colour is the next clip's.
- **The clips decide how long the result is.** A song is heard as long as there is picture; what is left over is dimmed. More clips, more song.
- **Hold and drag it left, past the start, to skip its intro.** Tapped, it has grips on itself (the strip only holds what was filmed) and the bin removes it. Undo undoes all of it.
- **Folded,** a thin line of the curve stays under the row: there is music.
- **YouTube:** the row fills up while the sound comes, and one goes on editing. A tap cancels. When it fails the row says so, and a tap tries again.
- **Nothing cut, with music:** Compress becomes Save, and Original keeps the camera's picture as it is, bit for bit; only the sound is made anew.

| Job | Touches |
|---|---|
| Add a song from the phone | 3: stack, press and slide, the file |
| Add one from YouTube, link just copied | 3: stack, press and slide, Add Sound |
| Skip the intro | 1 |

## How to build it

| Need | Piece |
|---|---|
| Pick a file | Android's own picker (`OpenDocument`, `audio/*`: MP3, M4A, WAV, FLAC …) |
| Keep it | copied into the app's private `files/`, so a project never loses its song; removed when no project uses it |
| YouTube | [youtubedl-android](https://github.com/yausername/youtubedl-android) 0.18.1 (`io.github.junkfood02.youtubedl-android:library`): yt-dlp with Python 3.12 and QuickJS. `bestaudio[audio_channels<=2]`, kept as it comes, no conversion; without its FFmpeg part, ours reads it |
| yt-dlp getting old | YouTube changes and breaks it. The library can fetch a newer yt-dlp by itself: do so after a failure, then try again |
| Curve | `Export.loudnessArgs`, as for the video |
| Preview | one more input in `Studio.soundGraph`; `MixSound` changes the sound without reloading the picture |
| Export | the same graph in the last run of `Studio.exportJob`; nothing cut: `-c:v copy` |
| Project file | an optional `music` field in `studio`, and in a job's copy ([SESSIONS.md](../../SESSIONS.md)) |

Measured on the desktop, FFmpeg 9.1: the curve of a 4-minute song 0.5 s (MP3) or 0.6 s (YouTube's Opus); the 4.7 s reference clip's mix 72 ms with a song, 53 ms without;
that whole clip saved with a song, picture copied, 0.14 s.

**Price:** the app grows by about 20 MB (41 MB now; read from the library's arm64 files) and gets the internet permission, which it never had. It would be used only for YouTube.

**Tried on the desktop:** the yt-dlp inside that library (2025.11.12, run with Node) read a YouTube video and listed its sounds. Plain `bestaudio` picked a six-channel one; with
`[audio_channels<=2]` it picks the stereo Opus at 129 kbit/s. yt-dlp 2026.12.12, once, was told "Sign in to confirm you're not a bot" (some of its requests were blocked by this network, so that
proves little). The phone can meet the same refusal.

**Not tried:** the download itself, whose servers (`*.googlevideo.com`) this network doesn't allow, and anything on the phone. Both are the first things to test there.

## Decided since

- **How loud** (the owner: "foldable music control for tracks could be great"): hold a speaker and the row becomes its level, 0 to 200%; slide and it folds by itself. Every row has it, not only the song. As recorded catches.
- **One source, no menu:** until YouTube is there, *Add Sound* opens Android's picker directly.

## Order of work

1. The track, with files from the phone: a complete APK.
2. YouTube, in the next one, so that its size and its risk can't hold up the first.

## Left out, to decide

- A fade at the song's end; it now stops with the picture.
- More than one song.
- Sharing a video from the YouTube app straight to Crops, which would save the copying.

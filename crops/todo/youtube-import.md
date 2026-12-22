# YouTube import

| | |
|---|---|
| **What** | The song under the clips can also come from a YouTube link |
| **Status** | Designed, looked into on a desktop, no code. Put off by the owner on 2026-12-22: "let's add YouTube as a Todo and tackle it later" |
| **Builds on** | The music track (0.22.0): `MainActivity.addSong`, `ResultView.adding`, `Studio.addMusic` |
| **Needs the owner's yes** | About 20 MB more app (41 MB now) and the internet permission, which Crops never had. Asked, not answered yet |
| **Design** | [design/3-music](../design/3-music/README.md), picture `youtube-getting-music-picked.png`, and its canvas |

## What was asked

Paste a YouTube video's URL and get its sound, in good quality, as the song of the music track, with [yt-dlp](https://github.com/yt-dlp/yt-dlp). It is one import method among several: files from the phone came first, video may follow.

## How it should work

- *Add Sound* opens Android's file picker directly now, because there is only one source. With YouTube there are two: the row then opens a menu like Save's (press, slide, let go; or tap, tap) with **From This Phone** and **From YouTube**. The first must stay at 3 touches (`MusicUiTest.aSongInThreeTouches`).
- From YouTube: a small sheet with the link, already filled in if one was just copied. 3 touches in all then.
- The row fills up while the sound comes, and editing goes on. A tap cancels. If it fails the row says so, and a tap tries again.
- From there on it is a song like any other: copied into `files/music`, same curve, same volume, same project file.

## Found out

| Question | Answer | How known |
|---|---|---|
| Library | [youtubedl-android](https://github.com/yausername/youtubedl-android) 0.18.1, `io.github.junkfood02.youtubedl-android:library`: yt-dlp 2025.11.12 with Python 3.12 and QuickJS | read from the package |
| Its FFmpeg part | not needed, Crops' own reads the file | read |
| Which sound | `bestaudio[audio_channels<=2]`: stereo Opus, 129 kbit/s (format 251), kept as it comes, no conversion. Plain `bestaudio` picked a six-channel one | tried on a desktop with that yt-dlp |
| Size | about 20 MB more | the library's arm64 files |
| Curve of a 4-minute Opus | 0.6 s | measured on a desktop |
| Getting refused | yt-dlp 2026.12.12 was told once "Sign in to confirm you're not a bot". Some of its requests were blocked by that network, so it proves little; the phone can meet the same | tried once |
| yt-dlp getting old | YouTube changes and breaks it. The library can fetch a newer yt-dlp by itself | its documentation |

**Never tried:** the download itself (its servers, `*.googlevideo.com`, are not allowed on the cloud environment; `www.youtube.com` is), and anything on the phone.

## Handoff: how to begin

1. Get the owner's yes to the size and the permission.
2. Before any interface: a small APK, or a hidden line in Settings, that downloads one sound on the owner's phone and logs how long it took and what yt-dlp said. If the phone is refused as a bot, stop and tell the owner; the rest is not worth building until that is solved.
3. Then the menu on *Add Sound*, the link sheet and the progress in the row. `addSong` already does everything after "here is a file": split it there.
4. After a failure: let the library update yt-dlp, try once more, then say what went wrong in a few words.
5. Tests: a pretend downloader behind an interface like `Engine`, so that no test needs the network.
6. Measure the app's start and size before and after: the library must not be loaded before it is used.

**Risks:** YouTube can break it any day, and downloading may be against YouTube's terms: it is for the owner's own phone, not for a store. Keep it apart, so that a broken importer never touches the rest.

**Later, maybe:** sharing a video from the YouTube app straight to Crops, which would save the copying.

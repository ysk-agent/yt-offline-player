# YT Player

A standalone player for the videos the YT-DL Test downloader publishes to
MediaStore `Movies/YT Offline`. It is the player half of the future single
downloader+player app ("YT Offline"), built ahead of that app as its own
app so the playback side can be verified on a real device (moto g05).

## What it does

- Lists the MP4s in MediaStore `Movies/YT Offline` via an indexed
  MediaStore query (never a directory walk), with a local index cache so
  the library stays fast as the file count grows.
- Reads the metadata the downloader embedded in each MP4: the freeform
  `meta.json` atom (mean `dev.moriya.ytdltest`, name `meta.json`) with
  title / channel / channel ID / upload date / source URL / format /
  duration / download time, falling back to the standard ©nam / ©ART
  tags and MediaStore columns when the JSON is absent.
- Groups and filters the library by channel.
- Plays with Media3 (ExoPlayer): seek, resume, playback speed,
  background playback via a media-session foreground service, and
  picture-in-picture.

No download function, no streaming, no deletion in v1. (A future version
may bulk-delete unprotected items older than a chosen date; the index
keeps a per-item protected flag for that.)

## Build

Gradle never runs on the development VM. GitHub Actions builds the
signed APK (dedicated keystore, held in repo secrets), renames it to the
fixed name `yt-player.apk`. Releases are published as GitHub Releases
with `yt-player.apk` and `update.json`; the repository carries the
`android` topic so Apps Updater discovers it automatically.

- Package: `dev.moriya.ytplayer`
- Fixed APK name: `yt-player.apk`
- Signing certificate SHA-256:
  `1bedc68bd3010dd1ebb95ca857f7bdd39c693e5d5ab6c46b3fd66352c191cf56`

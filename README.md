<h1 align="center">
  <img src="screens/header.png" height="72" alt="TestTube" />
</h1>

<p align="center">
  in a world full of excess we give you under 7mb of simplicity
</p>

An ad-free YouTube client for Android. No account needed: Home, search, subscriptions, the queue
and history all work without logging in. Signing in is optional and only used if you want your own
YouTube subscriptions or comment on videos.

- **Ad-free playback**, with SponsorBlock skipping sponsor segments and an optional filter that
  hides AI-generated videos
- **Works with or without login.** Without one, Subscriptions shows the latest videos of the
  channels you follow; with one, your YouTube account's own subscriptions
- **Two themes:** NiiX Dark (black, dark glass with a pink edge, pink accents and JetBrains Mono)
  and NiiX Light (the same on white). By default it follows the phone between them
- **A player that keeps going:** background playback, picture-in-picture, and a player
  notification on the lock screen with previous, back 10 seconds, play/pause, forward 10 seconds,
  next and Close
- **Swipe the notification away and it closes**: the video stops, the app leaves the recent apps,
  and the cache is cleared if you want it to be
- **Local queue and history.** Swipe a video right to add it to the queue; watched videos are
  greyed out
- **Playlists and Watch later, on the phone.** Long-press a video and tap Save; they're in
  Library > Playlists with Play all and Shuffle, and can be exported to another phone
- **Built-in downloader** for single videos and whole queues
- **Fast and light on data:** videos start before the rest of the page is in, Shorts load ahead,
  and streams use HTTP/3 where the phone supports it
- **Links from Spotify, Facebook and SoundCloud.** A Spotify song, album or playlist plays the
  matching songs from YouTube. Public Facebook videos and SoundCloud songs and sets play in the
  player itself, just like YouTube videos. There's no browsing, searching or account on those
  sites: only the links people send you
- **9 languages:** English, Spanish, French, Russian, Turkish, Japanese, Korean and Chinese
  (simplified and traditional)

## The Look

<p align="center">
  <img src="screens/1.jpeg" width="200" alt="TestTube screenshot 1" />
  <img src="screens/2.jpeg" width="200" alt="TestTube screenshot 2" />
  <img src="screens/3.jpeg" width="200" alt="TestTube screenshot 3" />
  <img src="screens/4.jpeg" width="200" alt="TestTube screenshot 4" />
</p>

## Install

Requires Android 8.0 or newer. Two ways to get it:

- **[F-Droid](https://f-droid.org/packages/com.testtube.app/)** (once it's in F-Droid). F-Droid
  builds TestTube from this source and keeps it up to date.
- **[Releases](https://github.com/techniixdotcom/testtube/releases)** here on GitHub: download
  `testtube<version>.apk`. This version says when a new release is out and opens its page.

The two are signed with different keys, so switching between them means uninstalling first (which
deletes your history and settings). A release also has `testtubeplus<version>.apk`: the same app,
for phones that still have TestTube+, which updates to TestTube with everything kept.

On Android 12 and newer, Android asks you once to let the app open links (Settings, Apps,
TestTube, Open by default); the app takes you there on its first start.

## What it can't do

- **It can't hide you from YouTube.** YouTube and Google still see your IP address and the videos
  you watch, as with any YouTube client.
- **YouTube changes can break playback** until TestTube gets an update for them. The same goes
  for Facebook, which changes its pages often. Private, friends-only and group Facebook videos
  never play: TestTube doesn't log in to Facebook.
- **A Spotify song is matched on YouTube**, usually the right one but not always (a live take or
  a cover can come up); when nothing is close enough, you get YouTube's search results instead.
  The same goes for SoundCloud songs that SoundCloud only has as a 30-second preview (Go+).
  SoundCloud can also break playback with a change on its side, until TestTube is updated.
- **No casting** to a TV or Chromecast, and it's **Android only**.
- **On Android 13 and older a playing notification can't be swiped away**; pause first, or tap
  Close.

## Building it

What F-Droid does, on Linux:

1. Install a JDK (17 or newer), the Android SDK and NDK, and Rust with the Android targets and
   cargo-ndk:
   ```
   rustup target add aarch64-linux-android armv7-linux-androideabi
   cargo install cargo-ndk --locked
   ```
2. Point `ANDROID_HOME` at the SDK and `ANDROID_NDK_HOME` at the NDK.
3. Build:
   ```
   ./gradlew assembleRelease -Ptesttube.fdroid=true
   ```
   The unsigned APK is in `app/build/outputs/apk/release/`. Gradle builds the Rust core
   (`native/testtube-core`) with cargo-ndk on the way. `-Ptesttube.fdroid=true` turns off the
   app's GitHub update check.

## Licence

TestTube is free software under the GNU General Public License version 3: you can use, study,
change and share it, and anything you distribute built from it must stay free under the same terms.
NewPipe Extractor is GPL-3.0-or-later. It comes with no warranty. The full text is in
[`LICENSE`](LICENSE).

<p align="center">
  Peace and Love<br />
  techniix / cuteLiLi / QuacK / decoi
</p>

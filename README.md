<h1 align="center">
  <img src="screens/header.png" height="72" alt="TestTube" />
</h1>

<p align="center">
  in a world full of excess we give you under 7mb of simplicity
</p>

An ad-free YouTube client for Android. No account needed: Home, search, subscriptions, playlists,
the queue and history all work without logging in. Signing in is optional and only used if you want
your own YouTube subscriptions or want to comment on videos.

- **Ad-free playback**, with SponsorBlock skipping sponsor segments (marked green on the timeline)
  and an optional filter that hides AI-generated videos
- **Works with or without login.** Without one, Subscriptions shows the latest videos of the
  channels you follow, and you can import them from Google Takeout, NewPipe or an OPML file; with
  one, your YouTube account's own subscriptions
- **Show only what you want:** block a channel with a long-press and its videos are gone right
  away, turn Shorts off, or make Home just a search bar
- **Two themes:** NiiX Dark (black, dark glass with a pink edge, pink accents and JetBrains Mono)
  and NiiX Light (the same on white). By default it follows the phone between them
- **A player that keeps going:** background playback, picture-in-picture or a floating window, and
  a player notification on the lock screen with previous, back 10 seconds, play/pause, forward
  10 seconds, next and Close
- **It doesn't stop on a bad video or a bad connection:** a video that can't be played is skipped
  with a short message, and when you go offline the video waits and carries on by itself
- **Swipe the notification away and it closes**: the video stops, the app leaves the recent apps,
  and the cache is cleared if you want it to be
- **Local queue and history.** Swipe a video right to add it to the queue, from Home,
  Subscriptions, History or a playlist. Watched videos are greyed out, and a thin bar on the
  thumbnail shows how far you got
- **Playlists and Watch later, on the phone.** Long-press a video and tap Save; they're in
  Library > Playlists with Play all and Shuffle, and can be exported to another phone
- **Built-in downloader** for single videos, playlists and whole queues, as video or audio only
- **Comments:** read them without an account and tap a time in a comment to jump there; signed
  in, you can write and like them
- **Simple controls:** the player shows only what you need, with captions, audio track, segments
  and screen lock one tap away. Swipe gestures for brightness, volume and seeking can be switched
  on in Settings
- **Your data stays on the phone:** the queue, history, playlists and settings are kept nowhere
  else. The cache can be cleared by hand or every time you close the app, and Reset app puts
  everything back to a fresh install
- **Fast and light on data:** videos start before the rest of the page is in, Shorts load ahead,
  and streams use HTTP/3 where the phone supports it
- **Links from Spotify, Facebook and SoundCloud.** A Spotify song, album or playlist plays the
  matching songs from YouTube. Public Facebook videos and SoundCloud songs and sets play in the
  player itself, just like YouTube videos. There's no browsing, searching or account on those
  sites: only the links people send you
- **13 languages:** English, German, Spanish, French, Italian, Polish, Portuguese, Russian, Turkish, Japanese, Korean, and Chinese in simplified and traditional.

## The Look

<p align="center">
  <img src="screens/1.jpeg" width="200" alt="TestTube screenshot 1" />
  <img src="screens/2.jpeg" width="200" alt="TestTube screenshot 2" />
  <img src="screens/3.jpeg" width="200" alt="TestTube screenshot 3" />
  <img src="screens/4.jpeg" width="200" alt="TestTube screenshot 4" />
</p>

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
- **No casting** to a TV or Chromecast, and it's **Android only** (Android 8.0 or newer).
- **It doesn't update itself.** Updates come from the store you installed it from, or by
  installing the newer APK over it.
- **A download doesn't carry on after the app was closed completely**; start it again from
  Library > Downloads.
- **On Android 13 and older a playing notification can't be swiped away**; pause first, or tap
  Close.

## Licence

TestTube is free software under the GNU General Public License version 3: you can use, study,
change and share it, and anything you distribute built from it must stay free under the same terms.
NewPipe Extractor is GPL-3.0-or-later. It comes with no warranty. The full text is in
[`LICENSE`](LICENSE).

<p align="center">
  Peace and Love<br />
  techniix / cuteLiLi / QuacK / decoi
</p>

# How TestTube works

The full documentation: how the app works, what it sends where, and how to build and publish it.
The short version is in the [README](../README.md).

## How it works

Almost everything is native: the player, Home, Subscriptions, search, channel and playlist pages
(every channel tab), History, the queue, the screen under the video (description, comments and
suggestions) and the downloader are drawn by the app itself and get their data directly from
YouTube through the NewPipe Extractor. That makes it faster, smoother and fully under our control.

Only two small web views are left: the Google sign-in page, which can only open Google's and
YouTube's own sites, and the live chat of live streams. There is no YouTube website layer, no
injected scripts and no page bridge.

## Two editions

The code builds two apps (Gradle flavors in `app/build.gradle.kts`): **TestTube** (`standard`,
YouTube only) and **TestTube+** (`plus`). TestTube+ adds only what's in `app/src/plus`: opening
links from Spotify, Facebook and SoundCloud. Both have the same app id and signing key, so either installs
over the other with history and settings kept, and each one's updater only takes its own APK from
a release (`Edition.APK_PREFIX`).

- **Spotify links** (track, album, playlist, artist, podcast, spotify.link short links) are read
  from Spotify's public embed page, the one other websites show, without an account. Spotify's
  audio is encrypted and only plays in Spotify, so each song is searched on YouTube and the best
  match plays: same title and artist, about as long, and not a cover, live take or remix unless
  the song is one. An album or playlist plays its first song and queues the others (50 at most).
  An artist or a podcast show opens YouTube's search for it.
- **Facebook videos** (watch, reels, page videos, share and fb.watch links) are read from the
  video's public page, which carries direct MP4 links for Facebook's own player. There's no login,
  so private, friends-only and group videos don't play. Facebook changes its pages now and then,
  which can break this until it's updated. The rest of Facebook isn't opened by the app at all.
- **SoundCloud** (tracks, sets and albums, artists, on.soundcloud.com short links) is read through
  SoundCloud's own API with the public client id of its website, as NewPipe and yt-dlp do. A track
  plays as one MP3 file, or HLS in AAC or MP3; encrypted (DRM) formats are skipped. A set plays its
  first song and queues the others (100 at most); an artist opens YouTube's search for them. A song
  that SoundCloud only has as a 30-second preview (Go+) plays from YouTube instead.
- **Facebook videos and SoundCloud songs play in the same player as YouTube's**
  (`external/ExternalVideo`, `Engine.playExternal`): minimizing, the floating window, background
  play, the notification, the resume position, Back and the queue all work the same. When one ends,
  the queue goes on; with nothing queued, autoplay picks from YouTube's search for its title, as it
  does for a YouTube video without suggestions. The screen under it shows the title, uploader and
  description, with YouTube's search for the title as "Up next"; there are no comments, and they
  don't go into History (which opens videos on YouTube) or the downloader (YouTube's). Their ids
  have the site in front ("fb:…", "sc:…"), so they're never taken for a YouTube video's.

## Privacy

- **No analytics, crash reporting or ads.** History, the queue, your playlists and the channels you
  follow stay on the phone, and Android backups are off.
- **SponsorBlock** only gets the first 4 characters of a SHA-256 hash of the video ID
  (sponsor.ajay.app), so it can't tell which video you're watching. There are no dislike-count
  lookups.
- **Hide AI videos** (off by default) downloads the community AiSList from
  raw.githubusercontent.com once a day. Nothing about you is sent.
- **TestTube+ only:** opening a Spotify link asks open.spotify.com for that link's page; opening a
  Facebook video asks facebook.com for its page and Facebook's servers for the video; opening a
  SoundCloud link asks soundcloud.com (for its public client id) and SoundCloud's API and servers
  for the song. All like a browser without a login would. Nothing else is sent to Spotify, Facebook
  or SoundCloud, and nothing goes there unless you open such a link.
- **Update checks** ask GitHub (api.github.com) for new releases 5 seconds after the app starts,
  including test versions if "Pre-releases" is on; "Download" opens the release's page on
  github.com in the browser. Nothing about you is sent. Checks start on for a fresh install and
  off for anyone who updated without ever setting it, so an update never starts the popups. To
  switch them on or off, tap the TestTube logo on Home: "Check for updates automatically" under
  Updates.

## Native core (Rust)

`native/testtube-core` is a small Rust library, `libtesttube_core.so`, built for both ARM ABIs
into the APK. It runs YouTube's player JavaScript (the signature and n-parameter functions) in
QuickJS through [rquickjs](https://crates.io/crates/rquickjs), and searches big texts for the
extractor's regexes with Rust's [regex](https://crates.io/crates/regex) crate.

- **Why:** for the n parameter, NewPipe Extractor runs the whole player file (about 3 MB of
  JavaScript) plus a small helper. Rhino started a new context and parsed and ran all of it
  again on every call, so every new video waited for it. QuickJS keeps each piece of code
  evaluated and only calls the function after the first time.
- **Measured** on the player file from NewPipe Extractor's test data, through the real
  `JavaScript.run` path, on a desktop JVM: Rhino 740-2,000 ms per call, every call; QuickJS
  about 240 ms once per player version, then 0.01-0.05 ms per call. Phones are slower in
  both, by about the same factor.
- **Where:** `org.schabi.newpipe.extractor.utils.NativeJavaScript` (JNI) is used by
  `JavaScript.run`, `compileOrThrow` and `prepareOrThrow`. Code is evaluated once and kept
  under a handle (up to 4 pieces of code; the oldest is dropped). Stored player functions are
  loaded into it by `YoutubeJavaScriptPlayerManager.warmUp()`, which `AppGraph.warmUp()` runs
  in the background after the first screen. `App.onTrimMemory` frees it (about 30 MB) when
  Android asks while the app is in the background.
- **Safety:** each call has a 3 second limit, a 512 KB stack limit and a 256 MB memory limit;
  Rust panics come back as Java exceptions. If the library is missing or QuickJS fails on
  anything, the same call runs in Rhino, so playback never depends on the native library.
  Results are the same as Rhino's for every string result; a number comes back as JavaScript
  writes it (`6`, where Rhino wrote `6.0`), which YouTube's functions never return.
- **Build:** Gradle runs `cargo ndk` for each variant (`buildRustCore<Variant>`), so the APK
  build needs cargo, cargo-ndk, the `aarch64-linux-android` and `armv7-linux-androideabi`
  targets and an NDK; `BUILD.sh` installs all of these (using your own rustup if you have
  one). `-Ptesttube.skipRust=true` builds without it (Rhino only). `./BUILD.sh --test` also runs
  `cargo test`. rquickjs ships no bindings for Android, so a copy of `rquickjs-sys` with them
  added is in `native/vendor/rquickjs-sys` (see its `TESTTUBE.md`).
- **Benchmark:** `cargo bench --bench nparam -- <code.js> [function]` in
  `native/testtube-core`.
- **Regex search in big texts** (`regex_scan.rs`, `NativeRegex.java`): the extractor's regex
  searches over texts of 64 KB and up (the player file, HTML pages) go through
  `Parser.matchOrThrow` / `matchMultiplePatterns`, which ask Rust where the first match can
  start. Rust runs a relaxed version of the Java pattern that matches at every position the Java
  one can (backreferences become "any text", lookarounds, anchors and `\b` are dropped, `\w`
  `\d` `\s` become "the ASCII set or any non-ASCII character", negated classes keep Java's
  ASCII sets), so its first hit is never after Java's first match. Java then runs its own
  pattern from there with `matcher.find(start)`, so callers get exactly the `Matcher` a full
  Java scan gives; if the relaxed pattern doesn't match, neither can Java's. Anything else
  (case-insensitive, `\p{..}`, class intersections, ...) is searched by Java as before. Checked
  with every regex in the extractor and app on the real player file and 22 YouTube responses:
  1,679 cases, identical results; searches 8x faster overall. Pulling the n and sig functions
  out of a new player file (once per player version) went from about 150 + 70 ms to 40-60 +
  10 ms cold on a desktop JVM.
- **Not moved to Rust: JSON parsing.** NewPipe's nanojson fork is lazy and fast (285 MB/s on
  real responses, about 1.5 ms for a 450 KB page). Parsing in Rust is 2x faster, but sending the
  text in and the tree back through JNI costs more than that: measured on 22 real responses,
  62.7 ms through Rust against 28.8 ms in Java. The JS lexer that cuts a function out of the
  player stays in Java too (a few ms, once per player version).

## Build

One script, `BUILD.sh`, builds, tests and publishes TestTube, on Linux, macOS or WSL2 on Windows.
Run it without options for its menu; it is the same menu as in the maintainer's other apps (NiiX,
niixfliix), with the options that fit this app:

```
./BUILD.sh
What would you like to do?
  1) Build signed release APKs (asks for the version and edition)
  2) Build both editions and publish them to GitHub Releases (asks for the version)
  3) Publish already-built release APKs to GitHub Releases
  4) Build debug APKs (no signing key needed; asks for the version and edition)
  5) Install the built APK to a connected phone (shows the real error if it fails)
  6) Run the test suite
  7) Package a source archive for a reviewer (no keys)
  8) Record dependency hashes (supply-chain verification)
  9) Push source to GitHub (no release; asks for the version)
 10) Set the version for the next release
 11) Create signing keys (once, before your first signed build)
 12) Show the signing keys
 13) Use a signing key from another folder
 14) Switch to the shared Android key (one key for all apps)
 15) Back up all signing keys (~/.keys)
 16) Delete all build output
 17) Give the project folder back to you (after a run with sudo)
```

Or say it up front (`./BUILD.sh --help` lists every option):

```
./BUILD.sh --release                      # signed release APKs, both editions
./BUILD.sh --release --edition=plus       # only TestTube+
./BUILD.sh --release --install            # and install one on the connected phone
./BUILD.sh --debug                        # debug APKs
./BUILD.sh --test                         # the test suite, both editions
./BUILD.sh --publish                      # both editions, published to GitHub Releases
```

Release builds shorten class and method names with R8 to keep the APK small. Each release APK
gets its mapping file next to it in `dist/` (`testtube<version>.apk.mapping.txt`, kept locally,
not published); `retrace` from the Android SDK's command-line tools turns a crash report from
that build back into real names: `retrace dist/testtube3.0.5.apk.mapping.txt crash.txt`. Classes
stored with Gson, and enums stored by name, keep their names (see `app/proguard-rules.pro`).

It downloads the JDK and Android SDK it needs into `~/.testtube` (checking their checksums),
creates your signing key the first time, and puts the APKs in `dist/`: `testtube<version>.apk`
and `testtubeplus<version>.apk`. Installing over USB also sets every link of the app to open in it
(Android 12+), so nothing has to be ticked in Open by default on your own phones. The log of each run is in
`build.log`, and only the errors in `build-errors.log` when a build fails.

## Signing keys

Every signing key, for all your apps, is kept in one folder, `~/.keys`, that only you can open
(its `README.txt` says what each file is). TestTube's own key is in `~/.keys/testtube`; earlier
versions kept it in `~/.testtube/signing`, and the first run moves it.

`./BUILD.sh --use-shared-key` (option 14) moves TestTube to the Android key all your apps share
(`~/.keys/android`), for good. TestTube's own key signs, once, its approval of the shared key
(`lineage.bin`, Android's key rotation), and every APK built after that carries it: phones with
Android 9 or newer take it as a normal update and from then on only accept the shared key;
Android 8 keeps checking TestTube's own key. The in-app updater accepts the switch from 3.0.2 on,
so publish 3.0.2 or newer with the old key first; the script checks GitHub and warns otherwise.

`./BUILD.sh --backup-keys` (option 15) copies all of `~/.keys` to another folder and checks every
file. Keep two copies offline: anyone with these files can sign updates for your apps, and without
them no new version can update the app people have installed.

## Releases and updates

1. Set the new version with `./BUILD.sh --set-version` (option 10). It suggests one above the
   latest release on GitHub (3.0.3 there suggests 3.0.4; Enter takes it), changes
   `app/build.gradle.kts` and adds the version's section to `CHANGELOG.md`. Options 1, 2, 4 and 9
   ask the same question first, so the version can also be chosen right there; outside the menu,
   `--version=X.Y.Z` does it (for example `./BUILD.sh --publish --version=3.0.4`).
2. Write what changed under it in `CHANGELOG.md`: it becomes the release notes and the text of the
   update dialog. Publishing stops before building when that section is empty.
3. Run `./BUILD.sh --publish` (option 2). It builds both editions, checks that they are signed
   with your key, publishes them with `SHA256SUMS.txt`, and checks GitHub's size and SHA-256 of
   each APK, that TestTube's APK is listed first (updaters before 3.0.4 take a release's first
   APK) and that it is the latest release, which is what the apps' update check asks for.
   Publishing needs the GitHub CLI (`gh`); it is installed and logged in the first time.

The app doesn't install updates. From 3.0.8 it only says a new version is out and opens its page
on GitHub; Android's installer then takes the APK only if it is signed with the same key as the
installed app (or that key approved the new one).

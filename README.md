<div align="center">

<br/>

<img src="Logo.png" alt="FireTheDJ app icon" width="160" />

# FireTheDJ

### Your AI DJ for every party

<br/>

[![Latest release](https://img.shields.io/github/v/release/suryablaze02-byte/FireTheDJ?style=for-the-badge&labelColor=0d1117&color=ff7a45)](https://github.com/suryablaze02-byte/FireTheDJ/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-ff7a45?style=for-the-badge&labelColor=0d1117)](LICENSE)
[![Downloads](https://img.shields.io/github/downloads/suryablaze02-byte/FireTheDJ/total?style=for-the-badge&labelColor=0d1117&color=ff7a45)](https://github.com/suryablaze02-byte/FireTheDJ/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-ff7a45?style=for-the-badge&labelColor=0d1117&logo=android)](#download)
[![Support on Ko-fi](https://img.shields.io/badge/Support-Ko--fi-ff7a45?style=for-the-badge&labelColor=0d1117&logo=kofi&logoColor=white)](https://ko-fi.com/suryavardhan1)

<br/>

[**Features**](#features) · [**Screenshots**](#screenshots) · [**Download**](#download) · [**Install**](#install) · [**Build**](#build) · [**Contributing**](#contributing) · [**Support**](#support) · [**Disclaimer**](#disclaimer)

</div>

> [!IMPORTANT]
> FireTheDJ is an independent project. It is **not** affiliated with, endorsed by, or connected to YouTube, Google, Spotify, SponsorBlock, TCL, Audius, Jamendo or the Internet Archive in any way. Use it at your own discretion.

<div align="center">
<br/>
<img src="screenshots/00-banner.png" alt="FireTheDJ, your AI DJ for every party: it analyses every song, plans the set, mixes on the beat and lights up the screen" width="100%" />
</div>

---

FireTheDJ mixes music the way a DJ does, on its own. It listens to every track (tempo, beat grid,
key, phrases, drops, vocals, energy), sorts them into genre crates, and then plays a continuous
set: it picks what comes next, finds the right bar to leave the current track and the right bar
to bring the next one in, matches tempo and key, and performs the transition with real effects:
bass swaps, echo-outs, filter sweeps, loop rolls, backspins, scratches, vocal swaps. There is no
"mix now" button. The AI is the DJ.

<h2 id="features">Features</h2>

<table>
  <tr>
    <td width="50%" valign="top">

#### The DJ
- **Hands-free sets** from one genre crate or **all genres**; a different route through the same music every time.
- **Build me a set**: pick genres, a length (30 minutes to 4 hours) and languages; it finds songs on YouTube Music and in your library, analyses each one and puts the best in order.
- **Beat-matched transitions**: phrase-aligned exits and entries, tempo glide, key matching on the Camelot wheel (±2 semitones, key-locked).
- **11 transition recipes**: bass-swap, phaser and flanger blends, filter and lo-fi fades, echo-out, gate build & drop, backspin, scratch cut, vocal swap, loop & ramp.
- **Vocal tease**: a line of the singing loops alone, halves, then cuts to the next song two beats before its kick. When both songs sing the same word, it lands on that word.
- **Double-Time and Half-Time Mix**: two songs at twice or half each other's tempo (87 → 174 BPM) play together on one beat, each at its own speed, then the basslines swap.
- **Performs inside a track**: tempo pushes, loop-roll builds into drops, hook replays, a beat of silence before a big section.
- **Smooth or Trickster mode**: clean blends, or scratches, brakes, echo throws, sirens and air horns all through the set.
- **Songs join the set live**: tracks that finish analysing while a set plays are queued into it if they belong to the crate you picked.

#### Music sources
- **Your phone**: whole folders, rescanned on every launch.
- **YT Music**: browse YouTube Music's curated playlists by mood and genre, or paste any playlist or album link. Tracks stream; nothing is saved.
- **Spotify playlists**: paste a playlist or album link, or pick one of Spotify's own; its songs are found on YouTube Music and streamed from there. No Spotify account, nothing played from Spotify.
- **Audius, Jamendo, Internet Archive, M3U** links and direct audio links.

    </td>
    <td width="50%" valign="top">

#### Understanding the music
- **On-device analysis**: tempo to 0.01 BPM, beat phase, downbeats, 8-bar phrases, intro/outro, breakdowns, drops, hook, vocal bars, tempo changes.
- **Genre crates** detected from the audio, fused with tags and an online lookup.
- **Key detection** shown in Camelot notation.

#### Show & sound
- **10 visualizers**: Club, Chill Drive, Lo-fi Vibe, Acid Trip, Rabbit Hole, Neon Tunnel, Liquid Light and LED Field, plus two with the song's lyrics over its cover: Starlight flies through the words, Constellation turns them into stars. Full screen, portrait or landscape.
- **Live mixing view**: both decks, crossfader, rate, phase error, key and every effect as it happens.
- **Cast to a TV**: Miracast / Smart View screens show the visualizer in landscape; Chromecast & Google TV get the live mix ([how](docs/CASTING.md)).
- **Android Auto**: pick a crate in the car and the set starts.
- **FireTheDJ TV**: a separate Android TV app, run from the remote. The visualizers take over the screen and change look every 30 seconds; ◀ ▶ switches looks, OK brings up Home, Play/Pause and Stop.
- **Background play** with media controls, audio focus and headphone-unplug pause.
- **Guided tour** on first launch, on phone and TV.
- **Updates itself**: Settings shows new releases and what's new, and installs them.
- **A frosted-glass look** on phone and TV.

    </td>
  </tr>
</table>

<h2 id="screenshots">Screenshots</h2>

#### Sideways

<div align="center">
<table>
  <tr>
    <td align="center"><img src="screenshots/15-sideways-decks.png" width="400" alt="Two decks: the playing song with Tempo push on deck A, the next mix, and the Effects box shouting TEMPO PUSH"/><br/><sub>Turn the phone: both decks and the effects, live</sub></td>
    <td align="center"><img src="screenshots/16-sideways-effects.png" width="400" alt="Effects view: crossfade, rate, phase error, key, tempo, the mix's phases and every effect"/><br/><sub>Tap the effects panel for the full effects view</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/17-sideways-mix.png" width="400" alt="Mix tab sideways: your set with Start on the left, crates with their covers on the right"/><br/><sub>Mix: your set and the crates</sub></td>
    <td align="center"><img src="screenshots/18-acid-trip.png" width="400" alt="Acid Trip visualizer with the eight looks as picture tiles, and Stop, Pause and Skip"/><br/><sub>Full-screen visualizers: pick a look by its picture</sub></td>
  </tr>
</table>
</div>

#### Upright

<div align="center">
<table>
  <tr>
    <td align="center"><img src="screenshots/02-mix.png" width="200" alt="Mix tab: the Your set card with Start, and genre crates showing their covers"/><br/><sub>Mix: your set and the crates</sub></td>
    <td align="center"><img src="screenshots/03-music.png" width="200" alt="Music tab: add music, sources as cover collages, and songs with their tempo"/><br/><sub>Music: your sources and songs</sub></td>
    <td align="center"><img src="screenshots/04-now-playing.png" width="200" alt="Now Playing: the record with its spectrum, the song's tempo, key and language, the mix-out mark and the next mix"/><br/><sub>Now Playing</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/08-settings.png" width="200" alt="Settings: Phone, Light or Dark, stem separation and analysis"/><br/><sub>Settings: light, dark or as your phone</sub></td>
    <td align="center"><img src="screenshots/07-cast.png" width="200" alt="Play on a TV sheet"/><br/><sub>Play on a TV</sub></td>
    <td align="center"><img src="screenshots/19-mini-player.png" width="200" alt="Music tab with the mini player: the playing song, the trick now and pause"/><br/><sub>The set, from any tab</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/13-support.png" width="200" alt="Support FireTheDJ over UPI"/><br/><sub>Support over UPI</sub></td>
    <td></td>
    <td></td>
  </tr>
</table>
</div>

#### FireTheDJ TV

<div align="center">
<table>
  <tr>
    <td align="center"><img src="screenshots/09-tv-home.png" width="400" alt="FireTheDJ TV home: mode, crates with their covers, and music sources"/><br/><sub>Home: crates with their covers</sub></td>
    <td align="center"><img src="screenshots/10-tv-player.png" width="400" alt="TV decks: Loop roll glowing in the Effects box, the next mix and what's coming up"/><br/><sub>Now Playing: both decks and the effects, live</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="screenshots/11-tv-visualizer.png" width="400" alt="Acid Trip on the TV with the looks as a shelf of pictures and the playback controls"/><br/><sub>Visualizers: pick a look from the shelf</sub></td>
    <td align="center"><img src="screenshots/12-tv-settings.png" width="400" alt="TV Settings panel: Match TV, Light or Dark, updates and what's new"/><br/><sub>Settings: a panel down the side</sub></td>
  </tr>
</table>
</div>

<h2 id="download">Download</h2>

Grab the latest APK from the [**Releases**](https://github.com/suryablaze02-byte/FireTheDJ/releases) page. From 1.2.0 on, FireTheDJ tells you when a new version is out and installs it from **Settings**.

Or get it with [Obtainium](https://github.com/ImranR98/Obtainium), which installs straight from these releases and keeps the app updated:

[<img src=".github/obtainium-badge.png" alt="Get FireTheDJ on Obtainium" height="54">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.autodj%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsuryablaze02-byte%2FFireTheDJ%22%2C%22author%22%3A%22suryablaze02-byte%22%2C%22name%22%3A%22FireTheDJ%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22FireTheDJ-v%5B%5C%5C%5C%5Cd.%5D%2B%5C%5C%5C%5C.apk%5C%22%7D%22%7D)

Tap the badge on your Android phone with Obtainium installed; it sets Obtainium up to pick the phone APK. For the TV app, use [this link](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.autodj.tv%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fsuryablaze02-byte%2FFireTheDJ%22%2C%22author%22%3A%22suryablaze02-byte%22%2C%22name%22%3A%22FireTheDJ%20TV%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22FireTheDJ-TV-v%5B%5C%5C%5C%5Cd.%5D%2B%5C%5C%5C%5C.apk%5C%22%7D%22%7D) on the TV.

If nothing happens, open the link in Chrome rather than the GitHub app, and tap **Click here if you are not redirected**. Or add it by hand: in Obtainium, tap **Add App**, paste `https://github.com/suryablaze02-byte/FireTheDJ`, and set the **APK filter** to `FireTheDJ-v[\d.]+\.apk` for the phone or `FireTheDJ-TV-v[\d.]+\.apk` for the TV.

| App | For |
|---|---|
| **FireTheDJ** | Android phones and tablets |
| **FireTheDJ for Windows** | Windows 10 and 11 (64-bit): the phone app on a big screen, with the full stem separation model on PCs with a strong enough graphics card |
| **FireTheDJ TV** | Android TV and Google TV: shows up in the TV's app drawer, runs from the remote, and plays the visualizers full screen, rotating through all five while the mix plays. Add music from the TV's storage or a USB drive, or YT Music playlists. To install, copy the APK to the TV (USB drive, or an app like *Send Files to TV*) and open it with a file manager. |

| Needs | |
|---|---|
| Android 8.0+ | the apps |
| Android 10+ | casting the mix to a Chromecast |
| Android 13+ | YouTube Music streaming |

<h2 id="install">Install</h2>

<div align="center">

[![Download the latest APK](https://img.shields.io/badge/Download-latest%20APK-ff7a45?style=for-the-badge&labelColor=0d1117&logo=android)](https://github.com/suryablaze02-byte/FireTheDJ/releases/latest)
[![Installation Guide](https://img.shields.io/badge/Read%20the-Installation%20Guide-ff7a45?style=for-the-badge&labelColor=0d1117&logo=readthedocs&logoColor=white)](docs/INSTALL.md)

</div>

#### 📱 Phone or tablet

1. On your phone, open the [latest release](https://github.com/suryablaze02-byte/FireTheDJ/releases/latest) and tap **FireTheDJ-vX.Y.Z.apk** under *Assets*.
2. Open the downloaded file. If Android asks, allow installing from this source.
3. Tap **Install**. If Play Protect doesn't recognise the app, tap **More details › Install anyway**.

#### 💻 Windows

1. Download **FireTheDJ-Windows-vX.Y.Z.exe** from the [latest release](https://github.com/suryablaze02-byte/FireTheDJ/releases/latest) and open it.
2. If Windows says it protected your PC, click **More info › Run anyway**: the installer isn't signed with a paid certificate.

No installing? Unzip **FireTheDJ-Windows-vX.Y.Z-portable.zip** anywhere and open **FireTheDJ.exe** inside.

#### 📺 Android TV and Google TV

1. On the TV, install **Downloader** by AFTVnews from the Play Store.
2. In Downloader, type the code **`8923519`** and press **Go**. Under *Assets*, click **FireTheDJ-TV-vX.Y.Z.apk**.
3. Allow Downloader to install unknown apps when asked, then tap **Install**. FireTheDJ TV appears in your apps.

No Downloader? Send the APK from your phone with *Send Files to TV*, or use a USB drive. The [Installation Guide](docs/INSTALL.md) covers these, adb, first launch, permissions and troubleshooting.

<h2 id="build">Build</h2>

Requires JDK 17 and the Android SDK (platform 34).

```bash
./gradlew testPhoneFullDebugUnitTest assemblePhoneFullDebug assembleTvFullDebug
```

The phone and TV APKs land in `app/build/outputs/apk/phone/debug/` and `app/build/outputs/apk/tv/debug/`. Both apps share all the DJ code; the TV app's screens are in `app/src/tv`. Optional settings go in `local.properties`:

```properties
jamendo.clientId=…   # free at devportal.jamendo.com, for Jamendo links
cast.appId=…         # your Google Cast receiver, for visualizers on a Chromecast (docs/CASTING.md)
```

Release builds and signing: [docs/RELEASE_SIGNING.md](docs/RELEASE_SIGNING.md). How the DJ works inside, recipe by recipe and effect by effect: [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md).

<h2 id="contributing">Contributing</h2>

Contributions are welcome: bug reports, ideas, new transition recipes, visualizers, translations. Please read the [Contributing Guide](CONTRIBUTING.md) and the [Code of Conduct](CODE_OF_CONDUCT.md) before opening a pull request.

<div align="center">

<h2 id="support">Support</h2>

FireTheDJ is free and always will be. If it has played at your party, you can chip in on Ko-fi from anywhere, or over UPI in India (also in the app under **Settings › Support FireTheDJ**):

<br/>

<table>
  <tr>
    <td align="center" width="50%">
      <b>Ko-fi</b> · worldwide<br/><br/>
      <a href="https://ko-fi.com/suryavardhan1"><img src="https://ko-fi.com/img/githubbutton_sm.svg" alt="Support FireTheDJ on Ko-fi" height="40" /></a><br/><br/>
      <sub><a href="https://ko-fi.com/suryavardhan1">ko-fi.com/suryavardhan1</a></sub>
    </td>
    <td align="center" width="50%">
      <b>UPI</b> · India<br/><br/>
      <img src="upi_support.png" alt="UPI QR code to support FireTheDJ: mochi.vardhan@federal (Surya Vardhan)" width="220" /><br/>
      <sub>UPI ID: <code>mochi.vardhan@federal</code> · Surya Vardhan</sub>
    </td>
  </tr>
</table>

</div>

<h2 id="disclaimer">Disclaimer &amp; legal notice</h2>

FireTheDJ is an independent, community-driven music player and automatic mixer. It is **not** associated with Google LLC, YouTube, YouTube Music, Spotify, SponsorBlock, TCL, Audius, Jamendo, the Internet Archive, or any of their parent companies.

* **No media hosting.** FireTheDJ does not host, upload or store copyrighted music. It plays files already on your device, or streams from public, public-facing or user-provided sources at the time you play them. Streamed YouTube tracks are never saved; tracks from other services are only kept where that service allows downloads.
* **Your responsibility.** FireTheDJ is made for personal, non-commercial and educational use. You are responsible for making sure your use, including streaming, mixing, and playing music in public or at events, complies with the copyright laws where you are and with the terms of service of every service you use (including YouTube's). Playing music at a public event may need a public performance licence.
* **Unofficial interfaces.** YouTube and YouTube Music support relies on unofficial interfaces ([NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and YouTube Music's web API). They can stop working at any time, and their use may not be permitted by those services' terms.
* **No guarantees.** FireTheDJ is provided "as is", without warranty of any kind (see the licence). Genre, key and beat analysis are automatic estimates and can be wrong.
* **Trademarks.** YouTube, YouTube Music, Google Cast, Chromecast, Google TV, Android and Android Auto are trademarks of Google LLC; Spotify is a trademark of Spotify AB; Miracast is a trademark of the Wi-Fi Alliance; other names belong to their owners. They are used here only to describe compatibility.
* **Copyleft.** FireTheDJ is free software under the GPLv3. You may sell or redistribute copies, but any distribution must include the corresponding source under the same licence.

<h2 id="license">License</h2>

FireTheDJ is licensed under the **GNU General Public License v3.0**. See [LICENSE](LICENSE).

It builds on open-source work, including [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPLv3) for YouTube streams, [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media) and [Jetpack Compose](https://developer.android.com/jetpack/compose) (Apache 2.0). Cover art lookups use the iTunes Search API. The talking intros, skits and outros of YouTube uploads are skipped using [SponsorBlock](https://sponsor.ajay.app)'s community data (CC BY-NC-SA 4.0); only a 4-character prefix of a hash of the video id is sent.

<div align="center">
<br/>
<sub>Made with passion ❤️ by Surya</sub>
</div>

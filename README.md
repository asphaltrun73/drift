# Drift

A music player for the Sony NW-A306 Walkman (Android 14), built for personal use: white text floating on a pitch-black screen, giant clipped page titles, no separator lines, no panels, one accent colour — or "multi", where every accented thing picks its own pastel.

Drift is the fourth sibling of [Wheelhouse](https://github.com/asphaltrun73/wheelhouse) (click wheel), Alchemy (touch) and [Mosaic](https://github.com/asphaltrun73/mosaic) (tiles). It started as a copy of Mosaic and shares its engine; only the interface differs. The design is original — it keeps the *functions* a full-touch player needs, not any other player's look, fonts or artwork. Mockup: `docs/mockup/drift.html`.

## Engine (from Alchemy / Mosaic)

- Library from the SD card with automatic updates; hi-res playback at the native sample rate, 32-bit PCM to the direct (offload) path; gapless
- Knob EQ (10 bands, preamp, Bass, Treble, Balance, Width, limiter, parametric), Sony Sound bridge
- Background playback, side keys, headset and Bluetooth controls, home app, HOLD switch (off by default)

## Interface

- **Type:** Questrial for the display words and every list row — titles at 22 u over a grey line at 13 u; Inter for the giant page titles, the headings and anything numeric (both SIL OFL, bundled). A page's giant title takes the accent on its last two or three letters
- **Home:** six big words — music, cover flow (always in the accent), playlists, folders, my list, settings — over a 4 × 12 wall of album covers that keep turning over, the last column shaded away and the bottom row fading out. The play mark sits in the bottom-right corner, big and tucked part-way under the right edge, and a tap opens Now Playing. Drag left for the shelves: pinned, recent and new, each a carousel that snaps with the middle cover biggest
- **Music:** the giant "music" clipped past the top-left corner and still while you swipe; the headings row (ALBUMS, ARTISTS, SONGS, GENRES, PLAYLISTS) with the current one at the left margin, following your finger at 0.8×
- **Cover flow:** the albums in a row, each turned 64° away and mirrored in the floor; tap the front one and it flies at you, turning over onto the album's page
- **Playlists of your own:** made here and kept by path, so a rescan never empties them. "my list" is the curated one, in the home menu. A long press on any song offers: play next, add to the queue, add to my list, add to a playlist, love, go to the album or the artist
- **Rows:** no letter tiles or avatars — cover, title, grey line. An artist's last name shows in the accent. A song row carries its format and quality on the right — "FLAC 16/44.1", "MP3 320" — in the accent, half-lit when the file is compressed, over the time in grey
- **Artist / album:** the cover blurred behind the top, rounded Play / Shuffle / Pin buttons
- **Now playing:** the artwork fills the top of the screen edge to edge and sinks into pitch black above the controls, with the song over it, the time bar, the format with its unit, and the marks themselves — shuffle, back, the Sony play/pause turn, forward, repeat. Throw the artwork sideways to change track; swipe in from an edge to leave
- **Equalizer:** the response graph (drag a band), knobs for preamp, bass, treble, balance and width, presets as words, limiter and parametric switches
- **Motion:** pages stack like cards (the one below drifts left and darkens); every scrolling page stretches as a whole — title, headings and rows — with a long, slow rubber band at top and bottom. Every duration comes from `Motion` in `ui/Design.kt`
- **Volume:** a line of Drift's own at the right edge with the level above it, both in the accent; slide it to set the level
- **Mini player:** pitch black, flush with the bottom edge, on every page but Now Playing. Drift draws no status bar of its own — Android's is one swipe down away

Portrait only.

## Build

    JAVA_HOME="/c/Program Files/Android/Android Studio/jbr" ./gradlew assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk
    adb shell cmd package compile -m speed -f app.drift

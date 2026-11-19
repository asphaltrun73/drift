# Drift

A music player for the Sony NW-A306 Walkman (Android 14), built for personal use: white text floating on a pitch-black screen, giant clipped page titles, no separator lines, no panels, one accent colour — or "multi", where every accented thing picks its own pastel.

Drift is the fourth sibling of [Wheelhouse](https://github.com/asphaltrun73/wheelhouse) (click wheel), Alchemy (touch) and [Mosaic](https://github.com/asphaltrun73/mosaic) (tiles). It started as a copy of Mosaic and shares its engine; only the interface differs. The design is original — it keeps the *functions* a full-touch player needs, not any other player's look, fonts or artwork. Mockup: `docs/mockup/drift.html`.

## Engine (from Alchemy / Mosaic)

- Library from the SD card with automatic updates; hi-res playback at the native sample rate, 32-bit PCM to the direct (offload) path; gapless
- Knob EQ (10 bands, preamp, Bass, Treble, Balance, Width, limiter, parametric), Sony Sound bridge
- Background playback, side keys, headset and Bluetooth controls, home app, HOLD switch (off by default)

## Interface

- **Type:** Questrial for the display words and every list row — titles at 22 u over a grey line at 13 u; Inter for the giant page titles, the headings and anything numeric (both SIL OFL, bundled). A page's giant title takes the accent on its last two or three letters
- **Home:** "DRIFT" and four big words — music, playlists, folders, settings — over a 4 × 12 wall of album covers that keep turning over, the last column shaded away and the bottom row fading out. Drag left for the shelves: pinned, recent, new
- **Music:** the giant "music" clipped past the top-left corner; the headings row (ALBUMS, ARTISTS, SONGS, GENRES, PLAYLISTS) with the current one at the left margin; the row follows your finger at 0.8× and the title at 0.24×
- **Rows:** no letter tiles or avatars — cover, title, grey line. An artist's last name shows in the accent
- **Artist / album:** the cover blurred behind the top, rounded Play / Shuffle / Pin buttons
- **Now playing:** the album and the ones around it drift blurred across the top, with a circled arrow pushed off the left edge; then the cover (throw it sideways to change track), the song and the artist, the time bar, the format with its unit, and a row of thin rings — shuffle, back, the Sony play/pause turn, forward, repeat
- **Equalizer:** the response graph (drag a band), knobs for preamp, bass, treble, balance and width, presets as words, limiter and parametric switches
- **Motion:** pages stack like cards (the one below drifts left and darkens); every scrolling page stretches as a whole — title, headings and rows — with a long, slow rubber band at top and bottom
- **Mini player:** pitch black, flush with the bottom edge, on every page but Now Playing. Drift draws no status bar of its own — Android's is one swipe down away

Portrait only.

## Build

    JAVA_HOME="/c/Program Files/Android/Android Studio/jbr" ./gradlew assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk
    adb shell cmd package compile -m speed -f app.drift

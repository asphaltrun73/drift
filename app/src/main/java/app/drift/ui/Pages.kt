package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.Entry
import app.drift.albumFormat
import app.drift.data.LibraryBuilder
import app.drift.data.Track
import app.drift.duration
import app.drift.nav.AlbumScreen
import app.drift.nav.ArtistScreen
import app.drift.nav.EntriesScreen
import app.drift.nav.Glyph
import app.drift.nav.ListScreen
import app.drift.nav.SearchScreen
import app.drift.nav.SettingsScreen
import app.drift.searchEntries
import app.drift.songSheet
import app.drift.spec

/* Artist, album, list, settings and search pages. */

// ------------------------------------------------------------------------------------ the artwork

/** The artwork across the top of an album or artist page: a full-width square. */
private const val ART = 360f

/**
 * Where a cover lands when cover flow turns it over: the artwork itself showing faintly from the
 * top edge and fading away into the black by the middle of the screen, the words and the songs
 * scrolling over it while it stays where it is.
 *
 * Every album and artist page wears it now, whichever way it was reached. What used to be here was
 * a blurred, darkened panel of the same cover with the words on top — the one corner of Drift that
 * still looked like a stock music app, and the only page that did not match the one cover flow
 * opens.
 */
@Composable
private fun ArtTop(
    app: AppState,
    art: Track,
    modifier: Modifier = Modifier,
    photo: java.io.File? = null,
    fade: () -> Float,
) {
    // A face carries a little further up than a sleeve does: mono photographs are already dark,
    // and at the sleeve's weight they disappear into the black before the eye finds them.
    val m = modifier
        .graphicsLayer { alpha = (if (photo != null) 0.44f else 0.32f) * fade() }
        .drawWithContent {
            drawContent()
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent, 0.25f to Color.Black.copy(alpha = 0.35f),
                    0.6f to Color.Black.copy(alpha = 0.82f), 0.85f to Color.Black, 1f to Color.Black,
                )
            )
        }
    if (photo != null) PhotoArt(photo, ART, m) else AlbumArt(app.library.library, art, ART, m)
}

/** Where the words start: far enough down the artwork that the cover is still a cover. */
private const val ART_WORDS = ART - 118f

/** The row of buttons under the words: play, shuffle, pin. */
@Composable
private fun Actions(content: @Composable () -> Unit) {
    Row(Modifier.padding(top = 12.u), horizontalArrangement = Arrangement.spacedBy(8.u)) { content() }
}

// ------------------------------------------------------------------------------------ artist

@Composable
fun ArtistPage(app: AppState, sc: ArtistScreen) {
    val a = sc.artist
    val acc = accent()
    val lib = app.library.library
    // Flown into from the artist row, the page arrives out of the black the turning cover left
    // behind; reached any other way, the card slide is the transition and nothing else moves.
    val enter = remember { Animatable(if (sc.fromCover) 0f else 1f) }
    LaunchedEffect(Unit) { if (sc.fromCover) enter.animateTo(1f, tween(Motion.PAGE_IN, easing = Glide)) }
    val songs = a.songs
    Box(Modifier.fillMaxSize().background(D.bg)) {
        ArtTop(app, a.albums.first().cover, Modifier.align(Alignment.TopCenter), photo = ArtistArt.of(a.name)) { enter.value }
        Column(
            Modifier.fillMaxSize().rubber().verticalScroll(sc.scroll)
                .graphicsLayer {
                    alpha = enter.value
                    translationY = (1f - enter.value) * 26f * size.height / 640f
                }
                .padding(bottom = 90.u),
        ) {
            Spacer(Modifier.height(ART_WORDS.u))
            Column(Modifier.padding(horizontal = 16.u)) {
                BasicText(
                    nameText(a.name.lowercase(), acc.color),
                    style = dq(30f, D.txt, track = -0.6f, lh = 1.05f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    "${a.albums.size} album${if (a.albums.size > 1) "s" else ""} · ${songs.size} songs",
                    Modifier.padding(top = 3.u), style = dq(12f, D.mute, lh = 1.3f), maxLines = 1,
                )
                Actions {
                    Pill("Play all", Line.Play, primary = true, iconScale = 0.55f) { app.play(songs, 0) }
                    Pill("Shuffle", Line.Shuffle, primary = false, iconScale = 0.8f) {
                        if (!app.prefs.shuffle) app.toggleShuffle()
                        app.play(songs.shuffled(), 0)
                    }
                    val pinned = app.isPinned(a)
                    Pill(if (pinned) "Pinned" else "Pin", Line.Pin, primary = pinned) { app.togglePin(a) }
                }
            }
            Kick("albums", Modifier.padding(start = 16.u, top = 18.u, bottom = 8.u))
            Column(Modifier.padding(horizontal = 16.u)) {
                a.albums.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.u)) {
                        for (al in row) {
                            Column(Modifier.weight(1f).padding(bottom = 12.u).tap { app.openAlbum(al) }) {
                                AlbumArtFill(lib, al.cover, Modifier.clip(RoundedCornerShape(8.u)))
                                BasicText(al.title, Modifier.padding(top = 5.u), style = dq(13f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(if (al.year > 0) al.year.toString() else " ", style = dq(11.5f, D.mute, lh = 1.2f), maxLines = 1)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ album

@Composable
fun AlbumPage(app: AppState, sc: AlbumScreen) {
    val acc = accent()
    val al = sc.album
    val lib = app.library.library
    val multiDisc = remember(al) { al.tracks.map { it.disc }.distinct().size > 1 }
    val minutes = Math.round(al.tracks.sumOf { it.durationMs } / 60_000.0)
    val enter = remember { Animatable(if (sc.fromCover) 0f else 1f) }
    LaunchedEffect(Unit) { if (sc.fromCover) enter.animateTo(1f, tween(Motion.PAGE_IN, easing = Glide)) }

    Box(Modifier.fillMaxSize().background(D.bg)) {
        ArtTop(app, al.cover, Modifier.align(Alignment.TopCenter)) { enter.value }
        LazyColumn(
            Modifier.fillMaxSize().rubber().graphicsLayer {
                alpha = enter.value
                translationY = (1f - enter.value) * 26f * size.height / 640f
            },
            state = sc.scroll,
            contentPadding = PaddingValues(top = ART_WORDS.u, bottom = 90.u),
        ) {
            item(key = "head") {
                Column(Modifier.padding(start = 16.u, end = 16.u, bottom = 10.u)) {
                    BasicText(al.title.lowercase(), style = dq(30f, D.txt, track = -0.6f, lh = 1.05f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        al.artist,
                        Modifier.padding(top = 4.u).tap { lib.artists.firstOrNull { x -> x.name == al.artist }?.let { app.openArtist(it) } },
                        style = dq(13.5f, D.soft, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        al.year.takeIf { it > 0 }?.toString(),
                        al.genre.takeIf { it != LibraryBuilder.UNKNOWN_GENRE },
                        "${al.tracks.size} song" + if (al.tracks.size == 1) "" else "s", "$minutes min",
                    )
                    BasicText(meta.joinToString(" · "), Modifier.padding(top = 3.u), style = dq(12f, D.mute, lh = 1.3f), maxLines = 1)
                    Actions {
                        Pill("Play", Line.Play, primary = true, iconScale = 0.55f) { app.play(al.tracks, 0) }
                        Pill("Shuffle", Line.Shuffle, primary = false, iconScale = 0.8f) {
                            if (!app.prefs.shuffle) app.toggleShuffle()
                            app.play(al.tracks.shuffled(), 0)
                        }
                        val pinned = app.isPinned(al)
                        Pill(if (pinned) "Pinned" else "Pin", Line.Pin, primary = pinned) { app.togglePin(al) }
                    }
                    BasicText(
                        app.albumFormat(al), Modifier.padding(top = 12.u),
                        style = mt(11f, acc.color, 700, track = 1f), maxLines = 1,
                    )
                }
            }
            items(al.tracks.size) { i -> AlbumTrackRow(app, al, i, multiDisc) }
        }
    }
}

/** One song of an album: its number, its title, and what it is on the right. */
@Composable
internal fun AlbumTrackRow(app: AppState, al: app.drift.data.Album, i: Int, multiDisc: Boolean) {
    val acc = accent()
    val t = al.tracks[i]
    val playing = app.player.current?.id == t.id
    Row(
        Modifier.fillMaxWidth()
            .tapHold({ app.play(al.tracks, i) }, { app.songSheet(t) })
            .padding(horizontal = 16.u, vertical = 7.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.u),
    ) {
        val n = if (t.number > 0) (if (multiDisc) "${t.disc}-${t.number}" else "${t.number}") else "${i + 1}"
        BasicText(n, Modifier.width(if (multiDisc) 34.u else 26.u), style = mt(13f, if (playing) acc.color else D.mute).copy(fontFeatureSettings = "tnum"))
        BasicText(
            t.title, Modifier.weight(1f), style = dq(19f, if (playing) acc.color else D.txt, track = -0.3f, lh = 1.15f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Column(horizontalAlignment = Alignment.End) {
            Spec(app.spec(t))
            BasicText(
                duration(t.durationMs), Modifier.padding(top = 3.u),
                style = mt(12f, D.mute).copy(fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
    }
}

// ------------------------------------------------------------------------------------ lists

/** The space a page-level giant title leaves above the rows. */
private const val MEGA_H = 88f

/**
 * The giant title, drawn *outside* the scrolling list so that the part of it tucked past the
 * corner comes into view when the page is pulled down. It rides up with the rows until it is gone.
 */
@Composable
private fun MegaHead(title: String, scrolled: () -> Float) {
    Mega(title.lowercase(), Modifier.graphicsLayer { translationY = -scrolled() })
}

/** How far a list has travelled from its very top (a big number once the first row is past). */
private fun LazyListState.fromTop(): Float =
    if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else 100_000f

private fun LazyGridState.fromTop(): Float =
    if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else 100_000f

/** Playlists, folders: rows under a giant title. */
@Composable
fun EntriesPage(app: AppState, sc: EntriesScreen) {
    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize().rubber()) {
        MegaHead(sc.title) { grid.fromTop() }
        EntryGrid(app, sc.entries, grid, top = MEGA_H)
    }
}

/** Any other list (drill-downs, queue, device settings) in Drift's rows. */
@Composable
fun ListPage(app: AppState, sc: ListScreen) {
    val acc = accent()
    val items = sc.items
    val lib = app.library.library
    Box(Modifier.fillMaxSize().rubber()) {
        MegaHead(sc.title) { sc.scroll.fromTop() }
        LazyColumn(
            Modifier.fillMaxSize(), state = sc.scroll,
            contentPadding = PaddingValues(start = 16.u, end = 16.u, top = MEGA_H.u, bottom = 80.u),
        ) {
            items(items.size) { k ->
                val it = items[k]
                val color = if (it.check || it.glyph == Glyph.Play) acc.color else D.txt
                RowLine(
                    // A menu row's own text is its second line, so the tag goes in by name: passed
                    // positionally it lands in the grey right-hand slot instead of the accent one.
                    AnnotatedString(it.label), it.right, it.art, lib, spec = it.spec, photo = it.photo,
                    titleColor = color,
                    trailing = if (it.toggle != null) ({ Sw(it.toggle) { app.tapRow(sc, k) } }) else null,
                    onLong = it.onLong,
                    onTap = if (!it.info && it.action != null) ({ app.tapRow(sc, k) }) else null,
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------ settings

@Composable
fun SettingsPage(app: AppState, sc: SettingsScreen) {
    val acc = accent()
    Box(Modifier.fillMaxSize().rubber()) {
        MegaHead("settings") { sc.scroll.value.toFloat() }
        Column(Modifier.fillMaxSize().verticalScroll(sc.scroll).padding(bottom = 80.u)) {
            Spacer(Modifier.height(MEGA_H.u))
            Column(Modifier.padding(horizontal = 16.u)) {
                SetRow("Accent", acc.name, null, null)
                Row(Modifier.padding(top = 4.u, bottom = 12.u), horizontalArrangement = Arrangement.spacedBy(8.u)) {
                    for (a in Accents.all) {
                        val swatch = if (a.key == Accents.MULTI)
                            Brush.sweepGradient(Accents.pastels.map { it.color } + Accents.pastels[0].color)
                        else androidx.compose.ui.graphics.SolidColor(a.color)
                        Box(
                            Modifier.size(28.u)
                                .then(if (a.key == acc.key) Modifier.border(2.u, Color.White, CircleShape).padding(4.u) else Modifier.padding(0.u))
                                .clip(CircleShape).background(swatch).tap { app.setAccent(a.key) }
                        )
                    }
                }
                for (it in app.settingsItems()) {
                    SetRow(
                        it.label.replaceFirstChar { c -> c.uppercase() }, it.right, it.toggle,
                        onTap = it.action,
                    )
                }
            }
        }
    }
}

@Composable
private fun SetRow(label: String, sub: String?, toggle: Boolean?, onTap: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().then(if (onTap != null) Modifier.tap(onTap) else Modifier).padding(vertical = 10.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.u),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(label, style = dq(20f, D.txt, track = -0.3f, lh = 1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrEmpty()) BasicText(sub, style = dq(12f, D.mute, lh = 1.3f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (toggle != null && onTap != null) Sw(toggle, onClick = onTap)
    }
}

// ------------------------------------------------------------------------------------ search

@Composable
fun SearchPage(app: AppState, sc: SearchScreen) {
    val acc = accent()
    val q = sc.query
    val lib = app.library.library
    val entries = remember(q, lib) { app.searchEntries(q) }
    val focus = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().rubber()) {
        Mega("search")
        Column(Modifier.fillMaxSize().padding(top = 80.u)) {
            BasicTextField(
                q, { sc.query = it },
                Modifier.padding(horizontal = 16.u).fillMaxWidth().clip(RoundedCornerShape(10.u))
                    .background(D.ink2).padding(horizontal = 12.u, vertical = 10.u).focusRequester(focus),
                textStyle = dq(17f, D.txt),
                singleLine = true,
                cursorBrush = SolidColor(acc.color),
                decorationBox = { inner ->
                    Box {
                        if (q.isEmpty()) BasicText("Artist, album or song", style = dq(17f, D.mute))
                        inner()
                    }
                },
            )
            Box(Modifier.weight(1f)) { EntryGrid(app, entries, grid) }
        }
    }
}

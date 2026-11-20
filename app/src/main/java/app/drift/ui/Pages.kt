package app.drift.ui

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
import androidx.compose.foundation.layout.requiredSize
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDecoration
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

// ------------------------------------------------------------------------------------ hero

/** The top of an artist or album page: the cover blurred and darkened behind, a back button, a kicker. */
@Composable
private fun Hero(app: AppState, art: Track, kicker: String, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(210.u).clipToBounds()) {
        AlbumArt(app.library.library, art, 400f, Modifier.align(Alignment.Center).requiredSize(400.u).blur(18.u))
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
        Row(Modifier.padding(start = 16.u, top = 12.u), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.u)) {
            Box(Modifier.size(34.u).clip(RoundedCornerShape(10.u)).background(D.ink2).tap { app.back() }, contentAlignment = Alignment.Center) {
                Icon(Line.Back, D.txt, 1f)
            }
            Kick(kicker, color = D.soft)
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 16.u, end = 16.u, bottom = 14.u)) { content() }
    }
}

@Composable
private fun Actions(content: @Composable () -> Unit) {
    Row(Modifier.padding(start = 16.u, end = 16.u, top = 12.u, bottom = 4.u), horizontalArrangement = Arrangement.spacedBy(8.u)) { content() }
}

// ------------------------------------------------------------------------------------ artist

@Composable
fun ArtistPage(app: AppState, sc: ArtistScreen) {
    val a = sc.artist
    val acc = accent()
    val lib = app.library.library
    Column(Modifier.fillMaxSize().rubber().verticalScroll(sc.scroll).padding(bottom = 80.u)) {
        Hero(app, a.albums.first().cover, "artist") {
            Column {
                BasicText(nameText(a.name.lowercase(), acc.color), style = dq(30f, D.txt, track = -0.6f, lh = 1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText("${a.albums.size} album${if (a.albums.size > 1) "s" else ""} · ${a.songs.size} songs", Modifier.padding(top = 4.u), style = dq(12.5f, D.soft, lh = 1.3f))
            }
        }
        Actions {
            Pill("Play all", Line.Play, primary = true, iconScale = 0.55f) { app.play(a.songs, 0) }
            Pill("Shuffle", Line.Shuffle, primary = false, iconScale = 0.8f) { if (!app.prefs.shuffle) app.toggleShuffle(); app.play(a.songs.shuffled(), 0) }
            val pinned = app.isPinned(a)
            Pill(if (pinned) "Pinned" else "Pin", Line.Pin, primary = pinned) { app.togglePin(a) }
        }
        Kick("albums", Modifier.padding(start = 16.u, top = 14.u, bottom = 8.u))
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

// ------------------------------------------------------------------------------------ album

@Composable
fun AlbumPage(app: AppState, sc: AlbumScreen) {
    val acc = accent()
    val al = sc.album
    val lib = app.library.library
    val cur = app.player.current
    val minutes = Math.round(al.tracks.sumOf { it.durationMs } / 60_000.0)
    val multiDisc = remember(al) { al.tracks.map { it.disc }.distinct().size > 1 }
    LazyColumn(Modifier.fillMaxSize().rubber(), state = sc.scroll, contentPadding = PaddingValues(bottom = 80.u)) {
        item(key = "head") {
            Column {
                Hero(app, al.cover, "album") {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.u), verticalAlignment = Alignment.Bottom) {
                        AlbumArt(lib, al.cover, 128f, Modifier.clip(RoundedCornerShape(10.u)))
                        Column(Modifier.padding(bottom = 2.u)) {
                            BasicText(al.title.lowercase(), style = dq(30f, D.txt, track = -0.6f, lh = 1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            BasicText(
                                al.artist, Modifier.padding(top = 4.u).tap { lib.artists.firstOrNull { it.name == al.artist }?.let { app.openArtist(it) } },
                                style = dq(12.5f, D.soft, lh = 1.3f).copy(textDecoration = TextDecoration.Underline), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val meta = listOfNotNull(al.year.takeIf { it > 0 }?.toString(), al.genre.takeIf { it != LibraryBuilder.UNKNOWN_GENRE }, "$minutes min")
                            BasicText(meta.joinToString(" · "), Modifier.padding(top = 4.u), style = dq(12.5f, D.soft, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(
                                app.albumFormat(al),
                                Modifier.padding(top = 6.u).clip(RoundedCornerShape(6.u)).background(acc.color.copy(alpha = 0.16f)).padding(horizontal = 7.u, vertical = 3.u),
                                style = dq(11f, acc.color, track = 0.7f), maxLines = 1,
                            )
                        }
                    }
                }
                Actions {
                    Pill("Play", Line.Play, primary = true, iconScale = 0.55f) { app.play(al.tracks, 0) }
                    Pill("Shuffle", Line.Shuffle, primary = false, iconScale = 0.8f) { if (!app.prefs.shuffle) app.toggleShuffle(); app.play(al.tracks.shuffled(), 0) }
                    val pinned = app.isPinned(al)
                    Pill(if (pinned) "Pinned" else "Pin", Line.Pin, primary = pinned) { app.togglePin(al) }
                }
                Spacer(Modifier.height(4.u))
            }
        }
        items(al.tracks.size) { i -> AlbumTrackRow(app, al, i, multiDisc) }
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
                    AnnotatedString(it.label), it.right, it.art, lib, spec = it.spec,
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

package com.ipvio.stream

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

/**
 * Pure rules for the 2.0.12 Adults left-menu entry (Android-free, unit tested).
 * Hidden when Hide adult content is on and no PIN is set, or when the playlist has no adult titles.
 * With a PIN set, the entry stays visible (titles play after the PIN). Adults stays last in the Live TV category list.
 */
object AdultsLogic {
    /** Built-in Live TV (and Movies) left-list key: one top-level Adults row, never a collapsed country. */
    const val KEY = "ADULTS"

    fun showEntry(hideAdult: Boolean, pinSet: Boolean, hasAdults: Boolean): Boolean =
        hasAdults && (!hideAdult || pinSet)

    /** Hide-adult is the only switch that may remove adult titles. A PIN (or Hide off) keeps them visible but locked. */
    fun parentalAllows(hideAdult: Boolean, pinSet: Boolean): Boolean = !hideAdult || pinSet

    /** Adult titles the country/tag "ignore" filters must not drop while parental settings say they stay visible. */
    fun keepDespiteIgnore(item: Item, hideAdult: Boolean, pinSet: Boolean): Boolean =
        parentalAllows(hideAdult, pinSet) && AdultContent.isAdult(item)

    fun hasAdults(items: List<Item>): Boolean = items.any { AdultContent.isAdult(it) }
    fun hasAdultLive(items: List<Item>): Boolean = items.any { it.kind == Kind.LIVE && AdultContent.isAdult(it) }
    fun adultLive(items: List<Item>): List<Item> = items.filter { it.kind == Kind.LIVE && AdultContent.isAdult(it) }

    fun isAdultSectionKey(key: String): Boolean {
        if (key == KEY || key == LiveCats.HEADER_PREFIX + LiveCats.ADULT) return true
        if (key.startsWith(LiveCats.HEADER_PREFIX) || key.startsWith(LiveCats.VIRTUAL_PREFIX)) return false
        if (key.startsWith("c:") || key.contains('|') && key.startsWith("t:")) return false
        return key.isNotEmpty() && LiveCats.info(key).country == LiveCats.ADULT
    }

    /**
     * Live TV category keys: drop the Adults country (header and its groups, also if HiddenCats hid them)
     * and append one top-level [KEY] at the bottom when [showAdults].
     */
    fun liveNavNames(sectionNames: List<String>, showAdults: Boolean): List<String> {
        val rest = sectionNames.filter { !isAdultSectionKey(it) }
        return if (showAdults) rest + KEY else rest
    }

    class Sections(
        val live: Map<String, List<Item>>,
        val movies: Map<String, List<Item>>,
        val series: Map<String, List<Item>>
    ) {
        val liveAll: List<Item> get() = live.values.flatten()
        fun isEmpty() = live.isEmpty() && movies.isEmpty() && series.isEmpty()
    }

    fun sections(items: List<Item>): Sections {
        val live = LinkedHashMap<String, ArrayList<Item>>()
        val movies = LinkedHashMap<String, ArrayList<Item>>()
        val series = LinkedHashMap<String, ArrayList<Item>>()
        for (i in items) {
            if (!AdultContent.isAdult(i)) continue
            val m = when (i.kind) {
                Kind.LIVE -> live
                Kind.MOVIE -> movies
                Kind.SERIES -> series
            }
            m.getOrPut(i.group) { ArrayList() }.add(i)
        }
        return Sections(live, movies, series)
    }

    fun liveLabel(group: String): String = LiveCats.title(group)
    fun vodLabel(group: String): String {
        val i = VodCats.info(group)
        return if (i.label.isNotBlank()) i.label else group
    }
}

/** 2.0.12: left-menu Adults page – all adult live channels, plus adult movie/series categories if any. */
@Composable
fun AdultsScreen(all: List<Item>, onOpen: (Item) -> Unit, onTab: (Int) -> Unit) {
    SideEffect { ContentFocus.tab = MenuLogic.ADULTS }
    val data = remember(all, Parental.version) { AdultsLogic.sections(all) }
    val show = AdultsLogic.showEntry(Parental.hideAdult, Parental.pinSet, !data.isEmpty())
    LaunchedEffect(show) { if (!show) onTab(MenuLogic.LIVE) }
    val liveAll = data.liveAll
    val firstMovie = data.movies.keys.firstOrNull()
    val firstSeries = data.series.keys.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        if (data.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(
                    AIcon.Lock, "Keine Sender", "In dieser Kategorie gibt es keine Sender. Links eine andere Kategorie wählen.",
                    action = "Zu Live TV", actionModifier = Modifier.focusRequester(ContentFocus.req)
                ) { onTab(MenuLogic.LIVE) }
            }
            return@Box
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item(key = "head") {
                Row(
                    Modifier.fillMaxWidth().padding(start = dpx(29), end = dpx(28), top = dpx(28), bottom = dpx(8)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MenuIcon(MenuLogic.ADULTS, Color.White, Modifier.size(dpx(36)))
                    Spacer(Modifier.width(dpx(16)))
                    Text("Erwachsene", color = Color.White, fontSize = spx(28), fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            if (data.live.isNotEmpty()) {
                item(key = "liveh") { RowTitle("Live TV", null, null, onAll = null) }
                item(key = "live") {
                    ChannelDetailRows(liveAll, ContentFocus.req) { ch ->
                        ZapContext.list = liveAll
                        ZapContext.key = null
                        onOpen(ch)
                    }
                }
            }
            data.movies.forEach { (g, l) ->
                item(key = "mh$g") { RowTitle(AdultsLogic.vodLabel(g), null, null, raw = true, onAll = null) }
                item(key = "m$g") {
                    val req = if (data.live.isEmpty() && g == firstMovie) ContentFocus.req else null
                    CardGridRows(l, if (General.cardArt == 1) CARD_LAND else CARD_POSTER, req, onOpen)
                }
            }
            data.series.forEach { (g, l) ->
                item(key = "sh$g") { RowTitle(AdultsLogic.vodLabel(g), null, null, raw = true, onAll = null) }
                item(key = "s$g") {
                    val req = if (data.live.isEmpty() && data.movies.isEmpty() && g == firstSeries) ContentFocus.req else null
                    CardGridRows(l, if (General.cardArt == 1) CARD_LAND else CARD_POSTER, req, onOpen)
                }
            }
            item { Spacer(Modifier.height(dpx(40))) }
        }
    }
}

package com.ipvio.stream

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ipvio.stream.locals.LocalMatcher
import com.ipvio.stream.locals.LocalNet
import com.ipvio.stream.locals.LocalsFeature
import com.ipvio.stream.locals.LocalsStore
import com.ipvio.stream.locals.DmaCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the News tab shows, worked out off the main thread. */
internal class NewsData(
    val cont: List<Item>, val fams: List<NewsLogic.FamilyCard>, val other: List<NewsLogic.Found>,
    val local: List<Pair<LocalNet, Item>>, val city: String?, val affinity: Map<String, Int>
) {
    val all: List<NewsLogic.Found> get() = fams.flatMap { it.channels } + other
    fun isEmpty() = cont.isEmpty() && fams.isEmpty() && other.isEmpty() && local.isEmpty()
}

internal object NewsData0 {
    /** Last result per channel list (opening the tab again shows it at once). */
    @Volatile var last: Pair<Int, NewsData>? = null

    fun build(ctx: android.content.Context, live: List<Item>, lowMem: Boolean): NewsData {
        val sig = System.identityHashCode(live) * 31 + live.size + HiddenChannels.version * 7 + (History.ids.firstOrNull()?.hashCode() ?: 0) * 13
        last?.let { if (it.first == sig) return it.second }
        val vis = HiddenChannels.visible(live.filter { it.kind == Kind.LIVE })
        val dead: (Item) -> Boolean = { DeadLinks.isDead(it.url) }
        // Local stations of the saved Locals city (my market, else the first saved one)
        var city: String? = null
        val local = ArrayList<Pair<LocalNet, Item>>()
        runCatching {
            LocalsFeature.init(ctx)
            if (LocalsFeature.enabled) {
                LocalsStore.init(ctx)
                val code = LocalsStore.myMarket ?: LocalsStore.saved.firstOrNull()
                val m = DmaCatalog.get(ctx).market(code)
                if (m != null) {
                    city = m.name
                    val groups = LocalMatcher.group(m, vis, { it.title }, { it.group })
                    for (net in listOf(LocalNet.NBC, LocalNet.ABC, LocalNet.CBS, LocalNet.FOX)) {
                        groups.firstOrNull { it.net == net }?.channelIdx?.firstOrNull()?.let { local.add(net to vis[it]) }
                    }
                }
            }
        }
        val localNbc = local.firstOrNull { it.first == LocalNet.NBC }?.second
        val hist = History.ids.toList()
        val cand = NewsLogic.candidates(vis)
        val d = NewsData(
            NewsLogic.continueWatching(hist, vis, if (lowMem) 6 else 10),
            NewsLogic.families(cand, localNbc, lowMem, dead),
            NewsLogic.resolve(NewsLogic.OTHER, cand, lowMem, dead),
            local, city, NewsLogic.affinity(hist, vis)
        )
        last = sig to d
        return d
    }
}

private val NewsCard = Color(0xFF16171C)

/**
 * News tab (2.0.7): your news channels, network families (NBC, CNN, Fox; OK opens the family), other news channels,
 * top stories from the networks' RSS feeds, local news of the saved Locals city and an optional breaking ticker.
 * Nothing runs before the tab is opened; channel matching runs on a background thread, headlines on the IO pool
 * with timeouts and a 3-hour cache. The low memory tier gets fewer headlines and no moving ticker.
 */
@Composable
fun NewsScreen(live: List<Item>, onPlay: (Item, List<Item>) -> Unit) {
    SideEffect { ContentFocus.tab = MenuLogic.NEWS }
    val ctx = LocalContext.current
    val lowMem = remember { Mem.tier(ctx) == 0 }
    val data by produceState(NewsData0.last?.second, live, HiddenChannels.version) {
        value = withContext(Dispatchers.Default) { runCatching { NewsData0.build(ctx, live, lowMem) }.getOrNull() }
    }
    val d = data
    // Headlines: only now (tab open), off the main thread, each feed with its own timeouts, all within 15 s
    val stories by produceState(emptyList<NewsFeeds.Story>(), d?.fams?.size, d?.other?.size) {
        if (d == null) return@produceState
        NewsFeeds.cacheDir = ctx.cacheDir
        val have = d.all.map { it.member.net }.filter { it.isNotEmpty() }.toSet()
        val order = NewsFeeds.order(d.affinity, have, lowMem)
        val per = if (lowMem) 2 else 3
        val by = withContext(Dispatchers.IO) {
            withTimeoutOrNull(15_000) {
                coroutineScope { order.map { s -> async { s.net to runCatching { NewsFeeds.stories(s, per) }.getOrDefault(emptyList()) } }.awaitAll() }
            }?.toMap().orEmpty()
        }
        value = NewsFeeds.mix(by, order, if (lowMem) 5 else 10)
    }
    // The open family page and the card to focus survive the player (the home screen leaves composition while playing)
    var openFam by remember { mutableStateOf(NewsFocus.openFam) }
    fun setFam(k: String?) { openFam = k; NewsFocus.openFam = k }
    val reqs = remember { HashMap<String, FocusRequester>() }
    val listState = rememberLazyListState()
    val fam = d?.fams?.firstOrNull { it.family.key == openFam }
    if (fam != null) {
        BackHandler { NewsFocus.played = "f" + fam.family.key; setFam(null) }
        NewsFamilyPage(fam, { NewsFocus.played = "f" + fam.family.key; setFam(null) }) { i, ch -> NewsFocus.famRow = i; onPlay(ch, fam.channels.map { it.ch }) }
        return
    }
    // Back from a family page or from the player: focus returns to the card that was opened (else the first card)
    LaunchedEffect(d != null, openFam) {
        val k = NewsFocus.played ?: return@LaunchedEffect
        if (d == null) return@LaunchedEffect
        NewsFocus.played = null
        delay(150)
        val ok = reqs[k]?.let { r -> runCatching { r.requestFocus() }.isSuccess } ?: false
        if (!ok) runCatching { ContentFocus.req.requestFocus() }
    }
    fun play(key: String, ch: Item, list: List<Item>) { NewsFocus.played = key; onPlay(ch, list) }
    Column(Modifier.fillMaxSize().testTag("news-tab")) {
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = dpx(30))) {
            item(key = "head") {
                Row(Modifier.padding(start = DS.PageX, top = dpx(14), bottom = dpx(4)), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(dpx(14))) {
                    Text("Nachrichten", color = Color.White, fontSize = spx(34), fontWeight = FontWeight.ExtraBold)
                    val sub = Lang.tr("Für dich") + (d?.city?.let { " · $it" } ?: "")
                    Text(sub, raw = true, color = Tok.TextLow, fontSize = spx(16), modifier = Modifier.padding(bottom = dpx(6)))
                }
            }
            if (d == null) { item(key = "load") { Text("Wird geladen …", color = Muted, fontSize = spx(16), modifier = Modifier.padding(start = DS.PageX, top = dpx(20))) }; return@LazyColumn }
            if (d.isEmpty()) {
                item(key = "empty") { Text("In deiner Playlist wurden keine Nachrichtensender gefunden.", color = Muted, fontSize = spx(16), modifier = Modifier.padding(start = DS.PageX, top = dpx(20))) }
            }
            // One focus requester per card (two on one node break requestFocus); the very first card uses ContentFocus.req
            val firstKey = d.cont.firstOrNull()?.let { "c" + it.id } ?: d.fams.firstOrNull()?.let { "f" + it.family.key } ?: d.other.firstOrNull()?.let { "o" + it.ch.id }
            fun req(key: String): FocusRequester = if (key == firstKey) ContentFocus.req.also { reqs[key] = it } else reqs.getOrPut(key) { FocusRequester() }
            if (d.cont.isNotEmpty()) {
                item(key = "cont") {
                    NewsSection("Weiterschauen", "Deine Nachrichtensender")
                    LazyRow(contentPadding = PaddingValues(horizontal = DS.PageX), horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
                        items(d.cont, key = { "c" + it.id }) { c -> NewsChannelCard(c, null, dpx(250), Modifier.trackFocus(req("c" + c.id))) { play("c" + c.id, c, d.cont) } }
                    }
                }
            }
            if (d.fams.isNotEmpty()) {
                item(key = "fams") {
                    NewsSection("Sender-Familien", "Wähle eine Karte, um alle Sender der Gruppe zu sehen")
                    LazyRow(contentPadding = PaddingValues(horizontal = DS.PageX), horizontalArrangement = Arrangement.spacedBy(dpx(14))) {
                        items(d.fams, key = { "f" + it.family.key }) { f ->
                            NewsFamilyCard(f, Modifier.trackFocus(req("f" + f.family.key))) { NewsFocus.famRow = 0; setFam(f.family.key) }
                        }
                    }
                }
            }
            if (d.other.isNotEmpty()) {
                item(key = "other") {
                    NewsSection("Weitere Nachrichten", "Weitere Nachrichtensender")
                    LazyRow(contentPadding = PaddingValues(horizontal = DS.PageX), horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
                        items(d.other, key = { "o" + it.ch.id }) { o -> NewsChannelCard(o.ch, o.member.label, dpx(200), Modifier.trackFocus(req("o" + o.ch.id))) { play("o" + o.ch.id, o.ch, d.other.map { it.ch }) } }
                    }
                }
            }
            if (stories.isNotEmpty()) {
                item(key = "top") {
                    NewsSection("Top-Meldungen", "Sortiert nach den Sendern, die du am meisten schaust")
                    val nowSec = System.currentTimeMillis() / 1000
                    LazyRow(contentPadding = PaddingValues(horizontal = DS.PageX), horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
                        items(stories, key = { "s" + it.net + it.title.hashCode() }) { s ->
                            val target = NewsLogic.channelFor(s.net, d.all)
                            val k = "s" + s.net + s.title.hashCode()
                            NewsStoryCard(s, target?.member?.label, NewsFeeds.ago(s.pubSec, nowSec), Modifier.trackFocus(req(k))) { target?.let { play(k, it.ch, d.all.map { f -> f.ch }) } }
                        }
                    }
                }
            }
            if (d.local.isNotEmpty()) {
                item(key = "local") {
                    NewsSection("Lokale Nachrichten", Lang.tr("Aus deiner gespeicherten Stadt") + (d.city?.let { " · $it" } ?: ""), rawSub = true)
                    LazyRow(contentPadding = PaddingValues(horizontal = DS.PageX), horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
                        items(d.local, key = { "l" + it.second.id }) { (net, ch) -> NewsChannelCard(ch, null, dpx(250), Modifier.trackFocus(req("l" + ch.id)), badge = net.label) { play("l" + ch.id, ch, d.local.map { it.second }) } }
                    }
                }
            }
        }
        if (General.newsTicker && stories.isNotEmpty()) NewsTicker(NewsFeeds.ticker(stories, System.currentTimeMillis() / 1000), lowMem)
    }
}

/** Where focus goes back to on the News tab (kept in memory across the player). */
internal object NewsFocus {
    var played: String? = null
    var openFam: String? = null
    var famRow = 0
}

@Composable
private fun NewsSection(title: String, sub: String, rawSub: Boolean = false) {
    Row(Modifier.padding(start = DS.PageX, top = dpx(18), bottom = dpx(8)), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(10))) {
        Text(Lang.tr(title).uppercase(), raw = true, color = Tok.TextMid, fontSize = spx(14), fontWeight = FontWeight.Bold)
        Text(sub, raw = rawSub, color = Tok.TextLow, fontSize = spx(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChannelLogo(item: Item?, label: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(dpx(8))).background(Color(0xFF22242B)), contentAlignment = Alignment.Center) {
        if (item?.logo != null) AsyncImage(item.logo, label, Modifier.fillMaxSize().padding(dpx(4)), contentScale = ContentScale.Fit)
        else Text(label.filter { it.isLetterOrDigit() }.take(3).uppercase(), raw = true, color = Color.White, fontSize = spx(13), fontWeight = FontWeight.ExtraBold)
    }
}

/** Card frame shared by the News cards: white frame + slight lift when focused. */
@Composable
private fun newsCardMod(base: Modifier, f: Boolean, shape: RoundedCornerShape) =
    base.focusGlow(f, shape).clip(shape).background(if (f) Color(0xFF1E1F26) else NewsCard)
        .border(if (f) 2.dp else 1.dp, if (f) Accent1 else Tok.Line, shape)

private fun progressOf(e: EpgEntry?): Float =
    if (e == null) 0f else WhatsOnLogic.progress(e.start, e.end, System.currentTimeMillis() / 1000)

@Composable
private fun ProgressBar(frac: Float) {
    Box(Modifier.fillMaxWidth().height(dpx(3)).clip(RoundedCornerShape(50)).background(Color(0x26FFFFFF))) {
        Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Accent1))
    }
}

/** Channel card: logo, name, the show on now (TV guide, loaded only when the card is drawn) and its progress. */
@Composable
private fun NewsChannelCard(ch: Item, label: String?, w: androidx.compose.ui.unit.Dp, modifier: Modifier, badge: String? = null, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(dpx(10))
    val epg by produceState(emptyList<EpgEntry>(), ch.id) { value = runCatching { Epg.now(ch) }.getOrDefault(emptyList()) }
    val nowE = Epg.current(epg)
    Column(
        newsCardMod(modifier.width(w).height(dpx(96)), f, shape).onFocusChanged { f = it.isFocused }.clickable(onClick = onClick)
            .padding(horizontal = dpx(12), vertical = dpx(10)).testTag("news-ch"),
        verticalArrangement = Arrangement.spacedBy(dpx(6))
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(10))) {
            ChannelLogo(ch, badge ?: label ?: NewsLogic.split(ch.title).second.ifBlank { ch.title }, dpx(40))
            Column(Modifier.weight(1f)) {
                Text(label ?: ch.title, raw = true, color = Color.White, fontSize = spx(15), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (nowE != null) Text(nowE.title, raw = true, color = Tok.TextLow, fontSize = spx(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                else Text("Live", color = Tok.TextLow, fontSize = spx(13), maxLines = 1)
            }
        }
        ProgressBar(progressOf(nowE))
    }
}

/** Family card: logo, name, "N channels" and the channel names as chips. OK opens the family page. */
@Composable
private fun NewsFamilyCard(fc: NewsLogic.FamilyCard, modifier: Modifier, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(dpx(12))
    Row(
        newsCardMod(modifier.width(dpx(380)).height(dpx(118)), f, shape).onFocusChanged { f = it.isFocused }.clickable(onClick = onClick)
            .padding(dpx(14)).testTag("news-fam-" + fc.family.key),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(14))
    ) {
        ChannelLogo(fc.channels.firstOrNull()?.ch?.takeIf { it.logo != null }, fc.family.label, dpx(64))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(dpx(4))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fc.family.label, raw = true, color = Color.White, fontSize = spx(20), fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                if (f) Text("OK · alle Sender", color = Accent1, fontSize = spx(11), fontWeight = FontWeight.Bold)
            }
            Text("${fc.channels.size} Sender", color = Tok.TextLow, fontSize = spx(13))
            // MR TV 2 (2.0.9): at most 3 chips (each name once) plus "+N" – a 4th chip was cut off at the card edge (NBC)
            val labels = fc.channels.map { it.member.label }.distinct()
            val chips = NewsLogic.chipLabels(labels)
            Row(horizontalArrangement = Arrangement.spacedBy(dpx(6))) {
                chips.forEach { label ->
                    Text(label, raw = true, color = Tok.TextMid, fontSize = spx(11), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).padding(horizontal = dpx(8), vertical = dpx(3)))
                }
            }
        }
    }
}

/** Headline card: source, age, headline and what OK plays. */
@Composable
private fun NewsStoryCard(s: NewsFeeds.Story, watch: String?, ago: String, modifier: Modifier, onClick: () -> Unit) {
    var f by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(dpx(10))
    Column(
        newsCardMod(modifier.width(dpx(300)).height(dpx(138)), f, shape).onFocusChanged { f = it.isFocused }.clickable(onClick = onClick)
            .padding(dpx(12)).testTag("news-story"),
        verticalArrangement = Arrangement.spacedBy(dpx(6))
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.source, raw = true, color = Tok.TextMid, fontSize = spx(12), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(ago, color = Tok.TextLow, fontSize = spx(11))
        }
        Text(s.title, raw = true, color = Color.White, fontSize = spx(15), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (watch != null) Text(Lang.tr("OK · $watch live ansehen"), raw = true, color = Tok.TextLow, fontSize = spx(12), maxLines = 1)
    }
}

/** Breaking ticker (Settings › Live TV): the newest headlines scrolling; on the low memory tier one at a time, no animation. */
@Composable
private fun NewsTicker(list: List<NewsFeeds.Story>, lowMem: Boolean) {
    if (list.isEmpty()) return
    Row(Modifier.fillMaxWidth().background(Color(0xE6101116)).padding(horizontal = DS.PageX, vertical = dpx(8)).testTag("news-ticker"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(12))) {
        Text("EILMELDUNG", color = Color.White, fontSize = spx(12), fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.clip(RoundedCornerShape(dpx(4))).background(Color(0xFFD7263D)).padding(horizontal = dpx(8), vertical = dpx(3)))
        if (lowMem) {
            var i by remember { mutableStateOf(0) }
            LaunchedEffect(list) { while (true) { delay(8_000); i = (i + 1) % list.size } }
            val s = list[i % list.size]
            Text(s.source + ": " + s.title, raw = true, color = Color.White, fontSize = spx(14), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(list.joinToString("     •     ") { it.source + ": " + it.title }, raw = true, color = Color.White, fontSize = spx(14), maxLines = 1,
                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE, velocity = 40.dp))
        }
    }
}

/** Family page: the family's channels on the left (show on now + progress), details of the focused one on the right. */
@Composable
private fun NewsFamilyPage(fc: NewsLogic.FamilyCard, onBack: () -> Unit, onPlay: (Int, Item) -> Unit) {
    val start = NewsFocus.famRow.coerceIn(0, (fc.channels.size - 1).coerceAtLeast(0))
    var sel by remember { mutableStateOf(start) }
    val firstReq = remember { FocusRequester() }
    LaunchedEffect(fc.family.key) { delay(60); runCatching { firstReq.requestFocus() } }
    Column(Modifier.fillMaxSize().padding(horizontal = DS.PageX, vertical = dpx(16)).testTag("news-family")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(10))) {
            SmallPill("Nachrichten", icon = AIcon.Left) { onBack() }
            Text("/ " + fc.family.label, raw = true, color = Color.White, fontSize = spx(24), fontWeight = FontWeight.ExtraBold)
            Text("${fc.channels.size} Sender in dieser Familie", color = Tok.TextLow, fontSize = spx(14))
        }
        Spacer(Modifier.height(dpx(14)))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(dpx(26))) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(dpx(8))) {
                itemsIndexed(fc.channels, key = { _, c -> c.ch.id }) { i, c ->
                    var f by remember { mutableStateOf(false) }
                    val shape = RoundedCornerShape(dpx(10))
                    val epg by produceState(emptyList<EpgEntry>(), c.ch.id) { value = runCatching { Epg.now(c.ch) }.getOrDefault(emptyList()) }
                    val nowE = Epg.current(epg)
                    Row(
                        newsCardMod((if (i == start) Modifier.focusRequester(firstReq) else Modifier).fillMaxWidth(), f, shape)
                            .onFocusChanged { f = it.isFocused; if (it.isFocused) sel = i }.clickable { onPlay(i, c.ch) }
                            .padding(dpx(12)).testTag("news-fam-row"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(12))
                    ) {
                        ChannelLogo(c.ch, c.member.label, dpx(40))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(dpx(4))) {
                            Text(c.member.label, raw = true, color = Color.White, fontSize = spx(16), fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(nowE?.title ?: Lang.tr("Live"), raw = true, color = Tok.TextLow, fontSize = spx(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            ProgressBar(progressOf(nowE))
                        }
                    }
                }
            }
            val c = fc.channels.getOrNull(sel) ?: fc.channels.first()
            val epg by produceState(emptyList<EpgEntry>(), c.ch.id) { value = runCatching { Epg.now(c.ch) }.getOrDefault(emptyList()) }
            val nowE = Epg.current(epg)
            val next = nowE?.let { n -> epg.firstOrNull { it.start >= n.end } }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(dpx(8))) {
                ChannelLogo(c.ch, c.member.label, dpx(72))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dpx(8))) {
                    Text("LIVE", color = Color.White, fontSize = spx(11), fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.clip(RoundedCornerShape(dpx(4))).background(Color(0xFFD7263D)).padding(horizontal = dpx(6), vertical = dpx(2)))
                    Text(c.member.label, raw = true, color = Tok.TextMid, fontSize = spx(14), fontWeight = FontWeight.Bold)
                }
                Text(nowE?.title ?: c.ch.title, raw = true, color = Color.White, fontSize = spx(28), fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (nowE != null) {
                    Text(hhmm(nowE.start) + " – " + hhmm(nowE.end), raw = true, color = Tok.TextLow, fontSize = spx(14))
                    Box(Modifier.width(dpx(260))) { ProgressBar(progressOf(nowE)) }
                }
                if (next != null) Text(Lang.tr("Als Nächstes") + ": " + next.title + " · " + hhmm(next.start), raw = true, color = Tok.TextMid, fontSize = spx(14), maxLines = 2)
                Spacer(Modifier.weight(1f))
                Text("OK zum Ansehen · Zurück führt zu den Nachrichten", color = Tok.TextLow, fontSize = spx(12))
            }
        }
    }
}

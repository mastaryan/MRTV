package com.ipvio.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * MR TV 2 (2.0.7), phase 2 item 5: Up next card, What's on now, game start notes, Back twice = last channel.
 * The decisions are plain functions (tested in UpNext207Test); the composables only draw them.
 */

/** "Up next" countdown card for series episodes (last 30 s of an episode). Can be switched off in Settings > Player. */
object UpNextLogic {
    /** The card shows in the last [WINDOW_MS] of an episode (same window as the 2.0.6 "Next episode" pill). */
    const val WINDOW_MS = 30_000L

    /** Seconds shown in the countdown (rounded up; 0 at the very end). */
    fun seconds(remainMs: Long): Int = ((remainMs.coerceAtLeast(0L) + 999) / 1000).toInt()

    /** Share of the countdown already elapsed, 0..1 (drives the bar on the card). */
    fun elapsed(remainMs: Long): Float = (1f - remainMs.coerceIn(0L, WINDOW_MS).toFloat() / WINDOW_MS).coerceIn(0f, 1f)

    /** First line of the card: with automatic continuation a countdown, otherwise just "Up next". */
    fun headline(remainMs: Long, auto: Boolean): String =
        if (auto) Lang.tr("Als Nächstes") + " · " + seconds(remainMs) + " s" else Lang.tr("Als Nächstes")

    /** Episode line: "S2 E5 · Title" (the title only when it adds something beyond the episode number). */
    fun episodeLine(e: Episode): String {
        val se = "S" + e.season + " E" + e.num
        val t = e.title.trim()
        val plain = t.isEmpty() || Regex("""^(s\d+\s*e\d+|episode\s*\d+|folge\s*\d+|e?\d+)$""", RegexOption.IGNORE_CASE).matches(t)
        return if (plain) se else "$se · $t"
    }

    /** Card or the small 2.0.6 pill: the card unless switched off. */
    fun useCard(enabled: Boolean): Boolean = enabled
}

/** Back twice while watching live TV = last channel. A single Back still leaves the player (after a short wait). */
object BackTwice {
    /** Second Back within this time = last channel. */
    const val WINDOW_MS = 450L
    /** Two back events from DIFFERENT sources (key + system) closer than this are one press. */
    const val DUP_MS = 350L

    /**
     * Only for live TV (not catch-up), not in Boomer mode (accidental double presses there would switch the channel),
     * and only if the last channel is still in the current channel list and is not the one playing.
     */
    fun active(live: Boolean, archive: Boolean, boomer: Boolean, lastId: String?, curId: String?, listIds: Collection<String>): Boolean =
        live && !archive && !boomer && lastId != null && lastId != curId && lastId in listIds

    /**
     * Is this back event to be ignored? Within [DUP_MS] of the last one: always when it comes from the other source
     * (key + system report the same press), and from the same source unless a Back-twice is waiting – so outside
     * Back twice a fast double press behaves exactly as in 2.0.6 (the second one is ignored).
     */
    fun duplicate(now: Long, lastAt: Long, src: Int, lastSrc: Int, pending: Boolean): Boolean =
        now - lastAt < DUP_MS && (src != lastSrc || !pending)
}

/** Home row "What's on now": your favorite channels with the show running now and its progress. */
object WhatsOnLogic {
    const val MAX = 40

    /** The favorite live channels (in favorite order, hidden channels left out), at most [MAX]. */
    fun channels(favLive: List<Item>): List<Item> = HiddenChannels.visible(favLive.filter { it.kind == Kind.LIVE }).distinctBy { it.id }.take(MAX)

    /** "Live TV" row next to it: without the favorites when the What's on now row already shows them. */
    fun liveRow(favLive: List<Item>, hist: List<Item>, live: List<Item>, whatsOnShown: Boolean): List<Item> {
        val favs = channels(favLive)
        if (whatsOnShown && favs.isNotEmpty()) {
            val ids = favs.map { it.id }.toHashSet()
            return hist.filter { it.kind == Kind.LIVE && it.id !in ids }.distinctBy { it.id }
        }
        return (favLive + hist.filter { it.kind == Kind.LIVE }).distinctBy { it.id }.ifEmpty { live.take(20) }
    }

    /** Progress of a show 0..1. */
    fun progress(start: Long, end: Long, nowSec: Long): Float =
        if (end <= start) 0f else ((nowSec - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    /** Minutes left (rounded up). */
    fun minutesLeft(end: Long, nowSec: Long): Int = (((end - nowSec).coerceAtLeast(0L) + 59) / 60).toInt()
}

/**
 * Game start note for your starred games (games of your favorite teams and the games picked for the score overlay):
 * at kickoff a note in the corner with "Watch". Uses the switch "Sports notifications".
 */
object GameStartLogic {
    /** Late start: the app was opened (or the game first seen) at most this long after kickoff. */
    const val LATE_SEC = 600L
    /** The note closes by itself after this time. */
    const val SHOW_MS = 60_000L

    /** Does this game just start? [prevState] null = first time seen in this app session. */
    fun starts(prevState: Int?, state: Int, start: Long, nowSec: Long): Boolean = when {
        state != 1 -> false
        prevState == 0 -> true
        prevState == null -> nowSec - start in 0..LATE_SEC
        else -> false
    }

    /** No note when one of the game's channels is already playing. */
    fun alreadyWatching(playingId: String?, channelIds: List<String>): Boolean = playingId != null && playingId in channelIds
}

/** Up next card (bottom right in the player). OK = play now, Back = hide. */
@Composable
internal fun UpNextCard(next: Episode, remain: () -> Long, auto: Boolean, showOk: Boolean, onClick: () -> Unit) {
    val r = remain()
    var f by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.widthIn(min = 300.dp, max = 420.dp).clip(shape).background(Color(0xE6101218))
            .border(if (f) 3.dp else 1.dp, if (f) Accent1 else Color(0x59FFFFFF), shape)
            .onFocusChanged { f = it.isFocused }
            .clickable(onClick = onClick)
            .testTag("upnext-card")
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(raw = true, text = UpNextLogic.headline(r, auto), color = Accent2, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("upnext-head"))
        Text(raw = true, text = UpNextLogic.episodeLine(next), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (auto) Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))) {
            Box(Modifier.fillMaxWidth(UpNextLogic.elapsed(r)).fillMaxHeight().background(Accent1))
        }
        if (showOk) Text("OK = Jetzt ansehen · Zurück = Ausblenden", color = Color(0xFFB8BDCC), fontSize = 13.sp)
    }
}

/**
 * Game start note (top right). Watch is focused; Back, Close or "Don't show for this game" hide it and (2.0.8) mute the
 * game's further pop-ups: [onClose] gets byUser = true. It closes by itself after a minute (byUser = false, no mute).
 */
@Composable
internal fun GameStartCard(g: SportData.Game, canWatch: Boolean, modifier: Modifier, onClose: (byUser: Boolean) -> Unit, onWatch: () -> Unit) {
    val fr = remember { FocusRequester() }
    androidx.activity.compose.BackHandler { onClose(true) }
    LaunchedEffect(g.key) {
        kotlinx.coroutines.delay(150)
        runCatching { fr.requestFocus() }
        kotlinx.coroutines.delay(GameStartLogic.SHOW_MS)
        onClose(false)
    }
    val shape = RoundedCornerShape(DS.RadiusL)
    Row(
        modifier.widthIn(max = 640.dp).clip(shape).background(Tok.GlassStrong).border(1.dp, Accent2, shape).padding(horizontal = 18.dp, vertical = 12.dp).testTag("game-start"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        AppIcon(AIcon.Live, Accent2, size = 26.dp)
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Dein Spiel beginnt", color = Accent2, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(raw = true, text = g.home.short + " – " + g.away.short, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (canWatch) g.league else "Kein passender Sender gefunden", raw = canWatch, color = Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (canWatch) PillButton("Ansehen", Modifier.focusRequester(fr).testTag("game-watch"), light = true) { onWatch() }
        PillButton("Schließen", if (canWatch) Modifier.testTag("game-close") else Modifier.focusRequester(fr).testTag("game-close")) { onClose(true) }
        PillButton("Für dieses Spiel nicht zeigen", Modifier.testTag("game-mute")) { onClose(true) }
    }
}

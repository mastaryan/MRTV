package com.ipvio.stream

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Layouts of the multi view: slots are laid out as fractions of the screen. */
object MultiViewLogic {
    const val GRID = 0   // two tiles of equal size side by side
    const val BIG = 1    // one large tile on the left, a smaller one on the right
    const val QUAD = 2   // MR TV 2 (2.0.7): four tiles, 2 × 2 (only on boxes that can decode four videos, see MultiViewCaps)
    val LAYOUT_NAMES = listOf("Zwei gleich groß", "Einer groß, einer klein", "Vier (2 × 2)")

    /** Tiles of the two-screen layouts (more streams overload most boxes and many providers allow few connections). */
    const val SLOTS = 2
    /** Tiles of the 2 × 2 layout. */
    const val QUAD_SLOTS = 4

    fun slotsOf(layout: Int): Int = if (layout == QUAD) QUAD_SLOTS else SLOTS

    /** Layouts this device offers: GRID and BIG always, 2 × 2 only when [quadOk]. */
    fun layouts(quadOk: Boolean): List<Int> = if (quadOk) listOf(GRID, BIG, QUAD) else listOf(GRID, BIG)

    /** Next layout for the layout button (wraps around). */
    fun next(layout: Int, quadOk: Boolean): Int {
        val l = layouts(quadOk)
        val i = l.indexOf(layout)
        return l[(if (i < 0) 0 else i + 1) % l.size]
    }

    /** Start channels: the first [n] distinct live channels from favorites, then history, then the list. */
    fun startChannels(live: List<Item>, favs: List<String>, hist: List<String>, n: Int = SLOTS): List<Item> {
        val byId = live.associateBy { it.id }
        val out = LinkedHashMap<String, Item>()
        for (id in favs + hist) { if (out.size >= n) break; byId[id]?.let { out.putIfAbsent(it.id, it) } }
        for (i in live) { if (out.size >= n) break; out.putIfAbsent(i.id, i) }
        return out.values.take(n)
    }

    /** Fills [slots] up to [n] tiles with further start channels that are not shown yet. */
    fun fill(slots: List<Item>, n: Int, live: List<Item>, favs: List<String>, hist: List<String>): List<Item> {
        if (slots.size >= n) return slots
        val have = slots.map { it.id }.toHashSet()
        val more = startChannels(live.filter { it.id !in have }, favs.filter { it !in have }, hist.filter { it !in have }, n - slots.size)
        return slots + more
    }

    /**
     * Picture limit of a tile (width, height, bitrate): in 2 × 2 every tile is small and gets the lowest quality;
     * in the two-screen layouts the tile with sound gets a bit more, as in 2.0.6.
     */
    fun tileQuality(quad: Boolean, audioOn: Boolean): Triple<Int, Int, Int> = when {
        quad -> Triple(640, 360, 1_000_000)
        audioOn -> Triple(960, 540, 3_500_000)
        else -> Triple(640, 360, 1_200_000)
    }

    /** HTTP answers that mean "your login allows no more connections at the same time". */
    fun isConnectionLimit(status: Int): Boolean = status == 401 || status == 403 || status == 429 || status == 458 || status == 509

    /** 2.0.7 watchdog for a live tile / second picture: how long a frozen picture is tolerated before the stream is reopened. */
    const val STUCK_MS = 12_000L
    const val WATCH_MS = 3_000L

    /**
     * Is the live picture stuck? Ended (the provider closed the stream), or no progress for [STUCK_MS] although it should
     * play (buffering forever, or a jump in the stream's clock that freezes the picture). [sinceMs] = time without progress.
     */
    fun stuck(ended: Boolean, failed: Boolean, playWhenReady: Boolean, sinceMs: Long): Boolean =
        !failed && (ended || (playWhenReady && sinceMs >= STUCK_MS))
}

/**
 * MR TV 2 (2.0.7): may this box show 2 × 2? Only with the mid or high memory tier ([Mem.tier] ≥ 1) AND a video decoder
 * that MediaCodec reports for at least four instances at once. Known weak boxes are always limited to two screens,
 * whatever they report.
 */
object MultiViewCaps {
    const val MIN_DECODERS = 4

    /** Build.MODEL values (lower case) of boxes that report enough decoders but cannot really play four streams. */
    val WEAK_MODELS = setOf(
        "aftss", "aftsss", "aftt", "aftm", "aftb", "aftmm", "aftn", "aftbamr311", "afteamr311",   // Fire TV Stick Lite / 2nd–3rd gen / 4K (1st gen) / Fire TV basic
        "chromecast hd", "mibox4", "mitv-aesp0", "mi tv stick"                         // Chromecast HD, Mi Box S, Mi TV Stick
    )

    fun isWeakModel(model: String): Boolean = model.trim().lowercase() in WEAK_MODELS

    fun quadAllowed(memTier: Int, maxDecoders: Int, model: String): Boolean =
        memTier >= 1 && maxDecoders >= MIN_DECODERS && !isWeakModel(model)

    @Volatile private var decoders = -1

    /** Most H.264 decoder instances one hardware decoder supports (0 = unknown). Read once. */
    fun maxVideoDecoders(): Int {
        if (decoders >= 0) return decoders
        decoders = runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc", true) } }
                .filter { ci ->
                    if (android.os.Build.VERSION.SDK_INT >= 29) ci.isHardwareAccelerated
                    else !ci.name.startsWith("OMX.google.", true) && !ci.name.startsWith("c2.android.", true)
                }
                .maxOfOrNull { ci -> ci.getCapabilitiesForType(ci.supportedTypes.first { it.equals("video/avc", true) }).maxSupportedInstances } ?: 0
        }.getOrDefault(0)
        return decoders
    }

    fun quadAllowed(ctx: android.content.Context): Boolean = quadAllowed(Mem.tier(ctx), maxVideoDecoders(), android.os.Build.MODEL ?: "")
}

/**
 * Multi view: two live streams at once – 2.0.7: or four (2 × 2) on boxes that can do it ([MultiViewCaps]). Only one
 * tile has sound (highlighted border). OK on a tile = sound to this tile, long OK = choose another channel for this tile.
 * Many providers allow only one connection per account; a tile that is refused says so.
 * Opened as a full-screen dialog from the Live TV list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MultiViewScreen(live: List<Item>, quadOk: Boolean = MultiViewCaps.quadAllowed(androidx.compose.ui.platform.LocalContext.current), onClose: () -> Unit) {
    val slots = remember { mutableStateListOf<Item>().also { it.addAll(MultiViewLogic.startChannels(live, Library.favs.toList(), History.ids.toList())) } }
    var layout by remember { mutableIntStateOf(MultiViewLogic.GRID) }
    var audio by remember { mutableIntStateOf(0) }
    var picking by remember { mutableIntStateOf(-1) }
    fun setLayout(l: Int) {
        layout = l
        val n = MultiViewLogic.slotsOf(l)
        val filled = MultiViewLogic.fill(slots.toList(), n, live, Library.favs.toList(), History.ids.toList())
        if (filled.size > slots.size) slots.addAll(filled.drop(slots.size))
        if (audio >= n) audio = 0
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Mehrfachansicht", color = Color.White, fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                SmallPill(MultiViewLogic.LAYOUT_NAMES[layout], Modifier.testTag("mv-layout"), icon = AIcon.Grid) { setLayout(MultiViewLogic.next(layout, quadOk)) }
                SmallPill("Schließen", icon = AIcon.Close) { onClose() }
                Text("OK = Ton hierher, OK lange = Sender wechseln", color = Color(0xFFA0A6B8), fontSize = 14.sp)
            }
            @Composable
            fun tile(i: Int, m: Modifier) {
                val item = slots.getOrNull(i)
                var f by remember { mutableStateOf(false) }
                Box(
                    m.onFocusChanged { f = it.isFocused }
                        .border(if (f) 4.dp else 0.dp, if (f) Color.White else Color.Transparent, RoundedCornerShape(10.dp))
                        .combinedClickable(onClick = { audio = i }, onLongClick = { picking = i })
                        .testTag("mv-tile")
                ) {
                    if (item != null) androidx.compose.runtime.key(item.id) {
                        SecondStream(item, split = false, audioOn = audio == i, modifier = Modifier.fillMaxSize(), small = true, quad = layout == MultiViewLogic.QUAD)
                    }
                }
            }
            if (layout == MultiViewLogic.QUAD) {
                // 2 × 2: four equal tiles; the tiles keep their channels when switching back to two screens
                for (r in 0 until 2) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tile(r * 2, Modifier.weight(1f).fillMaxSize())
                    tile(r * 2 + 1, Modifier.weight(1f).fillMaxSize())
                }
            } else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tile(0, Modifier.weight(if (layout == MultiViewLogic.GRID) 1f else 2f).fillMaxSize())
                tile(1, Modifier.weight(1f).fillMaxSize())
            }
        }
        if (picking >= 0) GuideSearchDialog(HiddenChannels.visible(live), onPick = { ch ->
            val p = picking
            if (p in 0 until slots.size) slots[p] = ch else if (p == slots.size) slots.add(ch)
            picking = -1
        }, onClose = { picking = -1 })
    }
}

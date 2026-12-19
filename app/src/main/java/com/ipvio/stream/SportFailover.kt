package com.ipvio.stream

/**
 * Automatic channel failover for playback started from a Sports game (Watch live or that game's
 * channel list). Pure logic, no Android: the player asks after a start error or an 8s hang, and
 * never pre-probes a stream. Mid-stream ends stay on the existing live reconnect path.
 */
object SportFailover {
    const val MAX_TRIES = 3
    const val START_TIMEOUT_MS = 14_000L   // cold-start ESPN+ feeds can need ~10 s for the first keyframe

    enum class Action { NONE, SWITCH, GIVE_UP }

    class Decision(val action: Action, val next: Item? = null, val notice: String? = null)

    class Session(
        val gameKey: String,
        val channels: List<Item>,
        val currentId: String,
        val triedIds: Set<String>,
        val armed: Boolean,
        val gotFrame: Boolean,
        val finished: Boolean
    )

    @Volatile private var session: Session? = null
    private val winners = HashMap<String, String>()

    fun resetForTest() { session = null; winners.clear() }

    fun session(): Session? = session
    fun winner(gameKey: String): String? = winners[gameKey]
    fun isWaiting(): Boolean { val s = session; return s != null && s.armed && !s.gotFrame && !s.finished }

    /** Mid-stream live reconnect must not run while a start is still waiting for its first frame. */
    fun suppressInitialReconnect(): Boolean = isWaiting()

    /**
     * Ranked list with the remembered winner first when no explicit start was chosen,
     * otherwise the chosen channel first, then the winner, then the rest in rank order.
     */
    fun order(ranked: List<Item>, gameKey: String, startId: String? = null): List<Item> {
        val uniq = ranked.distinctBy { it.id }
        val start = startId?.let { id -> uniq.firstOrNull { it.id == id } }
            ?: winners[gameKey]?.let { id -> uniq.firstOrNull { it.id == id } }
        val win = winners[gameKey]?.let { id -> uniq.firstOrNull { it.id == id } }
        val out = ArrayList<Item>(uniq.size)
        if (start != null) out.add(start)
        if (win != null && out.none { it.id == win.id }) out.add(win)
        for (ch in uniq) if (out.none { it.id == ch.id }) out.add(ch)
        return out
    }

    /** Arm a new sports start. [start] is tried first; later failures walk the ordered list. */
    fun begin(gameKey: String, ranked: List<Item>, start: Item) {
        var list = order(ranked, gameKey, start.id)
        if (list.none { it.id == start.id }) list = listOf(start) + list
        session = Session(gameKey, list, start.id, emptySet(), armed = true, gotFrame = false, finished = false)
    }

    /**
     * A new player start: keep the session only when it is this sports channel.
     * Live TV or another title drops the session (winners stay).
     */
    fun onPlaybackStart(itemId: String) {
        val s = session ?: return
        if (s.finished || s.currentId != itemId) session = null
    }

    fun onFirstFrame(itemId: String) {
        val s = session ?: return
        if (s.finished || s.currentId != itemId) return
        winners[s.gameKey] = itemId
        session = Session(s.gameKey, s.channels, s.currentId, s.triedIds, armed = false, gotFrame = true, finished = false)
    }

    /**
     * Initial start failed (player error or no first frame in time).
     * Returns SWITCH / GIVE_UP at most [MAX_TRIES] times, then stops. Never loops.
     */
    fun onStartFailed(): Decision {
        val s = session ?: return Decision(Action.NONE)
        if (!s.armed || s.gotFrame || s.finished) return Decision(Action.NONE)
        val failedId = s.currentId
        val failedTitle = s.channels.firstOrNull { it.id == failedId }?.title ?: failedId
        val tried = s.triedIds + failedId
        val next = s.channels.firstOrNull { it.id !in tried }
        if (next == null || tried.size >= MAX_TRIES) {
            session = Session(s.gameKey, s.channels, s.currentId, tried, armed = false, gotFrame = false, finished = true)
            return Decision(Action.GIVE_UP, notice = "Kein Sender hat gestartet. Bitte einen anderen wählen.")
        }
        session = Session(s.gameKey, s.channels, next.id, tried, armed = true, gotFrame = false, finished = false)
        return Decision(
            Action.SWITCH, next,
            notice = "$failedTitle hat nicht gestartet, wechsle zu ${next.title}."
        )
    }

    /** Manual channel pick, or the viewer left the start: stop the timer, no further auto-switch. */
    fun cancel() {
        val s = session ?: return
        session = Session(s.gameKey, s.channels, s.currentId, s.triedIds, armed = false, gotFrame = s.gotFrame, finished = true)
    }

    /** Player closed or navigated away. Winners stay until the game ends. */
    fun abandon() { session = null }

    fun forgetEnded(endedKeys: Collection<String>) {
        if (endedKeys.isEmpty()) return
        val drop = endedKeys.toHashSet()
        winners.keys.removeAll(drop)
        val s = session
        if (s != null && s.gameKey in drop) session = null
    }
}

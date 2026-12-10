package com.echorbit.railwayengineering.logic.rail;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;

/**
 * Every road selection this mod made, waiting for the ATC's run file to pick it up.
 *
 * <p><b>Why a queue rather than a log line.</b> The one fact that explains a train leaving its plan
 * is what was answered at the throat <i>on the tick the wheels crossed it</i>, and that fact was
 * missing for a whole session for a stupid reason: {@link Turnouts#tell} was throttled to one line
 * per second per throat, so the crossing - three or four answered questions in as many ticks - was
 * swallowed by the throttle, and the only lines in the file were the ones on either side of it. The
 * crossing is exactly the moment that has to be recorded, so the selection is recorded always and
 * the throttle stays on the console line, where it belongs.
 *
 * <p><b>Recorded on change, not on every call.</b> A bogey asks on every tick it is on an edge, so
 * a queue of raw calls would be a queue of the same answer twenty times a second; a thousand lines
 * later the crossing would be as hard to find as it was before. What is kept is the transition -
 * a different throat, a different way of answering, or a different road - which is the same rule
 * {@code AtcUnitBlockEntity} uses for its mode changes, and for the same reason: a record is read
 * by a person afterwards, and a person reads the changes.
 *
 * <p><b>Bounded, and drained by whoever owns the file.</b> The ATC is the writer: it takes the
 * lines once a tick and puts them in the run file, so the ordering in the file is the ordering in
 * the world. Nothing here is ever read by the control path - a selection is decided by {@link
 * Turnouts} and this only describes it, so a queue that fills up or a server with no ATC changes no
 * train's behaviour.
 */
public final class TurnTrace {

    /** Lines kept while nobody is draining them. Beyond this the oldest go: recent is what matters. */
    private static final int CAP = 96;

    private static final Deque<String> LINES = new ArrayDeque<>();

    /** The last description written for each throat and kind, so only a change is recorded. */
    private static final Map<String, String> LAST = new HashMap<>();

    private TurnTrace() {
    }

    /**
     * Note how a throat was just answered, keeping only a change.
     *
     * @param anchor the throat, as a block
     * @param kind   what sort of fact this is - {@code steer} for a selection, {@code attach} for a
     *               write; two kinds about one throat are kept apart, because a selection that is
     *               unchanged either side of a write is the thing being looked for, not a repeat
     * @param detail one line, already carrying the throat's position and the answer
     */
    public static synchronized void record(BlockPos anchor, String kind, String detail) {
        if (detail == null) {
            return;
        }
        if (anchor != null) {
            String last = LAST.put(anchor.asLong() + "|" + kind, detail);
            if (detail.equals(last)) {
                return;
            }
        }
        if (LINES.size() >= CAP) {
            LINES.pollFirst();
        }
        LINES.addLast(detail);
    }

    /** Take everything recorded since the last call, oldest first. */
    public static synchronized List<String> drain() {
        if (LINES.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(LINES);
        LINES.clear();
        return out;
    }

    /** Forget the de-duplication state, for a world that was reloaded under the same positions. */
    public static synchronized void reset() {
        LINES.clear();
        LAST.clear();
    }
}

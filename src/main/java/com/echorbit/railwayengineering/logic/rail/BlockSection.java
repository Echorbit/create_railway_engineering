package com.echorbit.railwayengineering.logic.rail;

/**
 * One block section: the stretch of railway between two places a train may not pass without
 * permission.
 *
 * <p><b>What bounds a section.</b> Two things, and only two: a place where the railway branches (a
 * junction node on Create's track graph), and a marker lying on the rails - a signal boundary, a
 * station, an observer, or this mod's own stop marker. Between two such places the rails run on
 * without a decision or a landmark, which is exactly what a block is: the smallest stretch that can
 * be given to one train and taken away from the others.
 *
 * <p><b>Why it is derived rather than placed.</b> A block instrument in the world would be another
 * thing to build, another thing to get wrong, and another thing to break when the track is relaid.
 * The railway already says where its junctions and its signals are; the partition is read off that.
 * The cost of the choice is that a line with no signals at all is one block from end to end, which
 * is also what a real line with no signals is.
 *
 * <p><b>Identity.</b> A section's {@code id} is its position in the current partition, so it means
 * nothing across a rebuild - which is why nothing long-lived is keyed by it. Occupancy and claims
 * are both measured against the world (bogeys, and a short lease), never against a remembered id.
 *
 * <p>Server side only: a section is built from a track graph, and a client has none.
 *
 * @param id     the section's number in this partition, from one
 * @param length along-track length in blocks, curves measured as curves
 * @param endA   net id of the node one end stops at
 * @param endB   net id of the node the other end stops at; equal to {@code endA} for a loop
 * @param edges  how many graph edges the section is made of
 */
public record BlockSection(int id, double length, int endA, int endB, int edges) {

    /**
     * How the section is written on a panel.
     *
     * <p>Not a claimed name like the yard's {@code 3G}: a yard names its roads, and a block is
     * numbered along the line. The prefix says which kind of thing the reader is looking at.
     */
    public String name() {
        return "S" + id;
    }

    /** Whether the section closes on itself: a loop line with no junction and no signal anywhere. */
    public boolean loop() {
        return endA == endB;
    }
}

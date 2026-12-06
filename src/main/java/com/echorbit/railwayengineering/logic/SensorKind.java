package com.echorbit.railwayengineering.logic;

/**
 * What a measuring section measures.
 *
 * <p>The two kinds share every piece of machinery — block, block entity, scan loop, placement
 * rules, models apart — and differ only in <b>which quantity is read</b>: a speed section passes
 * the bogey's linear speed on, a weighing section passes {@link TrainLoad}'s axle and car loads on.
 * The kinds are separate blocks rather than one block with a property because a measuring section
 * is a physical installation: you build a speed section or a weighing section, you do not flip one
 * into the other with a wrench.
 */
public enum SensorKind {
    /** Speed section: how fast the train passed, this train's peak, and the last passage. */
    SPEED,
    /** Weighing section: axle load, car mass and train mass of whatever is on it. */
    WEIGH
}

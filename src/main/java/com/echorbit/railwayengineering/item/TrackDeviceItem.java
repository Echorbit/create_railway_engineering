package com.echorbit.railwayengineering.item;

/**
 * Marker interface: when this kind of item is held, right-clicking Create track keeps the placement target on the
 * track block itself and lets the item replace the block directly, instead of following the vanilla "place on the
 * block adjacent to the clicked face" logic.
 *
 * <p>The block package needs to test for the held item but must not depend on a concrete item class, hence this
 * empty interface.
 */
public interface TrackDeviceItem {
}

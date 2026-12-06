package com.echorbit.railwayengineering.logic;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Locomotive numbers, allocated once and never reused while the save lives.
 *
 * <p><b>Why a save-level counter.</b> A locomotive number has to be unique across the whole save and
 * readable at a glance, so it cannot be derived from a position or a UUID hash without either
 * collisions or numbers nobody can say out loud. It also cannot live in the cab: two cabs on one
 * locomotive are the same cab (a double-ended engine has a desk at each end), and both ends must end
 * up with the same number without either of them being the authority.
 *
 * <p><b>Why this is reachable from a car at all.</b> A sub-level's blocks sit in a plot, but their
 * level is still the parent {@link ServerLevel}, so the save data is available. That is the one
 * piece of "global" state a cab can touch, and it is enough.
 *
 * <p>The counter only ever moves forward: a number is never handed out twice, even if the locomotive
 * that had it is scrapped. A reused number is worse than a gap, because every note, sign and signal
 * setting written against the old locomotive would silently point at the new one.
 */
public final class CabNumbers extends SavedData {

    private static final String DATA_NAME = "create_railway_engineering_cab_numbers";
    private static final String TAG_NEXT = "next";

    /** The number the next locomotive will receive; one-based. */
    private int next = 1;

    private CabNumbers() {
    }

    public static CabNumbers get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(CabNumbers::new, CabNumbers::load, null), DATA_NAME);
    }

    private static CabNumbers load(CompoundTag tag, HolderLookup.Provider registries) {
        CabNumbers data = new CabNumbers();
        data.next = Math.max(1, tag.getInt(TAG_NEXT));
        return data;
    }

    /**
     * The next locomotive number, in the form {@code L000001}.
     *
     * <p>Six digits because that is what a locomotive number looks like on a shed plate, and the
     * prefix because a number alone is ambiguous with a train number once both are printed on the
     * same panel.
     */
    public String allocate() {
        String id = String.format(java.util.Locale.ROOT, "L%06d", next);
        next++;
        setDirty();
        return id;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(TAG_NEXT, next);
        return tag;
    }
}

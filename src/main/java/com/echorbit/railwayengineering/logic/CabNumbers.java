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
    private static final String TAG_CLAIMS = "claims";

    /** The number is free, or already this car's. */
    public static final int CLAIM_NEW = 0;

    /** Another car holds the number. */
    public static final int CLAIM_TAKEN = 1;

    /** No owner was given, so nothing can be said about it. */
    public static final int CLAIM_UNKNOWN = 2;

    /** The number the next locomotive will receive; one-based. */
    private int next = 1;

    /**
     * Which car each number belongs to.
     *
     * <p><b>Why a number needs an owner at all.</b> The number lives in the cab, and a cab can be
     * duplicated - a blueprint carries the block entity's payload with it, number included - so two
     * cars can end up claiming one number and neither of them is wrong when asked. The counter alone
     * cannot tell them apart: it only ever hands numbers out, never takes them back. Recording the
     * owner turns "someone has this number" into a question with an answer.
     *
     * <p>The owner is the sub-level the cab sits in, because that is what a duplicated cab does not
     * share with its original: the copy is a new sub-level with a new id, and both ends of one
     * locomotive are in the same sub-level. A plain world block has no sub-level and therefore no
     * answer, which is why {@link #claim} refuses to judge one.
     */
    private final java.util.Map<String, java.util.UUID> claims = new java.util.HashMap<>();

    private CabNumbers() {
    }

    public static CabNumbers get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(CabNumbers::new, CabNumbers::load, null), DATA_NAME);
    }

    private static CabNumbers load(CompoundTag tag, HolderLookup.Provider registries) {
        CabNumbers data = new CabNumbers();
        data.next = Math.max(1, tag.getInt(TAG_NEXT));
        CompoundTag claims = tag.getCompound(TAG_CLAIMS);
        for (String number : claims.getAllKeys()) {
            try {
                data.claims.put(number, java.util.UUID.fromString(claims.getString(number)));
            } catch (IllegalArgumentException malformed) {
                // A claim that cannot be read is dropped rather than guessed at: the worst it can
                // cost is one car being renumbered, and a guess could cost two cars the same number.
            }
        }
        return data;
    }

    /**
     * Whether this car may keep a number, or is holding one that another car already has.
     *
     * <p>Never rewrites a number by itself; the caller decides. A number this car already holds is
     * answered {@link #CLAIM_NEW} so the ordinary case - a reloaded save - costs one map lookup.
     */
    public int claim(String number, java.util.UUID owner) {
        if (number == null || number.isEmpty() || owner == null) {
            return CLAIM_UNKNOWN;
        }
        java.util.UUID held = claims.get(number);
        if (held == null) {
            claims.put(number, owner);
            setDirty();
            return CLAIM_NEW;
        }
        return held.equals(owner) ? CLAIM_NEW : CLAIM_TAKEN;
    }

    /**
     * The next locomotive number, in the form {@code L000001}, claimed for one car.
     *
     * <p>Six digits because that is what a locomotive number looks like on a shed plate, and the
     * prefix because a number alone is ambiguous with a train number once both are printed on the
     * same panel.
     *
     * @return the number, or "" when the car has no identity to claim one with
     */
    public String allocate(java.util.UUID owner) {
        if (owner == null) {
            return "";
        }
        String id = String.format(java.util.Locale.ROOT, "L%06d", next);
        next++;
        claims.put(id, owner);
        setDirty();
        return id;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(TAG_NEXT, next);
        CompoundTag owners = new CompoundTag();
        claims.forEach((number, owner) -> owners.putString(number, owner.toString()));
        tag.put(TAG_CLAIMS, owners);
        return tag;
    }
}

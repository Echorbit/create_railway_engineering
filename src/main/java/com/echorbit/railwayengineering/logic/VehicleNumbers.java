package com.echorbit.railwayengineering.logic;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Vehicle-number registry for carriage plates: one identity per car, numbers issued once and
 * never reused.
 *
 * <p>The locomotive registry in {@link CabNumbers} covers desks. A trailer has no desk, so it needs
 * its own identity space; the numbering rule is deliberately the same one - a six-digit serial with
 * a prefix that says what the number belongs to, allocated from a save-level counter and never
 * handed out twice.
 *
 * <p><b>One car, one identity.</b> A real carriage carries several plates showing the same
 * running number, name and finish, so the registry keys the identity by the Sable sub-level the
 * plates sit in. The first plate on a car claims or allocates the serial and records the name and
 * {@link PlateStyle}; every further plate on that car adopts the same record, and editing from
 * any one of them updates the record the others read. The number still has a single owner: a
 * plate copied onto another car by a blueprint arrives with its original's number and finish, but
 * the copy is a new sub-level, so it cannot claim the original's record and is issued a fresh
 * serial for the whole copied car.
 *
 * <p>A plate placed on ordinary world blocks has no sub-level, so it still receives a unique
 * number from the counter but cannot participate in sharing or duplicate detection until it is
 * carried by a car; when the sub-level appears, the plates on it adopt one record.
 */
public final class VehicleNumbers extends SavedData {

    private static final String DATA_NAME = "create_railway_engineering_vehicle_numbers";
    private static final String TAG_NEXT = "next";
    private static final String TAG_CLAIMS = "claims";
    private static final String TAG_VEHICLES = "vehicles";
    private static final String TAG_NUMBER = "number";
    private static final String TAG_NAME = "name";
    private static final String TAG_TEXT_COLOR = "textColor";
    private static final String TAG_PLATE_COLOR = "plateColor";
    private static final String TAG_BORDER_COLOR = "borderColor";
    private static final String TAG_SIZE = "textSize";
    private static final String TAG_BOLD = "bold";
    private static final String TAG_ITALIC = "italic";

    /** The number is free, or already this vehicle's. */
    public static final int CLAIM_NEW = 0;

    /** Another vehicle holds the number. */
    public static final int CLAIM_TAKEN = 1;

    /** No owner was given, so nothing can be said about it. */
    public static final int CLAIM_UNKNOWN = 2;

    /** One car's shared identity: the save-unique serial, name and finish. */
    public record Identity(String number, String name, PlateStyle style) {
    }

    /** The number the next vehicle will receive; one-based. */
    private int next = 1;

    /** Which sub-level each number belongs to. */
    private final Map<String, UUID> claims = new HashMap<>();

    /** The shared identity of each sub-level that carries at least one plate. */
    private final Map<UUID, Identity> vehicles = new HashMap<>();

    private VehicleNumbers() {
    }

    public static VehicleNumbers get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(VehicleNumbers::new, VehicleNumbers::load, null), DATA_NAME);
    }

    private static VehicleNumbers load(CompoundTag tag, HolderLookup.Provider registries) {
        VehicleNumbers data = new VehicleNumbers();
        data.next = Math.max(1, tag.getInt(TAG_NEXT));
        CompoundTag claims = tag.getCompound(TAG_CLAIMS);
        for (String number : claims.getAllKeys()) {
            try {
                data.claims.put(number, UUID.fromString(claims.getString(number)));
            } catch (IllegalArgumentException malformed) {
                // Dropped rather than guessed, as in CabNumbers: a lost claim costs at most one
                // renumbering, a guessed owner could cost two vehicles their identity.
            }
        }
        CompoundTag vehicles = tag.getCompound(TAG_VEHICLES);
        for (String ownerKey : vehicles.getAllKeys()) {
            try {
                UUID owner = UUID.fromString(ownerKey);
                CompoundTag entry = vehicles.getCompound(ownerKey);
                String number = entry.getString(TAG_NUMBER);
                if (number.isEmpty()) {
                    continue;
                }
                PlateStyle style = new PlateStyle(
                        entry.contains(TAG_TEXT_COLOR)
                                ? entry.getInt(TAG_TEXT_COLOR) : PlateStyle.DEFAULT_TEXT_COLOR,
                        entry.contains(TAG_PLATE_COLOR)
                                ? entry.getInt(TAG_PLATE_COLOR) : PlateStyle.DEFAULT_PLATE_COLOR,
                        entry.contains(TAG_BORDER_COLOR)
                                ? entry.getInt(TAG_BORDER_COLOR) : PlateStyle.DEFAULT_BORDER_COLOR,
                        entry.contains(TAG_SIZE)
                                ? entry.getInt(TAG_SIZE) : PlateStyle.SIZE_DEFAULT,
                        entry.getBoolean(TAG_BOLD),
                        entry.getBoolean(TAG_ITALIC)).sanitized();
                data.vehicles.put(owner, new Identity(number, entry.getString(TAG_NAME), style));
            } catch (IllegalArgumentException malformed) {
                // Same policy as claims: an unreadable entry is dropped, never guessed.
            }
        }
        return data;
    }

    /**
     * Whether this sub-level may keep the number, or is holding one another sub-level already has.
     */
    public int claim(String number, UUID owner) {
        if (number == null || number.isEmpty() || owner == null) {
            return CLAIM_UNKNOWN;
        }
        UUID held = claims.get(number);
        if (held == null) {
            claims.put(number, owner);
            setDirty();
            return CLAIM_NEW;
        }
        return held.equals(owner) ? CLAIM_NEW : CLAIM_TAKEN;
    }

    /**
     * The next vehicle number, in the form {@code C000001}.
     *
     * <p>A null owner still receives a unique serial, because the plate should show a number as
     * soon as it is placed. The claim is entered only when an owner exists, so a world-placed plate
     * that is later assembled onto a car can still claim its number when the sub-level appears.
     */
    public String allocate(UUID owner) {
        String id = String.format(Locale.ROOT, "C%06d", next);
        next++;
        if (owner != null) {
            claims.put(id, owner);
        }
        setDirty();
        return id;
    }

    /** The shared identity of this car, or null when no plate has registered on it yet. */
    public Identity identity(UUID owner) {
        return owner == null ? null : vehicles.get(owner);
    }

    /**
     * Register or return the one identity shared by every plate on this car.
     *
     * <p>The first caller on a car keeps {@code preferredNumber} when it is free or already
     * claimed by this same sub-level (a plate that was placed on the car before this identity
     * existed); a blueprint copy finds the number held by the original sub-level and is issued a
     * fresh one for the whole copied car. Later callers on the same car ignore their stale local
     * copy and return the registered record, so two plates can never race into two different
     * serials or finishes.
     *
     * @param preferredNumber this plate's stored serial, possibly empty or stale
     * @param preferredName   this plate's stored name, used only when creating the record
     * @param preferredStyle  this plate's stored finish, used only when creating the record
     * @return the car's registered identity
     */
    public Identity register(UUID owner, String preferredNumber, String preferredName,
                             PlateStyle preferredStyle) {
        if (owner == null) {
            throw new IllegalArgumentException("a carriage identity needs an owner");
        }
        Identity existing = vehicles.get(owner);
        if (existing != null) {
            return existing;
        }
        String number = null;
        if (preferredNumber != null && !preferredNumber.isEmpty()) {
            UUID holder = claims.get(preferredNumber);
            if (holder == null || holder.equals(owner)) {
                number = preferredNumber;
                claims.put(number, owner);
            }
        }
        if (number == null) {
            number = allocate(owner);
        }
        String name = preferredName == null ? "" : preferredName;
        PlateStyle style = (preferredStyle == null ? PlateStyle.DEFAULT : preferredStyle)
                .sanitized();
        Identity made = new Identity(number, name, style);
        vehicles.put(owner, made);
        setDirty();
        return made;
    }

    /**
     * Change the car's shared name and finish; every plate on that sub-level adopts it on its next
     * sync. The serial is immutable here.
     *
     * @return the updated identity, or null when this car has not registered a plate yet
     */
    public Identity update(UUID owner, String name, PlateStyle style) {
        Identity existing = owner == null ? null : vehicles.get(owner);
        if (existing == null) {
            return null;
        }
        Identity nextIdentity = new Identity(existing.number(),
                name == null ? "" : name,
                (style == null ? existing.style() : style).sanitized());
        if (!nextIdentity.equals(existing)) {
            vehicles.put(owner, nextIdentity);
            setDirty();
        }
        return nextIdentity;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt(TAG_NEXT, next);
        CompoundTag owners = new CompoundTag();
        claims.forEach((number, owner) -> owners.putString(number, owner.toString()));
        tag.put(TAG_CLAIMS, owners);
        CompoundTag entries = new CompoundTag();
        vehicles.forEach((owner, identity) -> {
            CompoundTag entry = new CompoundTag();
            entry.putString(TAG_NUMBER, identity.number());
            entry.putString(TAG_NAME, identity.name());
            PlateStyle style = identity.style();
            entry.putInt(TAG_TEXT_COLOR, style.textColor());
            entry.putInt(TAG_PLATE_COLOR, style.plateColor());
            entry.putInt(TAG_BORDER_COLOR, style.borderColor());
            entry.putInt(TAG_SIZE, style.size());
            entry.putBoolean(TAG_BOLD, style.bold());
            entry.putBoolean(TAG_ITALIC, style.italic());
            entries.put(owner.toString(), entry);
        });
        tag.put(TAG_VEHICLES, entries);
        return tag;
    }
}

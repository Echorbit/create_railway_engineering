package com.echorbit.railwayengineering.logic;

import com.simibubi.create.Create;
import com.simibubi.create.content.redstone.link.IRedstoneLinkable;
import com.simibubi.create.content.redstone.link.LinkBehaviour;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;

/**
 * One switch cap, as a <b>transmitter on Create's redstone link network</b>.
 *
 * <p><b>Why not {@code LinkBehaviour}.</b> Create's own behaviour is the obvious way to put a
 * frequency on a block, and it is the wrong way to put six of them on one block: it serialises into
 * two flat keys of whatever tag it is handed, so six behaviours read and write each other's
 * frequencies - on load they all end up holding the last one's pair - and it draws a value box at
 * the transform it was given, which on a console with six caps and a fifteen-unit desk means six
 * boxes floating over the instruments. The interface underneath it is six methods and does exactly
 * what is needed, so this class implements that instead: the frequencies stay in the console's own
 * NBT, one pair per cap, and nothing is drawn.
 *
 * <p><b>What the network does with it.</b> {@link #join} puts this on the network its frequency
 * names; {@link #signal} re-reads that network and pushes the highest transmitted strength to every
 * listening member. So throwing a cap is: set the cap's state, then {@code signal()} - and every
 * redstone link, on any block inside the link range, with the same pair of items, sees 15 or 0.
 *
 * <p><b>Join only when there is a frequency.</b> A cap with two empty slots has the pair
 * (EMPTY, EMPTY), which is not "no network" but "the network of nothing in particular" - every
 * unwired cap in the world would join it and they would all drive each other. So an unwired cap
 * stays off the network entirely, which is also what Create's own link does with an empty slot.
 *
 * <p><b>Unlimited reach is a supplement, not a replacement.</b> Create filters a push by
 * {@code linkRange} in a static method that compares the two linkables' positions, and there is no
 * per-link hook to widen it. So the cap still does the ordinary {@code updateNetworkOf} - the
 * network, the goggles and the world behave exactly as Create means them to - and when the player
 * asks for unlimited reach this class also writes the same strength to every listener on the
 * network by hand. The two paths agree on one rule: the value is the highest transmitted strength
 * on the network, never just this cap's own, so a second transmitter on the same frequency cannot
 * be overridden by a cap that is merely farther away.
 */
public final class SwitchLink implements IRedstoneLinkable {

    /** The level the network lives in; held as an accessor because that is all the handler wants. */
    private final LevelAccessor level;
    private final BlockPos pos;
    /** What this cap is transmitting right now, 0-15. Asked by the network, never cached here. */
    private final IntSupplier strength;
    /** The pair of items that addresses this cap, read fresh so a re-key needs no rebuild. */
    private final Supplier<Couple<Frequency>> key;

    private boolean joined;

    /**
     * Whether this cap ignores the link range.
     *
     * <p>Held here rather than read from the block entity on each push: the flag changes only
     * through {@link #setFar}, and that call is where the release has to happen anyway.
     */
    private boolean far;

    public SwitchLink(LevelAccessor level, BlockPos pos, IntSupplier strength,
                      Supplier<Couple<Frequency>> key) {
        this.level = level;
        this.pos = pos;
        this.strength = strength;
        this.key = key;
    }

    /** Put this on the network its frequency names. Cheap and idempotent. */
    public void join() {
        if (joined) {
            return;
        }
        joined = true;
        Create.REDSTONE_LINK_NETWORK_HANDLER.addToNetwork(level, this);
    }

    /** Take this off the network. Called before a re-key, and when the console unloads. */
    public void leave() {
        if (!joined) {
            return;
        }
        if (far) {
            // Drop what was forced before leaving, otherwise every listener that was out of range
            // would keep the last value for good: nothing else on the network will ever clear it.
            push(0);
        }
        joined = false;
        Create.REDSTONE_LINK_NETWORK_HANDLER.removeFromNetwork(level, this);
    }

    public boolean joined() {
        return joined;
    }

    /**
     * Announce a change of transmitted strength.
     *
     * <p>This is the call that makes a thrown cap do something: the handler walks the network, takes
     * the highest {@link #getTransmittedStrength} of its transmitters and hands it to the listeners.
     * With unlimited reach the same value also goes to the listeners the handler skipped.
     */
    public void signal() {
        if (!joined) {
            return;
        }
        Create.REDSTONE_LINK_NETWORK_HANDLER.updateNetworkOf(level, this);
        if (far) {
            broadcast();
        }
    }

    /**
     * Turn the distance filter off or on for this cap.
     *
     * <p>Turning it off releases what was forced: a listener that is out of range and was lit by
     * this cap has nothing else to put it out, so it must be cleared here, before the network's own
     * in-range pass (in {@code signal}) restores the ones that are close enough.
     */
    public void setFar(boolean far) {
        if (this.far == far) {
            return;
        }
        this.far = far;
        if (!far && joined) {
            push(0);
        }
    }

    public boolean far() {
        return far;
    }

    /**
     * Write the network's current strength to every listener, near or far.
     *
     * <p>Called on change, and once a second by the console while a cap is on and unlimited: a
     * receiver placed out of range while the cap is already thrown is not noticed by anything until
     * somebody walks the network, and this walk is cheap (one map lookup, one pass over the members).
     */
    public void broadcast() {
        if (!joined || !far) {
            return;
        }
        push(networkStrength());
    }

    /** The highest strength any transmitter on this network is sending, which is Create's rule. */
    private int networkStrength() {
        List<IRedstoneLinkable> members = members();
        int max = 0;
        for (IRedstoneLinkable member : members) {
            if (member.isAlive()) {
                max = Math.max(max, member.getTransmittedStrength());
            }
        }
        return max;
    }

    /** A snapshot of the network's members, or an empty list when there is no such network. */
    private List<IRedstoneLinkable> members() {
        Map<Couple<Frequency>, Set<IRedstoneLinkable>> networks = networks();
        if (networks == null) {
            return List.of();
        }
        Set<IRedstoneLinkable> set = networks.get(getNetworkKey());
        // Copied, not walked in place: setReceivedStrength runs the receiver's callback, which may
        // notify its neighbours and so touch the set under our feet.
        return set == null ? List.of() : new ArrayList<>(set);
    }

    private Map<Couple<Frequency>, Set<IRedstoneLinkable>> networks() {
        return Create.REDSTONE_LINK_NETWORK_HANDLER.networksIn(level);
    }

    /** Hand one value to every listening member, whatever its distance. */
    private void push(int value) {
        for (IRedstoneLinkable member : members()) {
            if (member == this || !member.isAlive() || !member.isListening()) {
                continue;
            }
            // Create's links take a value only when their position flag is raised - the flag is the
            // latch that says "something new happened here" - so it is raised for them. Leaving it
            // up would be harmless: it is cleared by the link's own signal callback.
            if (member instanceof LinkBehaviour link) {
                link.newPosition = true;
            }
            member.setReceivedStrength(value);
        }
    }

    @Override
    public int getTransmittedStrength() {
        return joined ? strength.getAsInt() : 0;
    }

    /** A transmitter never receives, so the network's own push is ignored. */
    @Override
    public void setReceivedStrength(int power) {
    }

    @Override
    public boolean isListening() {
        return false;
    }

    @Override
    public boolean isAlive() {
        return joined;
    }

    @Override
    public Couple<Frequency> getNetworkKey() {
        return key.get();
    }

    @Override
    public BlockPos getLocation() {
        return pos;
    }
}

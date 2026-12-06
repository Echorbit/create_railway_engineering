package com.echorbit.railwayengineering.logic.channel;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * One end of an <b>AFN channel</b>, or nothing at all.
 *
 * <p>AFN ("Advanced Frequency Network") is a separate mod that gives Create's two frequency stacks a
 * meaning beyond "0-15 redstone": a sender can put a typed value next to the strength, a receiver can
 * read it back, and boards carry identity and permissions that a plain item cannot. That is exactly
 * what a measuring section needs — a redstone strength quantises a speed into sixteen steps, while a
 * channel can carry the number itself.
 *
 * <p><b>Nothing here mentions AFN.</b> The channel API lives in a mod that may not be installed, and
 * a class that names its types cannot even be loaded without it. So the behaviour is expressed as
 * this interface, the implementation lives in {@code compat.afn}, and {@link ChannelPorts} loads it by
 * name only when AFN is present. When it is not, every block gets {@link #NONE} and behaves exactly
 * as before: the two frequency slots still drive Create's own redstone link network.
 *
 * <p>Every method is called on the server thread only. Implementations are cheap and silent when
 * inactive, so callers may call them without checking.
 */
public interface ChannelPort {

    /** The port of a device with no channel: no endpoint, no traffic, no cost. */
    ChannelPort NONE = new ChannelPort() {
        @Override
        public boolean active() {
            return false;
        }
    };

    /** Whether anything is behind this port. */
    default boolean active() {
        return true;
    }

    /**
     * Create the endpoint and attach it, once per loaded block.
     *
     * <p>{@code deviceId} is persisted by the block entity and must stay the same across reloads:
     * AFN keys a device's identity on it, and a new UUID on every load would look like a different
     * device each time.
     */
    default void attach(ServerLevel level, BlockPos pos, UUID deviceId) {
    }

    /** Close the endpoint: the block is gone, or its chunk unloaded. */
    default void shutdown() {
    }

    /**
     * Hand over the current contents of the two frequency slots, as the server sees them.
     *
     * <p>AFN reads its own boards out of these stacks, so an empty or non-board slot leaves the
     * channel dormant — the device then only uses Create's network, which is the behaviour of every
     * block that does not know about AFN at all.
     */
    default void setFrequencies(ItemStack first, ItemStack second) {
    }

    /**
     * Publish a strength and, optionally, a typed value.
     *
     * <p>{@code values} may be empty or contain {@link Double#NaN}; both mean "no reading", which is
     * sent as strength 0 with the value cleared.
     */
    default void send(int strength, double... values) {
    }

    /** Highest strength currently arriving on this channel; 0 when nothing is transmitting. */
    default int receivedStrength() {
        return 0;
    }
}

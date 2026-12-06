package com.echorbit.railwayengineering.compat.afn;

import com.createafn.api.channel.AFNChannelApi;
import com.createafn.api.channel.ChannelCapability;
import com.createafn.api.channel.ChannelEndpoint;
import com.createafn.api.channel.ChannelFrequencyPair;
import com.createafn.api.channel.ChannelIdentity;
import com.createafn.api.channel.ChannelMode;
import com.createafn.api.channel.ChannelReception;
import com.createafn.api.channel.ChannelValue;
import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.channel.ChannelPort;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * The AFN channel, and the only file in this mod that names an AFN type.
 *
 * <p>It is loaded by name from {@code ChannelPorts}, never referenced directly, so that a pack
 * without AFN never links this class and the blocks that use it keep working over Create's own
 * redstone link. Anything that can go wrong at that boundary — no AFN, an older API, a capability
 * missing — is answered with {@link ChannelPort#NONE} in {@link #create}.
 *
 * <p><b>What a channel adds over the redstone link.</b> Create's link carries an integer 0-15, so a
 * speed has to be squeezed through a full scale and comes out in sixteen steps. A channel carries the
 * same strength <i>and</i> a typed value, so the section can send the number itself, in the unit the
 * panel already shows. Both paths run side by side off the same two slots: a plain item works the
 * link, an AFN board works the channel, and a device with boards in its slots does both.
 *
 * <p>Two facts from the API's lifecycle rules shape the code below:
 * <ul>
 *   <li>every call is made on the server thread — these methods are called from {@code tick} and
 *       from {@code setRemoved}, both of which are server-thread callbacks;</li>
 *   <li>an endpoint is created <i>detached</i> and becomes live on {@code attach()}, so frequencies
 *       can be set at any point and the endpoint simply sleeps until a usable pair arrives.</li>
 * </ul>
 */
public final class AfnChannelPort implements ChannelPort {

    /** {@code ChannelValue.real} accepts one to seven finite numbers. */
    private static final int MAX_VALUES = 7;

    private final ChannelMode mode;
    private final String channel;

    /** {@code null} until {@link #attach}; also {@code null} again after {@link #shutdown}. */
    private ChannelEndpoint endpoint;
    /** Reception version last acted on, so a steady channel is not re-read every tick. */
    private long observedVersion = Long.MIN_VALUE;
    private int observedStrength;

    private AfnChannelPort(ChannelMode mode, String channel) {
        this.mode = mode;
        this.channel = channel;
    }

    /**
     * Called reflectively by {@code ChannelPorts}. Returns {@link ChannelPort#NONE} when this AFN
     * build cannot do what is needed, which is not an error: an older AFN simply keeps the blocks on
     * Create's network.
     */
    public static ChannelPort create(boolean sending, String channel) {
        // Version first: the channel API is 1.1, and a 1.0 build has no ChannelEndpoint at all.
        if (!AFNChannelApi.supports(1, 1)) {
            return ChannelPort.NONE;
        }
        if (!AFNChannelApi.supports(ChannelCapability.SIGNAL_STRENGTH)) {
            return ChannelPort.NONE;
        }
        return new AfnChannelPort(sending ? ChannelMode.SEND : ChannelMode.RECEIVE, channel);
    }

    @Override
    public void attach(ServerLevel level, BlockPos pos, UUID deviceId) {
        if (endpoint != null) {
            return;
        }
        // Empty pair on purpose: the endpoint is created dormant and woken by the frequencies the
        // block entity hands over immediately afterwards. Creating it with a pair read from a slot
        // that is still being deserialised would be a race with nothing to gain.
        endpoint = AFNChannelApi.createEndpoint(level, pos, ChannelFrequencyPair.empty(), mode,
                ChannelIdentity.named(deviceId, channel));
        endpoint.attach();
        observedVersion = Long.MIN_VALUE;
        observedStrength = 0;
    }

    @Override
    public void shutdown() {
        ChannelEndpoint closing = endpoint;
        endpoint = null;
        if (closing == null) {
            return;
        }
        try {
            closing.close();
        } catch (RuntimeException e) {
            // Nothing left to retry against: the block entity is going away. AFN keeps the
            // registration if close() did not finish, which costs an entry, not a crash.
            CreateRailwayEngineering.LOGGER.debug("AFN channel not closed cleanly: {}", e.toString());
        }
    }

    @Override
    public void setFrequencies(ItemStack first, ItemStack second) {
        if (endpoint == null) {
            return;
        }
        ChannelFrequencyPair pair = first.isEmpty() && second.isEmpty()
                ? ChannelFrequencyPair.empty()
                : ChannelFrequencyPair.of(first, second);
        if (same(pair, endpoint.frequencies())) {
            return;
        }
        endpoint.setFrequencies(pair);
    }

    @Override
    public void send(int strength, double... values) {
        if (endpoint == null || !mode.canSend()) {
            return;
        }
        endpoint.setTransmission(clamp(strength), value(values));
    }

    @Override
    public int receivedStrength() {
        if (endpoint == null || !mode.canReceive() || endpoint.closed()) {
            return 0;
        }
        ChannelReception reception = endpoint.reception();
        if (reception.changeVersion() != observedVersion) {
            observedVersion = reception.changeVersion();
            observedStrength = reception.strength();
        }
        return observedStrength;
    }

    /**
     * A typed value from the reading, or {@code null} for "nothing to report".
     *
     * <p>AFN rejects NaN and infinities, and a reading that is missing is exactly that, so the array
     * is filtered rather than padded: a speed section with no train sends strength 0 and no value,
     * which is how a receiver tells "zero" from "no data".
     */
    private static ChannelValue value(double[] values) {
        double[] finite = new double[Math.min(values.length, MAX_VALUES)];
        int count = 0;
        for (double v : values) {
            if (count == finite.length) {
                break;
            }
            if (Double.isFinite(v)) {
                finite[count++] = v;
            }
        }
        if (count == 0) {
            return null;
        }
        if (count == 1) {
            return ChannelValue.real(finite[0]);
        }
        double[] exact = new double[count];
        System.arraycopy(finite, 0, exact, 0, count);
        return ChannelValue.real(exact);
    }

    private static int clamp(int strength) {
        return Math.max(0, Math.min(15, strength));
    }

    private static boolean same(ChannelFrequencyPair a, ChannelFrequencyPair b) {
        return ItemStack.isSameItemSameComponents(a.first(), b.first())
                && ItemStack.isSameItemSameComponents(a.second(), b.second());
    }
}

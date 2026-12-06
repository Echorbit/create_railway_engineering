package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * "This gearbox now reads like this", pushed to the one player with the panel open.
 *
 * <p><b>Why this cannot be block entity data.</b> A gearbox fitted to a car lives in a Sable
 * sub-level: the client has no world position to fetch it by, so the open menu is its only handle on
 * the block, and the server pushes to the menu rather than to the block.
 *
 * <p><b>Why the counters are packed.</b> The panel needs six separate facts and a packet codec takes
 * a handful, not a schema. The two flags and the bogey count share one integer: two bits for the
 * flags, everything above them for the count. Unpacked, it is still three comparisons.
 */
public record GearboxStatePayload(int containerId, double targetMps, double actualMps, float rpm,
                                  int flags) implements CustomPacketPayload {

    /** Bit 0: a stop marker has cut traction. */
    public static final int FLAG_HELD = 1;
    /** Bit 1: the downstream network is overloaded. */
    public static final int FLAG_OVERLOADED = 2;
    /** Everything from this bit up is the bogey count. */
    private static final int COUNT_SHIFT = 2;

    public static final Type<GearboxStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "gearbox_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GearboxStatePayload> CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.VAR_INT, GearboxStatePayload::containerId,
                    ByteBufCodecs.DOUBLE, GearboxStatePayload::targetMps,
                    ByteBufCodecs.DOUBLE, GearboxStatePayload::actualMps,
                    ByteBufCodecs.FLOAT, GearboxStatePayload::rpm,
                    ByteBufCodecs.VAR_INT, GearboxStatePayload::flags,
                    GearboxStatePayload::new);

    /** Build one from the block's own figures. */
    public static GearboxStatePayload of(int containerId, double targetMps, double actualMps,
                                         float rpm, int bogeys, boolean held, boolean overloaded) {
        int flags = (bogeys << COUNT_SHIFT)
                | (held ? FLAG_HELD : 0)
                | (overloaded ? FLAG_OVERLOADED : 0);
        return new GearboxStatePayload(containerId, targetMps, actualMps, rpm, flags);
    }

    public int bogeys() {
        return flags >>> COUNT_SHIFT;
    }

    public boolean held() {
        return (flags & FLAG_HELD) != 0;
    }

    public boolean overloaded() {
        return (flags & FLAG_OVERLOADED) != 0;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(GearboxStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() == null) {
                return;
            }
            // By container id: the player may have closed this panel and opened another in the same
            // tick, and writing into the wrong menu would move a dial nobody is looking at.
            if (context.player().containerMenu instanceof TrainGearboxMenu gearbox
                    && gearbox.containerId == payload.containerId()) {
                gearbox.handleState(payload.targetMps(), payload.actualMps(), payload.rpm(),
                        payload.bogeys(), payload.held(), payload.overloaded());
            }
        });
    }
}

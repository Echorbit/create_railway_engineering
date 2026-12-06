package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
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
                                  int flags, float supplyStress, float supplyCapacity,
                                  int powerLoad, float limitMps) implements CustomPacketPayload {

    /** Bit 0: a stop marker has cut traction. */
    public static final int FLAG_HELD = 1;
    /** Bit 1: the downstream network is overloaded. */
    public static final int FLAG_OVERLOADED = 2;
    /** Bit 2: the reverser is centred and the capacity chain is cut. */
    public static final int FLAG_CLUTCH = 4;
    /** Everything from this bit up is the bogey count. */
    private static final int COUNT_SHIFT = 3;

    public static final Type<GearboxStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "gearbox_state"));

    /**
     * Written by hand rather than through {@code StreamCodec.composite}.
     *
     * <p>{@code composite} stops at six field pairs, and the panel needs nine facts about a block
     * the client cannot look up. The order here must match the block's own panel data.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, GearboxStatePayload> CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.containerId());
                        buf.writeDouble(p.targetMps());
                        buf.writeDouble(p.actualMps());
                        buf.writeFloat(p.rpm());
                        buf.writeVarInt(p.flags());
                        buf.writeFloat(p.supplyStress());
                        buf.writeFloat(p.supplyCapacity());
                        buf.writeVarInt(p.powerLoad());
                        buf.writeFloat(p.limitMps());
                    },
                    buf -> new GearboxStatePayload(
                            buf.readVarInt(),
                            buf.readDouble(),
                            buf.readDouble(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readFloat(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readFloat()));

    /** Build one from the block's own figures. */
    public static GearboxStatePayload of(int containerId, double targetMps, double actualMps,
                                         float rpm, int bogeys, boolean held, boolean clutchOpen,
                                         boolean overloaded, float supplyStress,
                                         float supplyCapacity, int powerLoad, float limitMps) {
        int flags = (bogeys << COUNT_SHIFT)
                | (held ? FLAG_HELD : 0)
                | (clutchOpen ? FLAG_CLUTCH : 0)
                | (overloaded ? FLAG_OVERLOADED : 0);
        return new GearboxStatePayload(containerId, targetMps, actualMps, rpm, flags,
                supplyStress, supplyCapacity, powerLoad, limitMps);
    }

    public int bogeys() {
        return flags >>> COUNT_SHIFT;
    }

    public boolean held() {
        return (flags & FLAG_HELD) != 0;
    }

    public boolean clutchOpen() {
        return (flags & FLAG_CLUTCH) != 0;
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
                        payload.bogeys(), payload.held(), payload.clutchOpen(), payload.overloaded(),
                        payload.supplyStress(), payload.supplyCapacity(), payload.powerLoad(),
                        payload.limitMps());
            }
        });
    }
}

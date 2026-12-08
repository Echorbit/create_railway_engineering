package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * "This console now reads like this", pushed to the one player who has its panel open.
 *
 * <p><b>Why a packet and not block data.</b> A console on a car lives in a Sable sub-level, and the
 * panel cannot look that block entity up from the client; the open menu is the client's only handle
 * on it, so the server pushes to the menu rather than to the block.
 *
 * <p><b>Why the speed is in here.</b> The console's own shaft is stopped while a gearbox is driving,
 * so the panel cannot work the speed out from the block it belongs to. {@code NaN} is how "there is
 * no gearbox, nobody is measuring" is spelled.
 *
 * <p><b>Written by hand rather than through {@code StreamCodec.composite}.</b> {@code composite}
 * stops at six field pairs and this state has twenty: who answers to whom, which end holds the
 * key, which switches are over and which of them reach the whole level are all things the client
 * cannot work out. Writing the
 * buffer explicitly also keeps the order readable against the block's open packet, which writes the
 * same fields in the same order - the one failure this pair has already had once.
 */
public record DriverCabStatePayload(
        int containerId,
        float power,
        float brake,
        int reverser,
        boolean stepped,
        float maxMps,
        int switchOn,
        int switchFar,
        String switchNames,
        boolean authEnabled,
        String keyOwnerName,
        boolean permitted,
        boolean held,
        float actual,
        String cabNumber,
        String trainNumber,
        boolean lead,
        String leadNumber,
        int consistSize,
        int end,
        int endCount,
        boolean activeEnd,
        boolean maxAuto,
        float ratedMps,
        String locomotiveNumber,
        /** Which engine key is latched on the console: 0 run, 1 idle, 2 stop. */
        int engineKey) implements CustomPacketPayload {

    public static final Type<DriverCabStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "driver_cab_state"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DriverCabStatePayload> CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.containerId());
                        buf.writeFloat(p.power());
                        buf.writeFloat(p.brake());
                        buf.writeVarInt(p.reverser());
                        buf.writeBoolean(p.stepped());
                        buf.writeFloat(p.maxMps());
                        buf.writeVarInt(p.switchOn());
                        buf.writeVarInt(p.switchFar());
                        buf.writeUtf(p.switchNames());
                        buf.writeBoolean(p.authEnabled());
                        buf.writeUtf(p.keyOwnerName());
                        buf.writeBoolean(p.permitted());
                        buf.writeBoolean(p.held());
                        buf.writeFloat(p.actual());
                        buf.writeUtf(p.cabNumber());
                        buf.writeUtf(p.trainNumber());
                        buf.writeBoolean(p.lead());
                        buf.writeUtf(p.leadNumber());
                        buf.writeVarInt(p.consistSize());
                        buf.writeVarInt(p.end());
                        buf.writeVarInt(p.endCount());
                        buf.writeBoolean(p.activeEnd());
                        buf.writeBoolean(p.maxAuto());
                        buf.writeFloat(p.ratedMps());
                        buf.writeUtf(p.locomotiveNumber());
                        buf.writeVarInt(p.engineKey());
                    },
                    buf -> new DriverCabStatePayload(
                            buf.readVarInt(),
                            buf.readFloat(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readBoolean(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readUtf(),
                            buf.readBoolean(),
                            buf.readUtf(),
                            buf.readBoolean(),
                            buf.readBoolean(),
                            buf.readFloat(),
                            buf.readUtf(),
                            buf.readUtf(),
                            buf.readBoolean(),
                            buf.readUtf(),
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readBoolean(),
                            buf.readBoolean(),
                            buf.readFloat(),
                            buf.readUtf(),
                            buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(DriverCabStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() == null) {
                return;
            }
            // By container id, not by position: the player may have closed this panel and opened
            // another one in the same tick, and writing into the wrong menu would move a handle the
            // player is no longer looking at.
            if (context.player().containerMenu instanceof DriverCabMenu cab
                    && cab.containerId == payload.containerId()) {
                cab.applyState(payload);
            }
        });
    }
}

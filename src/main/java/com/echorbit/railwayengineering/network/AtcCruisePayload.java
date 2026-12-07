package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.AtcMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The automatic ceiling, as the value the panel's scale was left on.
 *
 * <p><b>A separate packet because it carries a number.</b> {@link AtcCommandPayload} is a gesture -
 * take the train, start the run - and every one of those means the same thing whatever the panel
 * looked like when it was pressed. This one is a value: the handle's position is the answer, and a
 * packet that said "one more step" would make the server's copy of the ladder the truth while the
 * scale the driver is looking at showed something else.
 *
 * <p><b>Sent on release, not on every pixel.</b> A drag would otherwise be a packet per frame, and
 * each of them writes the block entity, marks it dirty and pushes a data slot back - for a number
 * that is not used until the run is next asked for a speed.
 *
 * <p>Zero is a real setting: "no ceiling of my own, use the mod's line speed". It is the left end of
 * the scale and the state a unit that has never been set is in.
 *
 * @param kmh the ceiling in kilometres per hour, before the unit clamps it
 */
public record AtcCruisePayload(BlockPos pos, int kmh) implements CustomPacketPayload {

    public static final Type<AtcCruisePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_cruise"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcCruisePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcCruisePayload::pos,
                    ByteBufCodecs.VAR_INT, AtcCruisePayload::kmh,
                    AtcCruisePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int kmh) {
        PacketDistributor.sendToServer(new AtcCruisePayload(pos, kmh));
    }

    public static void handle(AtcCruisePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            // The open menu is the writer, and the position is checked against its own - a forged
            // packet must not be able to set the ceiling of a unit the player is not looking at.
            if (player.containerMenu instanceof AtcMenu menu
                    && menu.pos().equals(payload.pos())) {
                menu.setCruise(player, payload.kmh());
            }
        });
    }
}

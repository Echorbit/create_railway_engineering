package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.StopMarkerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The station name typed into a stop marker's settings window.
 *
 * <p><b>The open window is the writer</b>, as with every other panel here: the handler acts on the
 * menu the player already has, and checks the position against it, so a forged packet cannot rename
 * a marker the player is not standing at. The name itself is cleaned and cut to length on the
 * server, because a client-side limit is a courtesy and the stored string is what the timetable
 * reads.
 */
public record StopMarkerNamePayload(BlockPos pos, String name) implements CustomPacketPayload {

    public static final Type<StopMarkerNamePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "stop_name"));

    public static final StreamCodec<RegistryFriendlyByteBuf, StopMarkerNamePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, StopMarkerNamePayload::pos,
                    ByteBufCodecs.STRING_UTF8, StopMarkerNamePayload::name,
                    StopMarkerNamePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, String name) {
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new StopMarkerNamePayload(pos, name));
    }

    public static void handle(StopMarkerNamePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof StopMarkerMenu stop) || !stop.pos().equals(payload.pos())) {
                return;
            }
            stop.rename(payload.name());
        });
    }
}

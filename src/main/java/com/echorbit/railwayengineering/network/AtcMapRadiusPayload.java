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
 * "I can see this far, cut the picture to fit."
 *
 * <p><b>Why the client asks.</b> The reach of the picture is a property of the window, not of the
 * unit: only the window knows how far its zoom and its size let it see. The server used to decide,
 * at a fixed two hundred and fifty-six blocks, and the result was a railway that stopped a third of
 * the way across a window that could see eight hundred - which reads as the railway having been
 * lifted, not as the picture having been cut.
 *
 * <p><b>Coarse on purpose.</b> A zoom step of one notch changes the reach by a quarter; the window
 * only sends a request when the reach it needs has moved far enough to matter, so a player leaning
 * on the zoom buttons does not turn into a stream of graph walks.
 *
 * <p><b>The window is the writer.</b> The handler acts through the menu the player has open and
 * checks the position, so a forged packet can only re-cut the picture of the unit it names.
 */
public record AtcMapRadiusPayload(BlockPos pos, int radius) implements CustomPacketPayload {

    public static final Type<AtcMapRadiusPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_map_radius"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcMapRadiusPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcMapRadiusPayload::pos,
                    ByteBufCodecs.VAR_INT, AtcMapRadiusPayload::radius,
                    AtcMapRadiusPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int radius) {
        PacketDistributor.sendToServer(new AtcMapRadiusPayload(pos, radius));
    }

    public static void handle(AtcMapRadiusPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.setMapRadius(payload.radius());
        });
    }
}

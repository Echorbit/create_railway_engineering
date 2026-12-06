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
 * Uncouple the train at one of the joints between the cars the window lists.
 *
 * <p><b>A seam index, not a pair of cars.</b> The window knows the order of the cars and nothing
 * about their ids; the server knows both, and rebuilding the list is how it turns "between the third
 * and fourth car" into "these two sub-levels". A window left open while the train is shunted can
 * therefore cut a different joint from the one it appeared to point at - but never a joint that no
 * longer exists, because the index is resolved against a list rebuilt at the moment of the click,
 * and the cars at that seam are then checked for a coupler rather than assumed to have one.
 *
 * <p>The window is the writer: the handler acts through the open menu and checks its position, so a
 * forged packet can only cut the train the player is already looking at.
 */
public record AtcUncouplePayload(BlockPos pos, int seam) implements CustomPacketPayload {

    public static final Type<AtcUncouplePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID,
                    "atc_uncouple"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcUncouplePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcUncouplePayload::pos,
                    ByteBufCodecs.VAR_INT, AtcUncouplePayload::seam,
                    AtcUncouplePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int seam) {
        PacketDistributor.sendToServer(new AtcUncouplePayload(pos, seam));
    }

    public static void handle(AtcUncouplePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.uncouple(player, payload.seam());
        });
    }
}

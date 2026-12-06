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
 * One of the offered ways, chosen from the ATC window.
 *
 * <p><b>An index, not a route.</b> The window is holding ways the server picked and sent; sending one
 * of them back would be asking the server to drive a plan the client assembled, and the two can
 * disagree the moment a rail is replaced. The index says "the second one you offered", and the
 * server resolves it against the list it still holds - so a choice that arrives after the plan has
 * been replaced resolves to nothing rather than to a plan nobody made.
 *
 * <p><b>The first way is a choice too.</b> It is the plan already in force when the list arrives, but
 * a driver who has looked at the second and gone back to the first has made a choice, and a packet
 * that refused zero would leave the window showing a line the train is not on.
 */
public record AtcPickPayload(BlockPos pos, int index) implements CustomPacketPayload {

    public static final Type<AtcPickPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_pick"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcPickPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcPickPayload::pos,
                    ByteBufCodecs.VAR_INT, AtcPickPayload::index,
                    AtcPickPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int index) {
        PacketDistributor.sendToServer(new AtcPickPayload(pos, index));
    }

    public static void handle(AtcPickPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.pick(player, payload.index());
        });
    }
}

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
 * Switch one locomotive's traction in or out, from the lead's window.
 *
 * <p><b>The index, not the position.</b> The engine being switched stands in another car, in another
 * plot, and the window has never been told where that plot is - it was told the order of the list.
 * Sending the index keeps the packet small and, more importantly, keeps the two sides agreeing: the
 * server resolves the list again and takes the entry at that index, so a window showing a stale
 * list cannot switch a locomotive that has since been cut off, because the list it counted against
 * is rebuilt before the index is used.
 *
 * <p>The window is the writer: the handler acts through the open menu and checks its position, so a
 * forged packet can only touch the unit the player is already looking at.
 */
public record AtcConsistCommandPayload(BlockPos pos, int index, boolean cut)
        implements CustomPacketPayload {

    public static final Type<AtcConsistCommandPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID,
                    "atc_consist_command"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcConsistCommandPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcConsistCommandPayload::pos,
                    ByteBufCodecs.VAR_INT, AtcConsistCommandPayload::index,
                    ByteBufCodecs.BOOL, AtcConsistCommandPayload::cut,
                    AtcConsistCommandPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int index, boolean cut) {
        PacketDistributor.sendToServer(new AtcConsistCommandPayload(pos, index, cut));
    }

    public static void handle(AtcConsistCommandPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.setTractionCut(player, payload.index(), payload.cut());
        });
    }
}

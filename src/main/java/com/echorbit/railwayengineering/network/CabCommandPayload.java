package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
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
 * "Move the authority", sent when the driver presses one of the two buttons on the desk panel.
 *
 * <p><b>Two actions, one packet.</b> Taking the consist and changing ends are the same kind of
 * request - a player asking this desk to become the one that answers - and they differ only in which
 * lock they target. Keeping them in one payload means one more button costs one constant rather than
 * a protocol version.
 *
 * <p>Written through the open menu, exactly as the handle payload is: a forged packet cannot promote
 * a desk the player is not looking at, and the position is checked against the menu's own.
 */
public record CabCommandPayload(BlockPos pos, int action) implements CustomPacketPayload {

    /** Make this locomotive the one that drives its consist. */
    public static final int TAKE_LEAD = 0;

    /** Hand the reverser key to the other end of this locomotive. */
    public static final int CHANGE_END = 1;

    public static final Type<CabCommandPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "cab_command"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CabCommandPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, CabCommandPayload::pos,
                    ByteBufCodecs.VAR_INT, CabCommandPayload::action,
                    CabCommandPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int action) {
        PacketDistributor.sendToServer(new CabCommandPayload(pos, action));
    }

    public static void handle(CabCommandPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof DriverCabMenu cab) || !cab.pos().equals(payload.pos())) {
                return;
            }
            // The refusal reason travels back as a translation key so the panel's rule and the
            // server's rule are the same string, not two copies that can drift apart.
            String refusal = cab.applyCommand(payload.action());
            if (refusal != null) {
                player.displayClientMessage(
                        net.minecraft.network.chat.Component.translatable(refusal)
                                .withStyle(net.minecraft.ChatFormatting.RED), true);
            }
        });
    }
}

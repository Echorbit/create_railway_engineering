package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.AtcMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * A destination chosen on the ATC window: plan a route to this station.
 *
 * <p><b>Why this cannot travel in the button packet.</b> The other commands are numbers - take the
 * train, reset the camera - and the window can decide them by itself. A route needs a name from a
 * list the server owns, and it answers with a plan the server alone can make; a string going one way
 * and a kilobyte of polyline the other is a different shape of conversation from "press the button".
 *
 * <p><b>An empty name is the clear.</b> There is no separate "cancel" - clearing a route and having
 * never planned one are the same state, and one fewer action to keep in step.
 *
 * <p><b>The window is the writer.</b> The handler acts through the menu the player has open and
 * checks the position, so a forged packet can only plan a route on a unit the player is already
 * looking at.
 */
public record AtcPlanPayload(BlockPos pos, String goal) implements CustomPacketPayload {

    public static final Type<AtcPlanPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_plan"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcPlanPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcPlanPayload::pos,
                    // Room for a name that is 32 characters of Chinese, not 32 characters of ASCII:
                    // the limit is bytes, and StationPoint caps code points.
                    net.minecraft.network.codec.ByteBufCodecs.stringUtf8(160), AtcPlanPayload::goal,
                    AtcPlanPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, String goal) {
        PacketDistributor.sendToServer(new AtcPlanPayload(pos, goal));
    }

    public static void handle(AtcPlanPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.plan(player, payload.goal());
        });
    }
}

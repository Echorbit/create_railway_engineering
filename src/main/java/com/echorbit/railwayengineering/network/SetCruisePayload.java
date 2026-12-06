package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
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
 * "Hold this speed", sent when the dial is released on the gearbox panel.
 *
 * <p><b>The open menu is the writer</b>, the same rule as every other panel in this mod: the handler
 * writes through the menu the player already has open, so a forged packet cannot change the setting
 * of a gearbox the player is not standing at. The position travels only so the menu can compare it
 * against its own.
 */
public record SetCruisePayload(BlockPos pos, double targetMps) implements CustomPacketPayload {

    public static final Type<SetCruisePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "set_cruise"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SetCruisePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, SetCruisePayload::pos,
                    ByteBufCodecs.DOUBLE, SetCruisePayload::targetMps,
                    SetCruisePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Client side only: hand the requested speed to the server. */
    public static void sendToServer(BlockPos pos, double mps) {
        PacketDistributor.sendToServer(new SetCruisePayload(pos, mps));
    }

    public static void handle(SetCruisePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof TrainGearboxMenu gearbox) || !gearbox.pos().equals(payload.pos())) {
                return;
            }
            gearbox.applyTarget(payload.targetMps());
        });
    }
}

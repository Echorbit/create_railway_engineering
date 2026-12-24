package com.echorbit.railwayengineering.network;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.logic.PlateStyle;
import com.echorbit.railwayengineering.menu.VehiclePlateMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The carriage name and finish edited in a plate's settings window.
 *
 * <p>The open window is the writer: the handler acts on the menu the player already has and checks
 * the position against it, so a forged packet cannot repaint a plate the player is not standing at.
 * The server cleans the name and clamps the finish; the client-side limits are only a courtesy.
 */
public record VehiclePlateSettingsPayload(BlockPos pos, String name, int textColor, int plateColor,
                                          int borderColor, int size, boolean bold, boolean italic)
        implements CustomPacketPayload {

    public static final Type<VehiclePlateSettingsPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(
                    CreateRailwayEngineering.MODID, "plate_settings"));

    public static final StreamCodec<RegistryFriendlyByteBuf, VehiclePlateSettingsPayload> CODEC =
            StreamCodec.of(
                    (buf, payload) -> {
                        buf.writeBlockPos(payload.pos());
                        buf.writeUtf(payload.name());
                        buf.writeInt(payload.textColor());
                        buf.writeInt(payload.plateColor());
                        buf.writeInt(payload.borderColor());
                        buf.writeInt(payload.size());
                        buf.writeBoolean(payload.bold());
                        buf.writeBoolean(payload.italic());
                    },
                    buf -> new VehiclePlateSettingsPayload(
                            buf.readBlockPos(), buf.readUtf(), buf.readInt(), buf.readInt(),
                            buf.readInt(), buf.readInt(), buf.readBoolean(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, String name, PlateStyle style) {
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                new VehiclePlateSettingsPayload(pos, name, style.textColor(), style.plateColor(),
                        style.borderColor(), style.size(), style.bold(), style.italic()));
    }

    public static void handle(VehiclePlateSettingsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof VehiclePlateMenu plate) || !plate.pos().equals(payload.pos())) {
                return;
            }
            plate.apply(payload.name(), new PlateStyle(payload.textColor(), payload.plateColor(),
                    payload.borderColor(), payload.size(), payload.bold(), payload.italic()));
        });
    }
}

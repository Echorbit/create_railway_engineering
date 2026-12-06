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
 * The train's name, typed on the automatic unit's window.
 *
 * <p><b>Why this moved off the console.</b> A train number belongs to the consist, not to a desk:
 * every engine in it reports the same one, and a dispatcher looks the train up by it. A consist has
 * two consoles and one name, so whichever console the player happened to be standing at was the
 * wrong place to set it - and the two ends could disagree about it for as long as it took the
 * consist sweep to catch up. The automatic unit is the one block on the locomotive whose whole job
 * is the consist, so the name lives there. The console still owns the field; it is only the asking
 * that moved.
 *
 * <p><b>An empty name is a reset, not an error.</b> Clearing the field puts the train back on its
 * allocated number: a player who empties a box is asking for the default.
 *
 * <p><b>The window is the writer.</b> The handler acts through the menu the player has open and
 * checks the position, so a forged packet can only rename the unit the player is already looking at.
 */
public record AtcTrainNamePayload(BlockPos pos, String name) implements CustomPacketPayload {

    public static final Type<AtcTrainNamePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_train_name"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcTrainNamePayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcTrainNamePayload::pos,
                    // Bytes, not characters: a limit of 32 code points is up to 96 bytes in Chinese.
                    ByteBufCodecs.stringUtf8(160), AtcTrainNamePayload::name,
                    AtcTrainNamePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, String name) {
        PacketDistributor.sendToServer(new AtcTrainNamePayload(pos, name));
    }

    public static void handle(AtcTrainNamePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.renameTrain(player, payload.name());
        });
    }
}

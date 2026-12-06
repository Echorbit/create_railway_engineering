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
 * The three settings of the unit's glass: what it says, how fast it moves, and in what colour.
 *
 * <p><b>One packet, not three.</b> They are changed by one player looking at one panel, and a screen
 * half-updated between two packets - new text in the old colour, or a new speed applied before the
 * text it applies to has arrived - is a glitch nobody would report and everybody would notice. The
 * server clamps the values; this packet only says what was asked for.
 *
 * <p><b>An empty text is the default, not a blank screen.</b> Clearing the field puts the glass back
 * on the consist's train-number strip, which is the one thing it can always show correctly. A player
 * who genuinely wants nothing on the glass can type a space.
 *
 * <p><b>The window is the writer.</b> The handler acts through the menu the player has open and
 * checks the position, so a forged packet can only configure the unit the player is looking at.
 */
public record AtcScreenPayload(BlockPos pos, String text, int scroll, int color)
        implements CustomPacketPayload {

    public static final Type<AtcScreenPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_screen"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcScreenPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcScreenPayload::pos,
                    // Room for a hundred and twenty characters of Chinese, not of ASCII.
                    ByteBufCodecs.stringUtf8(480), AtcScreenPayload::text,
                    ByteBufCodecs.VAR_INT, AtcScreenPayload::scroll,
                    ByteBufCodecs.VAR_INT, AtcScreenPayload::color,
                    AtcScreenPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, String text, int scroll, int color) {
        PacketDistributor.sendToServer(new AtcScreenPayload(pos, text, scroll, color));
    }

    public static void handle(AtcScreenPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.configureScreen(payload.text(), payload.scroll(), payload.color());
        });
    }
}

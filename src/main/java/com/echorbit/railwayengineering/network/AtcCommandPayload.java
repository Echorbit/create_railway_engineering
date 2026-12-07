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
 * A button on the ATC window, pressed.
 *
 * <p><b>The open window is the writer</b>, as with every other panel in this mod: the handler acts
 * through the menu the player already has open, and checks the position against the menu's own, so
 * a forged packet cannot take a train the player is not looking at.
 *
 * <p><b>One action for now.</b> Taking the consist is the only thing the window can ask for that it
 * cannot do itself - zooming and picking are the client's own business, and a packet that only says
 * "make this bigger" would be a round trip to the server to change a float. More actions join this
 * one constant at a time.
 */
public record AtcCommandPayload(BlockPos pos, int action) implements CustomPacketPayload {

    /** Make this unit's locomotive the one that drives its consist. */
    public static final int TAKE_LEAD = 0;

    /**
     * Hand the plan to the automatic side, or take the handles back.
     *
     * <p>One action for both directions, because "start" and "stop" are the same button: the
     * window knows which state the run is in from a data slot, and a press is always the opposite
     * of what is on the panel. A pair of constants would let the two get out of step.
     */
    public static final int TOGGLE_AUTO = 1;

    /**
     * Walk this unit's automatic speed ceiling one step.
     *
     * <p>An action rather than a number, so the server owns the ladder of steps: a window that sent
     * "set 87 km/h" would need its own copy of the steps, and the two copies would drift the day the
     * ladder changed. What the window sends is the gesture; what it is worth is the unit's business.
     */
    public static final int CYCLE_CRUISE = 2;

    public static final Type<AtcCommandPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "atc_command"));

    public static final StreamCodec<RegistryFriendlyByteBuf, AtcCommandPayload> CODEC =
            StreamCodec.composite(
                    BlockPos.STREAM_CODEC, AtcCommandPayload::pos,
                    ByteBufCodecs.VAR_INT, AtcCommandPayload::action,
                    AtcCommandPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void sendToServer(BlockPos pos, int action) {
        PacketDistributor.sendToServer(new AtcCommandPayload(pos, action));
    }

    public static void handle(AtcCommandPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            AbstractContainerMenu menu = player.containerMenu;
            if (!(menu instanceof AtcMenu atc) || !atc.pos().equals(payload.pos())) {
                return;
            }
            atc.command(player, payload.action());
        });
    }
}

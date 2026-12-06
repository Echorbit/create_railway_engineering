package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.CabControl;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.network.CabControlPayload;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;

/**
 * Renderer wiring for the console, and the one piece of client input it needs: the wheel.
 *
 * <p><b>Why the wheel needs client code at all.</b> Vanilla never routes a scroll to a block - it is
 * consumed by the hotbar before anything looks at what the player is pointing at. A handle that is
 * continuous needs a way to be nudged without moving the hand off it, and the wheel is what every
 * other continuous control in this pack uses, so the scroll is intercepted here: if the crosshair is
 * on a console control, the notch becomes a control packet and the hotbar does not move.
 *
 * <p>Only the handles take it. The wheel over a switch cap or the key would be a second way to do
 * something that already has a click, and hijacking the hotbar for it would cost more than it gave.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class DriverCabClient {

    private DriverCabClient() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.DRIVER_CAB.get(),
                context -> new DriverCabRenderer());
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        double delta = event.getScrollDeltaY();
        if (delta == 0) {
            return;
        }
        if (!(minecraft.hitResult instanceof BlockHitResult hit)) {
            return;
        }
        // The block entity is asked first, and its own state is the one used for the hit test. A
        // console bolted to a car lives in a sub-level, where the client's world is not the space
        // the ray came back in: asking the level for the block state can answer with the ground the
        // car happens to be over. The block entity does not have that problem.
        DriverCabBlockEntity cab = DriverCabBlock.at(minecraft.level, hit.getBlockPos());
        if (cab == null || !(cab.getBlockState().getBlock() instanceof DriverCabBlock)) {
            return;
        }
        CabPanel.Hit part = DriverCabBlock.partAt(cab.getBlockState(), hit.getBlockPos(), hit);
        int direction = delta > 0 ? 1 : -1;
        // Shift turns the wheel into a coarse step, which is how a long travel is crossed quickly
        // without letting go of the handle.
        int clicks = player.isShiftKeyDown() ? 4 : 1;
        switch (part.part()) {
            case THROTTLE -> CabControlPayload.sendToServer(hit.getBlockPos(),
                    CabControl.POWER_STEP, 0, direction * clicks);
            case BRAKE -> CabControlPayload.sendToServer(hit.getBlockPos(),
                    CabControl.BRAKE_STEP, 0, direction * clicks);
            default -> {
                return;
            }
        }
        // The notch has been used; leave the hotbar where it was.
        event.setCanceled(true);
    }
}

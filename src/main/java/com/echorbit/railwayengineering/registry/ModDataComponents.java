package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The small pieces of state that travel on an item rather than in a block.
 *
 * <p><b>Why the chosen switch lives on the stack.</b> A point machine has to be told which turnout it
 * drives, and the first design let it find one by sweeping eight blocks around wherever it landed.
 * That sweep is a guess: a player who put the box down beside the points and read "no switch within
 * eight blocks" had nothing to act on, and a player with two turnouts in reach could not say which
 * one they meant. Choosing first and placing second - which is what SimuRail's own track switch does
 * - turns the guess into a statement, and the statement travels with the stack: it survives being
 * picked up, carried across the yard and put down again, because it is part of the item.
 */
public final class ModDataComponents {

    public static final DeferredRegister<DataComponentType<?>> COMPONENTS =
            DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, CreateRailwayEngineering.MODID);

    /** The SimuRail track switch a point machine was placed to drive. */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<BlockPos>> SWITCH_TARGET =
            COMPONENTS.register("switch_target", () -> DataComponentType.<BlockPos>builder()
                    .persistent(BlockPos.CODEC)
                    .networkSynchronized(ByteBufCodecs.fromCodec(BlockPos.CODEC))
                    .build());

    private ModDataComponents() {
    }
}

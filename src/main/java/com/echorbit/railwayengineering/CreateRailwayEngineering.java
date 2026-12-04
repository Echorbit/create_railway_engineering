package com.echorbit.railwayengineering;

import com.echorbit.railwayengineering.command.ProbeCommand;
import com.echorbit.railwayengineering.logic.WrenchInteraction;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModCreativeTab;
import com.echorbit.railwayengineering.registry.ModItems;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Create: Railway Engineering — it does exactly two things: the <b>retarder</b> and the
 * <b>retarder track</b>.
 *
 * <p>A retarder is a continuous speed-control device with no external power: a wheel passing over it
 * pushes the piston down, forcing hydraulic fluid through a valve, and the energy leaves the train
 * there. Its action is speed-selective — it only holds a
 * wheel above the critical speed and releases as soon as the speed drops back, so it behaves as a speed
 * limiter rather than a brake.
 *
 * <p>This mod applies that physics to Create's train track: vehicle detection and brake force are entirely
 * delegated to SimuRail's physical bogeys (an optional dependency); the mod neither spawns trains nor does any
 * scheduling.
 */
@Mod(CreateRailwayEngineering.MODID)
public class CreateRailwayEngineering {
    public static final String MODID = "create_railway_engineering";

    /** Diagnostic logger: track render wiring and retarder decisions both write here, to tell "not working" from "not wired up". */
    public static final org.slf4j.Logger LOGGER =
            com.mojang.logging.LogUtils.getLogger();

    public CreateRailwayEngineering(IEventBus modBus, ModContainer container) {
        ModBlocks.BLOCKS.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModBlockEntities.TYPES.register(modBus);
        ModCreativeTab.TABS.register(modBus);

        // Diagnostic command: when a retarder does not slow anything, it separates "no train found", "speed read
        // wrong" and "SimuRail not bound".
        NeoForge.EVENT_BUS.addListener(ProbeCommand::register);

        // Wrench interaction: right click without sneaking = change the critical-speed step, right click while
        // sneaking = take off a pot that was fitted afterwards. Empty hand no longer changes the step, so a
        // misclick cannot scramble the steps of a whole line.
        NeoForge.EVENT_BUS.addListener(WrenchInteraction::onRightClickBlock);
    }
}

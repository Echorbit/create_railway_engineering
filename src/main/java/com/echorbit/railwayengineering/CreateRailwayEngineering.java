package com.echorbit.railwayengineering;

import com.echorbit.railwayengineering.command.ProbeCommand;
import com.echorbit.railwayengineering.logic.WrenchInteraction;
import com.echorbit.railwayengineering.logic.rail.StationPoint;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModCreativeTab;
import com.echorbit.railwayengineering.registry.ModItems;
import com.echorbit.railwayengineering.registry.ModMenus;
import com.echorbit.railwayengineering.registry.ModPayloads;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Create: Railway Engineering — trackside equipment that does its job on the train, with no
 * controller telling it to.
 *
 * <p>Three devices so far, all of them track or track-adjacent:
 * <ul>
 *   <li><b>retarder</b> — a continuous speed-control device with no external power: a wheel passing
 *       over it pushes the piston down, forcing hydraulic fluid through a valve, and the energy
 *       leaves the train there. Its action is speed-selective — it only holds a wheel above the
 *       critical speed and releases as soon as the speed drops back, so it behaves as a speed
 *       limiter rather than a brake. Available as a track (a pair between the rails) and as a
 *       standalone pot.</li>
 *   <li><b>speed section</b> — track that reads how fast a train passes.</li>
 *   <li><b>weighing section</b> — track that reads axle load, car mass and train mass.</li>
 * </ul>
 *
 * <p>Vehicle detection, brake force and the readings are all taken from SimuRail's physical bogeys
 * (an optional dependency); the mod neither spawns trains nor does any scheduling. Without SimuRail
 * the devices still place, animate and report their own state — there is simply no rigid body to
 * brake and nothing to measure.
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
        ModMenus.MENUS.register(modBus);
        ModCreativeTab.TABS.register(modBus);
        com.echorbit.railwayengineering.registry.ModDataComponents.COMPONENTS.register(modBus);

        // Force the station point's class to load now, not at the first stop marker. Its static
        // initialiser is the registration, and Create looks a point's type up by id while it is
        // READING the track network - which happens before any block entity exists. Registered
        // later. the saved point is dropped without an error, and a world silently loses its
        // stations.
        StationPoint.init();

        // The same reasoning, for this mod's own turnout points. These are what steer a physicalised
        // rake now; a type registered after the graph has been read would be dropped silently and
        // every automatic run would meet turnouts that no machine can hold.
        com.echorbit.railwayengineering.logic.rail.TurnoutPoint.init();

        // Sable's keep-alive tickets, resolved and registered before any level exists: a ticket is
        // looked up by name while the level is being read, and one registered later is dropped. Not
        // in the constructor - a soft dependency's classes may not be loadable until every mod has
        // been constructed, and this call is the one that must not be lost to a class-loading race.
        modBus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event)
                -> event.enqueueWork(com.echorbit.railwayengineering.logic.rail.KeepLoaded::init));

        // One payload, to the server: a JEI ingredient dropped into the frequency editor. Registered
        // unconditionally so a pack without JEI still handshakes with one that has it.
        modBus.addListener(ModPayloads::register);

        // Diagnostic command: when a retarder does not slow anything, it separates "no train found", "speed read
        // wrong" and "SimuRail not bound".
        NeoForge.EVENT_BUS.addListener(ProbeCommand::register);

        // Wrench interaction: right click without sneaking = change the critical-speed step, right click while
        // sneaking = take off a pot that was fitted afterwards. Empty hand no longer changes the step, so a
        // misclick cannot scramble the steps of a whole line.
        NeoForge.EVENT_BUS.addListener(WrenchInteraction::onRightClickBlock);
    }
}

package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.item.DescribedBlockItem;
import com.echorbit.railwayengineering.item.PointMachineItem;
import com.echorbit.railwayengineering.item.DescribedTrackItem;
import com.echorbit.railwayengineering.item.RetarderPotItem;
import com.echorbit.railwayengineering.item.RetarderTrackItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Item registry: the pot, the two retarder tracks, and the two measuring sections. */
public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, CreateRailwayEngineering.MODID);

    /** Retarder pot: use it on any straight train track to fit it to the track, use it anywhere else to place a trackside pot. */
    public static final DeferredHolder<Item, BlockItem> RETARDER_POT =
            ITEMS.register("retarder_pot", () -> new RetarderPotItem(
                    ModBlocks.RETARDER_POT.get(), new Item.Properties()));

    /** Retarder track: laid with two-point selection like ordinary track, carrying a pair of retarders on straight runs. */
    public static final DeferredHolder<Item, BlockItem> RETARDER_TRACK =
            ITEMS.register("retarder_track", () -> new RetarderTrackItem(
                    ModBlocks.RETARDER_TRACK.get(), new Item.Properties()));

    /** Controlled retarder track: same laying as the retarder track, pots outboard, gated by a redstone signal. */
    public static final DeferredHolder<Item, BlockItem> CONTROLLED_RETARDER_TRACK =
            ITEMS.register("controlled_retarder_track", () -> new DescribedTrackItem(
                    ModBlocks.CONTROLLED_RETARDER_TRACK.get(), new Item.Properties()));

    /** Speed section: laid like ordinary track, reads the speed of whatever passes over it. */
    public static final DeferredHolder<Item, BlockItem> SPEED_TRACK =
            ITEMS.register("speed_track", () -> new DescribedTrackItem(
                    ModBlocks.SPEED_TRACK.get(), new Item.Properties()));

    /** Weighing section: laid like ordinary track, reads axle load and car / train mass. */
    public static final DeferredHolder<Item, BlockItem> WEIGH_TRACK =
            ITEMS.register("weigh_track", () -> new DescribedTrackItem(
                    ModBlocks.WEIGH_TRACK.get(), new Item.Properties()));

    /** Section sensor: laid like ordinary track, reports whether a vehicle stands on the section. */
    public static final DeferredHolder<Item, BlockItem> SECTION_SENSOR =
            ITEMS.register("section_sensor", () -> new DescribedTrackItem(
                    ModBlocks.SECTION_SENSOR.get(), new Item.Properties()));

    /** Stop marker: laid like ordinary track, brakes an approaching physical train onto the mark. */
    public static final DeferredHolder<Item, BlockItem> STOP_MARKER =
            ITEMS.register("stop_marker", () -> new DescribedTrackItem(
                    ModBlocks.STOP_MARKER.get(), new Item.Properties()));

    /**
     * Driver's cab. Described like everything else, and here that matters more than usual: "this
     * block is the train's engine, shaft it to the bogeys" is not something a player can deduce from
     * a model of a desk, and the placement rule (on the car, not beside the track) is exactly the
     * mistake that makes a cab appear to do nothing.
     */
    public static final DeferredHolder<Item, BlockItem> DRIVER_CAB =
            ITEMS.register("driver_cab", () -> new DescribedBlockItem(
                    ModBlocks.DRIVER_CAB.get(), new Item.Properties()));

    /**
     * Train console, the desk without the diesel keys.
     *
     * <p>Described for the same reason, and with one thing of its own to say: it drives a train
     * exactly as the diesel console does, and the difference is only that the three keys are not
     * there. A player comparing the two icons has to be able to read which one he wants.
     */
    public static final DeferredHolder<Item, BlockItem> TRAIN_CAB =
            ITEMS.register("train_cab", () -> new DescribedBlockItem(
                    ModBlocks.TRAIN_CAB.get(), new Item.Properties()));

    /**
     * ATC unit.
     *
     * <p>Described because its two rules are both invisible from the model: it has to stand next to
     * a console, and a locomotive takes exactly one. A player who puts it down in the middle of a
     * car gets a cabinet that reports "no console beside me" and nothing else, which reads as a
     * broken block unless the item said otherwise first.
     */
    public static final DeferredHolder<Item, BlockItem> ATC_UNIT =
            ITEMS.register("atc_unit", () -> new DescribedBlockItem(
                    ModBlocks.ATC_UNIT.get(), new Item.Properties()));

    /**
     * Train gearbox.
     *
     * <p>Described for the same reason as the cab: "source into the back, bogeys off the front" is a
     * rule about which face is which, and a player who fits it the other way round gets a block that
     * reads the bogeys and drives the windmill, which looks like nothing happening at all.
     */
    public static final DeferredHolder<Item, BlockItem> TRAIN_GEARBOX =
            ITEMS.register("train_gearbox", () -> new DescribedBlockItem(
                    ModBlocks.TRAIN_GEARBOX.get(), new Item.Properties()));

    /**
     * Point machine.
     *
     * <p>Described more carefully than most, because everything about it is invisible from the
     * model: it must stand within a few blocks of a SimuRail switch, it does nothing until it is
     * given a road, and "given a road" is a click rather than a redstone signal - SimuRail's own
     * redstone input is edge-triggered and lets go immediately, which is the opposite of what a
     * route needs.
     */
    public static final DeferredHolder<Item, BlockItem> POINT_MACHINE =
            ITEMS.register("point_machine", () -> new PointMachineItem(
                    ModBlocks.POINT_MACHINE.get(), new Item.Properties()));

    /**
     * Carriage plate. Described because its rules are not visible from the tablet: each plate gets
     * one serial that is unique for the save, empty hand opens the name editor, and a named name tag
     * sets the name directly. Fit it to a trailer so the ATC roster can tell which car it is.
     */
    public static final DeferredHolder<Item, BlockItem> VEHICLE_PLATE =
            ITEMS.register("vehicle_plate", () -> new DescribedBlockItem(
                    ModBlocks.VEHICLE_PLATE.get(), new Item.Properties()));

    private ModItems() {
    }
}

package com.echorbit.railwayengineering.logic;

import net.minecraft.nbt.CompoundTag;

/**
 * The "last train that passed" data: bogey style, axle count, axle load, this car and the whole train.
 *
 * <p>Shared by the trackside pot and the track-mounted pot, so neither has to reimplement the same NBT
 * layout. The data is computed on the server and written into the block entity, and stays there ready for
 * whatever reads it.
 *
 * <p>Nothing renders these values yet. Speed and weight readouts belong to the trackside information
 * display, which is not part of 1.0.0, so the Engineer's Goggles panel only reports the device's own state.
 * Measurement and storage are kept because that display is the intended consumer.
 */
public final class LoadSnapshot {
    private static final String TAG_STYLE = "load_style";
    private static final String TAG_AXLES = "load_axles";
    private static final String TAG_CAR_BOGEYS = "load_car_bogeys";
    private static final String TAG_CAR = "load_car";
    private static final String TAG_FLEET = "load_fleet";
    private static final String TAG_FLEET_CARS = "load_fleet_cars";
    private static final String TAG_BOGEY = "load_bogey";
    private static final String TAG_AXLE = "load_axle";

    private String styleId = "";
    private int axles;
    private int carBogeys;
    private double carMass = Double.NaN;
    private double fleetMass = Double.NaN;
    private int fleetCars;
    private double bogeyLoad = Double.NaN;
    private double axleLoad = Double.NaN;

    /**
     * Store one computation result.
     *
     * <p>{@code bogey()} may be null: unless "which bogey to focus on" is specified, {@link TrainLoad#ofCar}
     * only returns the car and train summaries, so the per-bogey and per-axle values have no data. The car and
     * fleet totals are still worth keeping in that case, so the whole snapshot cannot simply be dropped.
     */
    public void apply(TrainLoad.Report r) {
        if (r == null || !r.known()) {
            clear();
            return;
        }
        carBogeys = r.carBogeys();
        carMass = r.carMass();
        fleetMass = r.fleetMass();
        fleetCars = r.fleetCars();
        if (r.bogey() == null) {
            styleId = "";
            axles = 0;
            bogeyLoad = Double.NaN;
            axleLoad = Double.NaN;
            return;
        }
        styleId = r.bogey().info().styleId();
        axles = r.bogey().info().axles();
        bogeyLoad = r.bogey().load();
        axleLoad = r.axleLoad();
    }

    public void clear() {
        styleId = "";
        axles = 0;
        carBogeys = 0;
        carMass = Double.NaN;
        fleetMass = Double.NaN;
        fleetCars = 0;
        bogeyLoad = Double.NaN;
        axleLoad = Double.NaN;
    }

    public void write(CompoundTag tag) {
        tag.putString(TAG_STYLE, styleId);
        tag.putInt(TAG_AXLES, axles);
        tag.putInt(TAG_CAR_BOGEYS, carBogeys);
        tag.putDouble(TAG_CAR, carMass);
        tag.putDouble(TAG_FLEET, fleetMass);
        tag.putInt(TAG_FLEET_CARS, fleetCars);
        tag.putDouble(TAG_BOGEY, bogeyLoad);
        tag.putDouble(TAG_AXLE, axleLoad);
    }

    public void read(CompoundTag tag) {
        styleId = tag.getString(TAG_STYLE);
        axles = tag.getInt(TAG_AXLES);
        carBogeys = tag.getInt(TAG_CAR_BOGEYS);
        carMass = tag.contains(TAG_CAR) ? tag.getDouble(TAG_CAR) : Double.NaN;
        fleetMass = tag.contains(TAG_FLEET) ? tag.getDouble(TAG_FLEET) : Double.NaN;
        fleetCars = tag.getInt(TAG_FLEET_CARS);
        bogeyLoad = tag.contains(TAG_BOGEY) ? tag.getDouble(TAG_BOGEY) : Double.NaN;
        axleLoad = tag.contains(TAG_AXLE) ? tag.getDouble(TAG_AXLE) : Double.NaN;
    }
}

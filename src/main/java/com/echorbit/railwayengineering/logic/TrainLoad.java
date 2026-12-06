package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Car mass and bogey / axle load computation.
 *
 * <p><b>Where the data comes from (checked against the bytecode of Sable 2.0.6 and SimuRail 0.1.4)</b>
 * <ul>
 *   <li>Mass: {@code ServerSubLevel implements PhysicsPipelineBody}, and {@code getMassTracker()}
 *       returns a {@code MergedMassTracker} whose {@code update()} only sums "this sub-level itself
 *       plus the KinematicContraptions inside it" — it <b>does not merge in neighbouring cars</b>. So
 *       one sub-level's mass is "the mass of one car".</li>
 *   <li>Block mass: {@code PhysicsBlockPropertyHelper.getMass} reads
 *       {@code PhysicsBlockPropertyTypes.MASS} (1.0 by default, 0 for non-solid blocks). The value is
 *       Sable's internal mass unit, which is exactly the number Simulated prints as {@code kpg} in
 *       its contraption diagram — so it is reported verbatim, with no conversion.</li>
 *   <li>Centre of mass: {@code MassTracker.build} accumulates in sub-level local block coordinates,
 *       so {@code getCenterOfMass()} is in <b>sub-level local coordinates</b> and must go through
 *       {@code logicalPose().transformPosition()} to world space before the longitudinal projection.</li>
 *   <li>Bogey ownership: a physical bogey is a block entity inside the sub-level's {@code LevelPlot},
 *       and a bogey's own weight is the config value {@code bogeyPivotMass} (a fixed constant) — it
 *       must <b>not</b> be mistaken for the load it carries.</li>
 * </ul>
 *
 * <p><b>Load distribution</b>: the car is treated as a rigid beam and each bogey as an equally stiff
 * vertical support. A support displacement can only take the two rigid-body modes "translation plus
 * rotation about the transverse axis", so
 * <pre>
 *   w_i = k (δ + θ·s_i)         s_i = longitudinal coordinate of the support relative to the centre of mass
 *   Σ w_i = W                   Σ w_i·s_i = 0 (moments taken about the centre of mass)
 * </pre>
 * With two supports this degenerates to the lever rule {@code R1 = W·d2/L}; three or more supports is
 * what actually needs the system solved, and that is also the sensible approximation of the
 * statically indeterminate case. When a negative reaction appears (centre of mass outside the support
 * span) that support is dropped and the system solved again, at most n iterations.
 *
 * <p><b>What one axle carries</b>: the same definition the weighing standard uses — an axle load is the
 * load on one wheelset, i.e. the sum of its two wheel loads (TB/T 2782, {@code 机车车辆重量测定方法},
 * 7.2), and the vehicle mass is the sum of those axle loads (7.3a). A wheelset inside a bogie is taken
 * to carry its bogey's share divided by the bogey's axle count, which is what equal-stiffness primary
 * suspension gives. {@code carMass / carAxles} is the <i>average</i> axle load and matches an individual
 * axle only when the two bogey shares happen to be equal; the panel therefore reports the bogey on the
 * scale, not the average.
 */
public final class TrainLoad {
    /** The load on one bogey. */
    public record BogeyLoad(BlockEntity entity, SimuRailBridge.BogeyInfo info, double along, double load) {
    }

    /**
     * The result of one computation.
     *
     * @param carMass    mass of this car (mass units)
     * @param carBogeys  number of bogeys on this car
     * @param carAxles   total axle count of this car
     * @param fleetMass  mass of the whole train (every car coupled together)
     * @param fleetCars  number of cars in the train
     * @param bogey      the bogey that last passed this device (may be null)
     * @param axleLoad   axle load of that bogey (may be NaN)
     * @param axleAverage car mass divided by the car's axle count -- the mean axle load (may be NaN)
     * @param axleSpread worst axle's deviation from {@code axleAverage}, as a fraction of it (NaN when
     *                   the per-bogey split was not computed)
     */
    public record Report(double carMass, int carBogeys, int carAxles,
                         double fleetMass, int fleetCars,
                         BogeyLoad bogey, double axleLoad,
                         double axleAverage, double axleSpread) {
        public static final Report EMPTY = new Report(Double.NaN, 0, 0, Double.NaN, 0, null,
                Double.NaN, Double.NaN, Double.NaN);

        public boolean known() {
            return !Double.isNaN(carMass) && carMass > 0;
        }
    }

    /** Reused within one tick: dozens of devices watching the same train do not multiply the cost. */
    private static Level cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static Map<UUID, Report> cached = Map.of();

    private TrainLoad() {
    }

    /**
     * Compute the load on the car holding one bogey, plus the load of the whole train.
     *
     * @param ax,az track heading (direction of the track the device sits on, used to project support
     *              positions into a longitudinal coordinate)
     */
    public static Report of(Level level, BlockEntity bogey, double ax, double az) {
        if (level == null || bogey == null) {
            return Report.EMPTY;
        }
        UUID carId = null;
        for (SableBogeys.Bogey b : SableBogeys.all(level)) {
            if (b.entity() == bogey) {
                carId = b.subLevelId();
                break;
            }
        }
        if (carId == null) {
            return Report.EMPTY;
        }
        return ofCar(level, carId, bogey, ax, az);
    }

    /** Compute by car id; {@code focus} is the bogey to report separately and may be null. */
    public static Report ofCar(Level level, UUID carId, BlockEntity focus, double ax, double az) {
        Map<UUID, Report> all = snapshot(level);
        Report r = all.get(carId);
        if (r == null) {
            return Report.EMPTY;
        }
        if (focus == null) {
            return r;
        }
        // Per-bogey loads are computed once, only when needed (the panel shows this bogey / this axle)
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, carId);
        Object sub = bogeys.isEmpty() ? null : bogeys.get(0).subLevel();
        Vec3 com = SableBogeys.centerOfMassOf(sub);
        if (com == null) {
            return r;
        }
        double[] pos = new double[bogeys.size()];
        for (int i = 0; i < bogeys.size(); i++) {
            pos[i] = project(bogeys.get(i), com, ax, az);
        }
        double[] loads = distribute(pos, r.carMass());
        // Mean over axles is not "over bogeys": a car may carry a two-axle and a three-axle bogey, in
        // which case the mean is weighted by axle count. Σ(load) is the car mass, so the weighted mean
        // is exactly car mass / car axles.
        double average = r.carAxles() > 0 && r.carMass() > 0
                ? r.carMass() / r.carAxles() : Double.NaN;
        double spread = Double.NaN;
        if (!Double.isNaN(average)) {
            spread = 0;
            for (int i = 0; i < bogeys.size(); i++) {
                int axles = Math.max(1, SimuRailBridge.bogeyInfo(bogeys.get(i).entity()).axles());
                spread = Math.max(spread, Math.abs(loads[i] / axles - average) / average);
            }
        }
        for (int i = 0; i < bogeys.size(); i++) {
            if (bogeys.get(i).entity() != focus) {
                continue;
            }
            SimuRailBridge.BogeyInfo info = SimuRailBridge.bogeyInfo(focus);
            int axles = Math.max(1, info.axles());
            return new Report(r.carMass(), r.carBogeys(), r.carAxles(),
                    r.fleetMass(), r.fleetCars(),
                    new BogeyLoad(focus, info, pos[i], loads[i]),
                    loads[i] / axles, average, spread);
        }
        return r;
    }

    /** Load on every bogey of that sub-level (used when the panel lists them all). */
    public static List<BogeyLoad> bogeysOf(Level level, UUID carId, double ax, double az) {
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, carId);
        if (bogeys.isEmpty()) {
            return List.of();
        }
        Vec3 com = SableBogeys.centerOfMassOf(bogeys.get(0).subLevel());
        double mass = SableBogeys.massOf(bogeys.get(0).subLevel());
        if (com == null || Double.isNaN(mass)) {
            return List.of();
        }
        double[] pos = new double[bogeys.size()];
        for (int i = 0; i < bogeys.size(); i++) {
            pos[i] = project(bogeys.get(i), com, ax, az);
        }
        double[] loads = distribute(pos, mass);
        List<BogeyLoad> out = new ArrayList<>(bogeys.size());
        for (int i = 0; i < bogeys.size(); i++) {
            out.add(new BogeyLoad(bogeys.get(i).entity(),
                    SimuRailBridge.bogeyInfo(bogeys.get(i).entity()), pos[i], loads[i]));
        }
        return out;
    }

    // ------------------------------------------------------------ Internals

    private static Map<UUID, Report> snapshot(Level level) {
        long now = level.getGameTime();
        if (level == cachedLevel && now == cachedTick) {
            return cached;
        }
        Map<UUID, Double> massByCar = new HashMap<>();
        Map<UUID, Integer> bogeysByCar = new HashMap<>();
        Map<UUID, Integer> axlesByCar = new HashMap<>();
        for (SableBogeys.Bogey b : SableBogeys.all(level)) {
            UUID id = b.subLevelId();
            if (id == null) {
                continue;
            }
            bogeysByCar.merge(id, 1, Integer::sum);
            SimuRailBridge.BogeyInfo info = SimuRailBridge.bogeyInfo(b.entity());
            axlesByCar.merge(id, Math.max(1, info.axles()), Integer::sum);
            if (!massByCar.containsKey(id)) {
                massByCar.put(id, SableBogeys.massOf(b.subLevel()));
            }
        }

        // Coupler connected components: one train = one connected block
        Map<UUID, Set<UUID>> links = SableBogeys.couplerLinks(level);
        Map<UUID, Report> out = new HashMap<>();
        Set<UUID> visited = new HashSet<>();
        for (UUID start : massByCar.keySet()) {
            if (!visited.add(start)) {
                continue;
            }
            List<UUID> block = new ArrayList<>();
            List<UUID> stack = new ArrayList<>();
            stack.add(start);
            while (!stack.isEmpty()) {
                UUID cur = stack.remove(stack.size() - 1);
                block.add(cur);
                for (UUID next : links.getOrDefault(cur, Set.of())) {
                    if (visited.add(next)) {
                        stack.add(next);
                    }
                }
            }
            double fleet = 0;
            for (UUID id : block) {
                double m = massByCar.getOrDefault(id, Double.NaN);
                if (!Double.isNaN(m)) {
                    fleet += m;
                }
            }
            for (UUID id : block) {
                double m = massByCar.getOrDefault(id, Double.NaN);
                if (!massByCar.containsKey(id)) {
                    continue; // coupled to a block without bogeys, counted for total mass only
                }
                int axles = axlesByCar.getOrDefault(id, 0);
                // The mean needs no geometry, so it is known even when no bogey is being focused on;
                // the spread does, and stays NaN until a focus is asked for.
                double average = axles > 0 && !Double.isNaN(m) && m > 0 ? m / axles : Double.NaN;
                out.put(id, new Report(m,
                        bogeysByCar.getOrDefault(id, 0),
                        axles,
                        Double.isNaN(fleet) ? Double.NaN : fleet,
                        block.size(), null, Double.NaN, average, Double.NaN));
            }
        }
        cachedLevel = level;
        cachedTick = now;
        cached = out;
        return out;
    }

    /** Longitudinal coordinate of a bogey relative to the centre of mass (along the track). */
    private static double project(SableBogeys.Bogey b, Vec3 com, double ax, double az) {
        double len = Math.hypot(ax, az);
        if (len < 1.0E-6) {
            return 0;
        }
        return ((b.x() - com.x) * ax + (b.z() - com.z) * az) / len;
    }

    /**
     * Equal-stiffness support distribution. {@code pos} holds each support's longitudinal coordinate
     * relative to the centre of mass, so the zero-moment condition holds automatically.
     *
     * <p>A negative reaction (centre of mass outside the support span) means that support would be
     * lifted and is physically not in compression; it is dropped and the system solved again — which
     * is exactly what happens to a three-bogie car crossing a crest.
     */
    public static double[] distribute(double[] pos, double total) {
        int n = pos.length;
        double[] w = new double[n];
        if (n == 0 || !(total > 0)) {
            return w;
        }
        boolean[] active = new boolean[n];
        java.util.Arrays.fill(active, true);
        int remaining = n;
        for (int iter = 0; iter <= n; iter++) {
            if (remaining <= 0) {
                return w;
            }
            double s0 = 0, s1 = 0, s2 = 0;
            for (int i = 0; i < n; i++) {
                if (active[i]) {
                    s0 += 1;
                    s1 += pos[i];
                    s2 += pos[i] * pos[i];
                }
            }
            double det = s0 * s2 - s1 * s1;
            double delta;
            double theta;
            if (Math.abs(det) < 1.0E-9) {
                // All supports coincide (or there is only one), so an even split is correct
                delta = total / s0;
                theta = 0;
            } else {
                delta = total * s2 / det;
                theta = -total * s1 / det;
            }
            double worst = 0;
            int worstIdx = -1;
            for (int i = 0; i < n; i++) {
                w[i] = active[i] ? delta + theta * pos[i] : 0;
                if (active[i] && w[i] < worst) {
                    worst = w[i];
                    worstIdx = i;
                }
            }
            if (worstIdx < 0) {
                return w;
            }
            active[worstIdx] = false;
            remaining--;
        }
        return w;
    }
}

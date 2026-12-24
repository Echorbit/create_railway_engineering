package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.blockentity.VehiclePlateBlockEntity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The consist: every car coupled to this one, and every driver's desk in it.
 *
 * <p><b>What a consist is, and is not.</b> It is not a group of blocks with the same shape. Two
 * locomotives built from exactly the same blueprint are two locomotives; the only thing that makes
 * them one train is the couplers between them. Sable keeps cars as separate sub-levels joined by
 * {@code AutomaticCouplerBlockEntity} constraints, and {@link SableBogeys#couplerLinks} exposes that
 * graph, so the consist is a connected component of it - nothing about appearance, position or block
 * type enters the answer.
 *
 * <p><b>Why this has to be resolved on the server, per tick.</b> Coupling and uncoupling change the
 * answer at any moment, and both happen in the world rather than on the car. The graph is already
 * cached per tick by {@link SableBogeys}, so one resolution per car per tick costs a hash lookup; the
 * result is cached here as well, keyed by sub-level, because every desk in a car asks for the same
 * train.
 *
 * <p><b>The lead locomotive.</b> One desk drives the consist and the rest follow it. Which one is
 * the lead is a property of the machine, not of the coupling: each desk carries a flag saying it
 * would like to be the lead, and the consist resolves the flags. Exactly one flagged desk wins; when
 * none is flagged (a freshly built locomotive) the lowest locomotive number wins. When several are
 * flagged - two locomotives that were each a lead before they were coupled - the lowest number wins
 * and the losers are cleared, since keeping a stale claim would make the consist's answer depend on
 * which desk happened to tick first.
 *
 * <p>This mirrors the real rule rather than inventing one: a consist has one driver, and the other
 * engines are helpers that replicate what the lead's controller says.
 */
public final class Consist {

    /**
     * One resolved consist.
     *
     * @param subLevels every car in it, by sub-level id; empty for a desk standing in the world
     * @param cabs      every driver's desk in it, ordered by locomotive number then position
     * @param lead      the desk that drives it; never null - a lone desk is its own lead
     * @param cars      the car each desk stands on; empty for a desk standing in the world
     */
    /**
     * A carriage plate read off a car: its save-unique serial and the player's name for the car.
     *
     * <p>The number is the identity the save issued; the name is what people and the ATC roster
     * read. An unnamed plate is displayed by its number. The position is only kept to make the
     * choice deterministic when a car happens to carry more than one plate.
     */
    public record CarPlate(String number, String name, BlockPos pos) {

        /** What a panel prints: the chosen name, or the serial until one is given. */
        public String displayName() {
            return name == null || name.isEmpty() ? (number == null ? "" : number) : name;
        }
    }

    public record Info(Set<UUID> subLevels, List<DriverCabBlockEntity> cabs,
                       DriverCabBlockEntity lead, Map<DriverCabBlockEntity, UUID> cars,
                       Map<UUID, CarPlate> plates) {

        /** The carriage plate fitted to this car, or null when it carries none. */
        public CarPlate plateOf(UUID car) {
            return car == null ? null : plates.get(car);
        }

        /**
         * How many <b>locomotives</b> are under this one driver.
         *
         * <p>Not the number of desks: a double-ended engine carries two of them on one car, and
         * counting desks made a single locomotive report itself as a two-engine consist.
         */
        public int size() {
            if (cars.isEmpty()) {
                return Math.max(1, cabs.size());
            }
            return Math.max(1, new HashSet<>(cars.values()).size());
        }

        /** The lead's locomotive number, or empty while it has not been allocated yet. */
        public String leadNumber() {
            return lead == null ? "" : lead.displayName();
        }

        /** Whether this desk is the one driving. */
        public boolean isLead(DriverCabBlockEntity cab) {
            return lead == cab;
        }

        /**
         * Whether this desk is on the locomotive that drives.
         *
         * <p>This, not {@link #isLead}, is the question the panel asks. A double-ended engine has
         * one desk at each end of the <i>same</i> machine; the end without the handles is not a
         * second locomotive and must not be reported as a helper of itself.
         */
        public boolean onLeadLocomotive(DriverCabBlockEntity cab) {
            if (lead == null) {
                return false;
            }
            UUID mine = cars.get(cab);
            if (mine == null) {
                // Not on a car: there is nothing to share a machine with.
                return lead == cab;
            }
            return mine.equals(cars.get(lead));
        }

        /**
         * Whether this desk should be reported as a helper.
         *
         * <p>A lone desk is not a helper of itself, and neither is the other end of the same
         * locomotive: with one engine in the consist there is nothing to be subordinate to, and
         * labelling it "controlled by L000001" when it <i>is</i> L000001 would be circular.
         */
        public boolean isHelper(DriverCabBlockEntity cab) {
            return lead != null && !onLeadLocomotive(cab);
        }

        /**
         * One desk per locomotive: the Ⅰ end's, or the only desk there is.
         *
         * <p><b>Why one per machine and not every desk.</b> Traction is a property of a locomotive,
         * not of a cab. A double-ended engine carries two desks on one machine and one gearbox
         * between them, so listing both would ask the same gearbox to answer twice - once per end -
         * and the answer that arrived last would win. This is the list anything about power, or
         * about a machine being switched in or out, is counted over.
         */
        public List<DriverCabBlockEntity> engines() {
            if (cars.isEmpty()) {
                return cabs;
            }
            Map<UUID, DriverCabBlockEntity> byCar = new java.util.LinkedHashMap<>();
            for (DriverCabBlockEntity cab : cabs) {
                UUID car = cars.get(cab);
                if (car == null) {
                    continue;
                }
                DriverCabBlockEntity seen = byCar.get(car);
                if (seen == null || rank(cab) < rank(seen)) {
                    byCar.put(car, cab);
                }
            }
            return List.copyOf(byCar.values());
        }

        /** Which desk represents the locomotive this one stands on. */
        public DriverCabBlockEntity engineOf(DriverCabBlockEntity cab) {
            if (cab == null || cars.isEmpty()) {
                return cab;
            }
            UUID car = cars.get(cab);
            if (car == null) {
                return cab;
            }
            for (DriverCabBlockEntity engine : engines()) {
                if (car.equals(cars.get(engine))) {
                    return engine;
                }
            }
            return cab;
        }

        /** The Ⅰ end outranks the Ⅱ end when both are present; an unnumbered end comes last. */
        private static int rank(DriverCabBlockEntity cab) {
            return cab.endIndex() == 1 ? 0 : 1;
        }
    }

    private static final Comparator<DriverCabBlockEntity> BY_NUMBER =
            Comparator.comparing(DriverCabBlockEntity::cabNumber,
                            Comparator.nullsFirst(Comparator.naturalOrder()))
                    .thenComparing(cab -> cab.getBlockPos().asLong());

    /** Resolved consists for one tick, keyed by the sub-level the asking desk is in. */
    private static Map<UUID, Info> cache = Map.of();
    private static Level cacheLevel;
    private static long cacheTick = Long.MIN_VALUE;

    private Consist() {
    }

    /**
     * Forget the answer computed for this tick.
     *
     * <p>The cache is keyed by tick because coupling cannot change twice within one. A claim can:
     * taking the train over writes the claim, and the very next question - the panel redrawing, the
     * unit answering the player who just pressed it - must see the new driver rather than the answer
     * worked out before the press. Callers that move the authority call this.
     */
    public static void invalidate() {
        cache = Map.of();
        cacheLevel = null;
        cacheTick = Long.MIN_VALUE;
    }

    /**
     * The consist this desk belongs to.
     *
     * <p>A desk standing beside the track rather than on a car is its own consist: there is no
     * sub-level to walk from, so the honest answer is "one desk, and it drives itself".
     */
    public static Info of(Level level, DriverCabBlockEntity self) {
        if (level == null || self == null) {
            return lone(self);
        }
        UUID mine = SableBogeys.subLevelOf(level, self);
        if (mine == null) {
            // Not on a car. There is no graph to walk and no coupling to respect.
            return lone(self);
        }
        long now = level.getGameTime();
        if (level != cacheLevel || now != cacheTick) {
            cache = new HashMap<>();
            cacheLevel = level;
            cacheTick = now;
        }
        Info known = cache.get(mine);
        if (known != null) {
            return known;
        }
        Info resolved = build(level, mine, self);
        cache.put(mine, resolved);
        return resolved;
    }

    private static Info lone(DriverCabBlockEntity self) {
        return new Info(Set.of(), self == null ? List.of() : List.of(self), self, Map.of(),
                Map.of());
    }

    private static Info build(Level level, UUID mine, DriverCabBlockEntity self) {
        Map<UUID, Set<UUID>> links = SableBogeys.couplerLinks(level);

        // Breadth-first across the coupler graph. A car with no couplers yields just itself, which
        // is the correct answer for a shunting engine working alone.
        Set<UUID> group = new LinkedHashSet<>();
        List<UUID> queue = new ArrayList<>();
        queue.add(mine);
        group.add(mine);
        for (int i = 0; i < queue.size(); i++) {
            Set<UUID> next = links.get(queue.get(i));
            if (next == null) {
                continue;
            }
            for (UUID other : next) {
                if (group.add(other)) {
                    queue.add(other);
                }
            }
        }

        List<DriverCabBlockEntity> cabs = new ArrayList<>();
        Map<DriverCabBlockEntity, UUID> cars = new HashMap<>();
        for (UUID car : group) {
            for (BlockEntity be : SableBogeys.cabsIn(level, car)) {
                if (be instanceof DriverCabBlockEntity cab && !cab.isRemoved()) {
                    cabs.add(cab);
                    cars.put(cab, car);
                }
            }
        }
        // The graph walk may not reach this desk if the sub-level map did not list it yet (the first
        // tick after placement); never return a consist that does not contain the asker.
        if (!cabs.contains(self)) {
            cabs.add(self);
            cars.put(self, mine);
        }
        cabs.sort(BY_NUMBER);

        // Carriage plates: all plates on one car share a single identity from VehicleNumbers, so
        // whichever plate is read gives the same serial and name. The lowest position is still
        // chosen to make the reported position deterministic when a car carries several plates.
        Map<UUID, CarPlate> plates = new HashMap<>();
        Map<UUID, Map<BlockPos, BlockEntity>> byCar = SableBogeys.blocksBySubLevel(level);
        for (UUID car : group) {
            Map<BlockPos, BlockEntity> blocks = byCar.get(car);
            if (blocks == null) {
                continue;
            }
            BlockPos bestPos = null;
            String bestNumber = "";
            String bestName = "";
            for (Map.Entry<BlockPos, BlockEntity> entry : blocks.entrySet()) {
                if (!(entry.getValue() instanceof VehiclePlateBlockEntity plate)
                        || plate.isRemoved()) {
                    continue;
                }
                if (bestPos == null || entry.getKey().asLong() < bestPos.asLong()) {
                    bestPos = entry.getKey();
                    bestNumber = plate.plateNumber();
                    bestName = plate.carName();
                }
            }
            if (bestPos != null) {
                plates.put(car, new CarPlate(bestNumber, bestName, bestPos.immutable()));
            }
        }

        return new Info(Set.copyOf(group), List.copyOf(cabs), pickLead(cabs, cars),
                Map.copyOf(cars), Map.copyOf(plates));
    }

    /**
     * Which of these desks drives.
     *
     * <p><b>Claims belong to locomotives, not to desks.</b> The two ends of one engine are one
     * machine, so a claim on either end is that locomotive claiming - grouping first is also what
     * stops a twin-desk engine from counting as two claimants and thereby handing its own consist
     * to the next lowest number. One claimed locomotive wins outright; several resolve to the
     * lowest numbered one, because a deterministic answer that both ends compute identically is
     * worth more than honouring the claim of whichever desk happened to tick first. No claim at all
     * - a locomotive that has just been built, or one whose claim was cleared when it was coupled
     * into somebody else's train - resolves the same way, so the consist always has a driver.
     *
     * <p>Within the winning locomotive the end that holds the reverser answers. That is what makes
     * a change of ends work: the authority moves to the other desk, and the resolution moves with
     * it instead of leaving both ends locked.
     */
    private static DriverCabBlockEntity pickLead(List<DriverCabBlockEntity> cabs,
                                                 Map<DriverCabBlockEntity, UUID> cars) {
        if (cabs.isEmpty()) {
            return null;
        }
        java.util.LinkedHashMap<Object, List<DriverCabBlockEntity>> groups =
                new java.util.LinkedHashMap<>();
        for (DriverCabBlockEntity cab : cabs) {
            UUID car = cars.get(cab);
            groups.computeIfAbsent(car == null ? cab : car, key -> new ArrayList<>()).add(cab);
        }
        // Insertion order is the sorted order, so the first group that claims is the lowest
        // numbered locomotive that claims - the old tie-break, now applied per engine.
        Object winner = null;
        for (Map.Entry<Object, List<DriverCabBlockEntity>> entry : groups.entrySet()) {
            for (DriverCabBlockEntity cab : entry.getValue()) {
                if (cab.claimsLead()) {
                    winner = entry.getKey();
                    break;
                }
            }
            if (winner != null) {
                break;
            }
        }
        if (winner == null) {
            winner = groups.keySet().iterator().next();
        }
        List<DriverCabBlockEntity> group = groups.get(winner);
        for (DriverCabBlockEntity cab : group) {
            if (cab.isActiveEnd()) {
                return cab;
            }
        }
        return group.get(0);
    }

    /**
     * Every desk of every car in the consist, whether or not it is loaded.
     *
     * <p>Only loaded cars are visible; a consist whose far end is in an unloaded chunk is reported
     * short. That is not a defect to work around - a train with cars nobody can see also has no
     * bogeys to drive, so the short answer is the one that matters.
     */
    public static List<DriverCabBlockEntity> cabsOf(Level level, DriverCabBlockEntity self) {
        Info info = of(level, self);
        return info.cabs().isEmpty() ? Collections.singletonList(self) : info.cabs();
    }

    /** Every car id in the consist; used by the probe command and by dispatch work later. */
    public static Set<UUID> carsOf(Level level, DriverCabBlockEntity self) {
        return new HashSet<>(of(level, self).subLevels());
    }

    /**
     * The cars of this train in order, front to back.
     *
     * <p><b>Front is measured from the lead's own viewpoint.</b> The end a driver looks out of is
     * the direction the train goes, so "front" is that way and the list reads the way the driver
     * would walk it - out of the window to the far end. It also means a lead coupled in the middle
     * of its train, which is what a banker is, appears in the middle of the list rather than being
     * forced to one end: the cars ahead of it really are ahead of it, and hiding that would be a
     * worse lie than an unexpected row number.
     *
     * <p><b>Order along the rails, not across the map.</b> Projection onto one axis is enough to
     * decide which end of a straight train a car is at, and wrong the moment the train curves back
     * on itself - a yard lead doubled over can put the last car at the same projection as the
     * third. So projection only picks where to start; the list is then walked car by car through
     * the coupling graph, always taking the unvisited car that stands furthest forward. Every step
     * is therefore a real coupling, and the answer follows the train round every curve.
     *
     * <p><b>No facing, no argument:</b> an engine whose facings cannot be resolved from its bogeys
     * gives no answer, and the order falls back to starting at the lead and working away from it.
     * The list is still a chain; only the choice of which end is "front" is a guess, and it is the
     * guess that puts the lead first.
     */
    public static List<UUID> orderedCars(Level level, Info info) {
        List<UUID> all = new ArrayList<>(info.subLevels());
        // The graph walk never reached some car, or Sable did not answer at all: an order is still
        // expected, so fall back to a stable one rather than to the set's own hash order.
        all.sort(Comparator.comparing(UUID::toString));
        if (level == null || all.size() < 2) {
            return all;
        }
        Map<UUID, double[]> centres = new HashMap<>();
        for (UUID car : all) {
            double[] centre = centreOf(level, car);
            if (centre != null) {
                centres.put(car, centre);
            }
        }
        UUID leadCar = info.lead() == null ? null : info.cars().get(info.lead());
        double[] forward = info.lead() == null ? null : info.lead().worldFacing(level);
        if (forward == null) {
            forward = awayFrom(leadCar, centres);
        }
        if (forward == null) {
            return all;
        }
        final double faceX = forward[0];
        final double faceZ = forward[1];
        Map<UUID, Double> along = new HashMap<>();
        for (UUID car : all) {
            double[] centre = centres.get(car);
            along.put(car, centre == null
                    ? Double.NEGATIVE_INFINITY : centre[0] * faceX + centre[1] * faceZ);
        }
        Map<UUID, Set<UUID>> links = SableBogeys.couplerLinks(level);
        // Bracketed before a mast is attached. A locomotive that is the front of its train is the
        // front whatever the desk's facing says: one end of the rake is the head, and a desk cannot
        // vouch for which. Reading the coupling graph instead of the block's facing is the same
        // reasoning as the rest of this class - the couplers are what the train is.
        boolean leadAtEnd = leadAtEnd(links, info, leadCar);
        List<UUID> ordered = new ArrayList<>(all.size());
        Set<UUID> seen = new HashSet<>();
        boolean anchorPending = leadAtEnd && leadCar != null;
        while (ordered.size() < all.size()) {
            UUID start;
            if (anchorPending) {
                // The lead's end is the head of the train, whatever the desk faces. From here the
                // walk follows the couplers and cannot start at the wrong end.
                anchorPending = false;
                start = leadCar;
            } else {
                start = null;
                for (UUID car : all) {
                    if (!seen.contains(car) && (start == null || along.get(car) > along.get(start))) {
                        start = car;
                    }
                }
                if (start == null) {
                    break;
                }
            }
            UUID at = start;
            while (at != null && seen.add(at)) {
                ordered.add(at);
                UUID next = null;
                for (UUID neighbour : links.getOrDefault(at, Set.of())) {
                    if (seen.contains(neighbour) || !info.subLevels().contains(neighbour)) {
                        continue;
                    }
                    if (next == null || along.get(neighbour) > along.get(next)) {
                        next = neighbour;
                    }
                }
                at = next;
            }
        }
        return ordered;
    }

    /**
     * Whether the lead locomotive stands at one end of its rake.
     *
     * <p><b>Why this is asked of the couplers and not of the desk.</b> The order this class returns is
     * the marshalling order of a real train: number one is the engine's end and the tail is last,
     * which is what a yard reads off a train list. The head of a train in traction is where the lead
     * is, so when the lead has at most one car coupled to it there is nothing to decide and no facing
     * to trust - it is the front by construction. Only a lead in the middle of its rake needs the
     * desk's own facing, and that is the case this returns false for.
     */
    private static boolean leadAtEnd(Map<UUID, Set<UUID>> links, Info info, UUID leadCar) {
        if (leadCar == null) {
            return false;
        }
        int joined = 0;
        for (UUID other : links.getOrDefault(leadCar, Set.of())) {
            if (info.subLevels().contains(other)) {
                joined++;
            }
        }
        return joined <= 1;
    }

    /** Middle of a car's bogeys, in world blocks; null for a car with no bogeys anybody can see. */
    private static double[] centreOf(Level level, UUID car) {
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, car);
        if (bogeys.isEmpty()) {
            return null;
        }
        double x = 0;
        double z = 0;
        for (SableBogeys.Bogey bogey : bogeys) {
            x += bogey.x();
            z += bogey.z();
        }
        return new double[]{x / bogeys.size(), z / bogeys.size()};
    }

    /**
     * A substitute "forward" when the lead's facing cannot be resolved: from the car furthest away,
     * back through the lead.
     *
     * <p>It puts the lead at the front of the list, which is where a reader expects to find it, and
     * it is derived rather than arbitrary - the axis of the train is the one thing a list without a
     * facing can still measure.
     */
    private static double[] awayFrom(UUID leadCar, Map<UUID, double[]> centres) {
        double[] here = leadCar == null ? null : centres.get(leadCar);
        if (here == null) {
            return null;
        }
        double[] far = null;
        double best = -1;
        for (double[] centre : centres.values()) {
            double dx = centre[0] - here[0];
            double dz = centre[1] - here[1];
            double span = dx * dx + dz * dz;
            if (span > best) {
                best = span;
                far = centre;
            }
        }
        if (far == null || best < 0.25) {
            return null;
        }
        double dx = here[0] - far[0];
        double dz = here[1] - far[1];
        double length = Math.sqrt(dx * dx + dz * dz);
        return new double[]{dx / length, dz / length};
    }

    /** Local position of a desk, for ordering two ends of one locomotive. */
    public static BlockPos posOf(DriverCabBlockEntity cab) {
        return cab.getBlockPos();
    }
}

package com.echorbit.railwayengineering.logic.rail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A train's last half minute, kept while it is driving itself.
 *
 * <p><b>Why a record and not a readout.</b> A train that leaves its line does so at a place and a
 * moment, and by the time anybody standing beside it has opened a panel the moment has gone: the
 * controller has already stopped, the handles are already at the brake, and the only thing left to
 * look at is a train standing on rails that look perfectly ordinary. What is needed is what was
 * true twenty ticks before that, and nothing in the world remembers it.
 *
 * <p><b>Fixed size, no allocation per tick.</b> Six hundred samples is half a minute at twenty
 * ticks a second, which is several times the length of the longest thing that can go wrong on this
 * railway - a switch approached at line speed is decided in three seconds. The ring is written
 * rather than grown: a run is a per-tick hot path, and a list that appended for an hour would be a
 * leak with a plausible excuse.
 *
 * <p><b>Events beside the samples.</b> A table of numbers says where a train was; it does not say
 * that the road closed at t=8412 with the switch at (12, 64, -30) reporting left when the plan wanted
 * straight. Those moments are written as lines of their own, in the same order the samples were
 * taken, so that reading the file is reading the run.
 */
public final class RunLog {

    /**
     * One tick of the run.
     *
     * @param tick       game time the sample was taken at
     * @param along      mileage along the plan, blocks
     * @param off        distance from the plan, blocks
     * @param speed      measured speed, blocks per second
     * @param target     speed the controller asked for, blocks per second
     * @param power      throttle position commanded, 0..1
     * @param brake      brake position commanded, 0..1
     * @param reverser   reverser position commanded
     * @param mode       the controller's {@link AutoPilot.Mode}, as an ordinal
     * @param road       whether the point machines ahead agreed with the plan
     * @param route      the route state, as the unit numbers it
     * @param blockAhead distance to the next block this train may not enter, blocks
     * @param switches   machines the plan passes within the braking horizon
     * @param against    how many of those are set against it
     */
    public record Sample(long tick, double along, double off, double speed, double target,
                         double power, double brake, int reverser, int mode, boolean road,
                         int route, double blockAhead, int switches, int against,
                         double x, double z) {
    }

    /** Half a minute at twenty ticks a second. */
    private static final int CAPACITY = 600;

    /** How many notes are kept; a run that produces more than this has a problem of its own. */
    private static final int NOTES = 240;

    /** A note, with the tick it happened at, so the file can be read in one order. */
    private record Note(long tick, String text) {
    }

    private final Sample[] ring = new Sample[CAPACITY];
    private final List<Note> notes = new ArrayList<>();
    private final List<String> header = new ArrayList<>();
    private int head;
    private int size;
    private long started;

    /** Start a fresh record, with the lines a reader needs before the numbers mean anything. */
    public void begin(List<String> description, long tick) {
        head = 0;
        size = 0;
        started = tick;
        notes.clear();
        header.clear();
        header.addAll(description);
    }

    /** Whether the record has been told what it is a record of. */
    public boolean described() {
        return !header.isEmpty();
    }

    /** Add a tick. Older samples are overwritten once the ring is full. */
    public void add(Sample sample) {
        ring[head] = sample;
        head = (head + 1) % CAPACITY;
        if (size < CAPACITY) {
            size++;
        }
    }

    /**
     * Note something the samples cannot express - a command that was given, a state that changed.
     *
     * <p>Written into the same list as the samples are read from, so the two stay in step. A note
     * added for every tick would be a second table of numbers; a note is for the moments a reader
     * would otherwise have to infer.
     */
    public void note(long tick, String text) {
        if (notes.size() < NOTES) {
            notes.add(new Note(tick, "note t=" + tick + " +" + (tick - started) + "t  " + text));
        }
    }

    public int size() {
        return size;
    }

    /** The samples in the order they were taken, oldest first. */
    public List<Sample> samples() {
        List<Sample> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Sample sample = ring[(head - size + i + CAPACITY) % CAPACITY];
            if (sample != null) {
                out.add(sample);
            }
        }
        return out;
    }

    /** The notes taken during the record, as text. */
    public List<String> notes() {
        List<String> out = new ArrayList<>(notes.size());
        for (Note note : notes) {
            out.add(note.text());
        }
        return List.copyOf(out);
    }

    /**
     * Write the record out.
     *
     * <p>Plain text on purpose: it is read by a person looking for one line, and grep-able by one
     * looking for a switch's coordinates. Numbers are written with a fixed number of decimals so
     * that two records of the same failure line up column for column.
     *
     * @param directory where to write; created if it does not exist
     * @param slug      a short name for the file, already free of characters a path dislikes
     * @return the file written
     */
    public Path write(Path directory, String slug) throws IOException {
        Files.createDirectories(directory);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path file = directory.resolve(slug + "-" + stamp + ".log");
        StringBuilder text = new StringBuilder(64 * 1024);
        text.append("# create_railway_engineering run record\n");
        for (String line : header) {
            text.append("# ").append(line).append('\n');
        }
        text.append("# t along off speed target power brake rev mode road routeState"
                + " blockAhead switches/against x z\n");
        text.append("# routeState 0 none 1 held 2 blocked; blockAhead inf = no block ahead of"
                + " the train\n");
        // Notes and samples interleaved by tick: the file is the run, read downwards, and a note
        // that had drifted to the top of the file would describe a moment the reader has not
        // reached yet.
        int next = 0;
        for (Sample sample : samples()) {
            while (next < notes.size() && notes.get(next).tick() <= sample.tick()) {
                text.append(notes.get(next).text()).append('\n');
                next++;
            }
            text.append(String.format(Locale.ROOT,
                    "%d %.2f %.2f %.2f %.2f %.2f %.2f %d %s %s %d %s %d/%d %.2f %.2f%n",
                    sample.tick(), sample.along(), sample.off(), sample.speed(), sample.target(),
                    sample.power(), sample.brake(), sample.reverser(),
                    AutoPilot.Mode.values()[Math.max(0, Math.min(sample.mode(),
                            AutoPilot.Mode.values().length - 1))],
                    sample.road() ? "open" : "closed", sample.route(), blocks(sample.blockAhead()),
                    sample.switches(), sample.against(), sample.x(), sample.z()));
        }
        while (next < notes.size()) {
            text.append(notes.get(next).text()).append('\n');
            next++;
        }
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
        return file;
    }

    /** One line describing the tail of the record, for a command that has no file reader. */
    public String tail() {
        List<Sample> all = samples();
        if (all.isEmpty()) {
            return "no samples";
        }
        Sample last = all.get(all.size() - 1);
        double worst = 0;
        for (Sample sample : all) {
            worst = Math.max(worst, sample.off());
        }
        return String.format(Locale.ROOT,
                "%d samples (%.1fs), worst off=%.2f, last: off=%.2f speed=%.2f "
                        + "target=%.2f power=%.2f brake=%.2f mode=%s road=%s route=%d blk=%s",
                all.size(), all.size() / 20.0, worst, last.off(), last.speed(), last.target(),
                last.power(), last.brake(), AutoPilot.Mode.values()[last.mode()],
                last.road() ? "open" : "closed", last.route(), blocks(last.blockAhead()));
    }

    /**
     * A distance that may not exist, as text.
     *
     * <p>{@link Double#MAX_VALUE} is how this code says "no such block", and it is not a distance:
     * printed with a format specifier it becomes a three hundred digit number that pushes every
     * other column off the line and tells the reader nothing. The sentinel is written as what it
     * means.
     */
    private static String blocks(double value) {
        return value >= 1.0e6 ? "inf" : String.format(Locale.ROOT, "%.1f", value);
    }
}

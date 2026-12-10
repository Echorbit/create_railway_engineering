package com.echorbit.railwayengineering.logic.rail;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * A run written to disk while it is happening.
 *
 * <p><b>Why this is not {@link RunLog}.</b> The ring is the last half minute of a run, kept in
 * memory and written out only when the run ends badly. That is the right shape for "the train just
 * stopped, what happened?", and the wrong shape for everything a person asks the next morning: why
 * the button did nothing, why the train sat at the platform for two minutes, why a run ended at the
 * first switch and left no file at all. A ring that is only flushed on a fault has no evidence for
 * a run that never started, and a run that never started is the most common report of all.
 *
 * <p><b>One file per run, one line per sample.</b> Appending to one growing file per unit would mix
 * yesterday's journey with today's and make a reader find the seam by eye. The file is named after
 * the unit and the moment it was opened, so a run is a file and a fault is the last file.
 *
 * <p><b>Buffered, flushed on events.</b> Samples go through a buffer and are flushed every twenty
 * lines - a crash loses at most a second of them. Events (a mode change, a road closing, a switch
 * being passed) are flushed at once, because those are the lines that explain a crash.
 *
 * <p><b>Bounded, and says so.</b> A train left running overnight must not fill a disk. At the cap
 * the file writes one last line and stops taking samples; the file itself stays, up to the end of
 * the run, so a reader is never handed a truncated run with no indication that it was truncated.
 */
public final class RunFile {

    /** Where run logs go, under the game directory. Same place as the records. */
    public static final String DIR = "logs/create_railway_engineering";

    /** How large a single run log may grow before it stops taking samples. */
    private static final long MAX_BYTES = 16L << 20;

    /** Lines buffered before a flush. A crash because of this loses under a second of samples. */
    private static final int FLUSH_LINES = 20;

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

    /**
     * Whether run logs are written at all.
     *
     * <p>On by default: the whole point of the file is that it exists for the run that went wrong,
     * and nobody knows in advance which run that is. Off is for a server that has measured the
     * writes and does not want them; the command can switch it either way without a restart.
     */
    private static volatile boolean enabled = true;

    public static boolean enabled() {
        return enabled;
    }

    public static boolean setEnabled(boolean on) {
        enabled = on;
        return enabled;
    }

    private Path path;
    private BufferedWriter out;
    private long written;
    private int sinceFlush;

    /** The file this object wrote last, whether or not it is still open. */
    public Path path() {
        return path;
    }

    public boolean opened() {
        return out != null;
    }

    /**
     * Start a file for a run, with the lines a reader needs before the numbers mean anything.
     *
     * @return whether a file was opened; false when logging is off or the disk refused
     */
    public boolean open(Path directory, String slug, List<String> header) {
        close("superseded");
        if (!enabled) {
            return false;
        }
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(slug + "-"
                    + LocalDateTime.now().format(STAMP) + ".log");
            out = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            path = file;
            written = 0;
            sinceFlush = 0;
            write("# create_railway_engineering automatic run log");
            for (String line : header) {
                write("# " + line);
            }
            write("# t mode hold along remain off speed target"
                    + " cmd(p/b/r) cab(p/b/r) engine road route blk sw/against x z");
            write("# mode = AutoPilot.Mode; hold = NONE|POINTS|TURNOUT|ROUTE|SECTION;"
                    + " engine = 0 run 1 idle 2 stop; road = open|closed;"
                    + " route = 0 none 1 held 2 refused; blk = inf when no block ahead");
            flush();
            return true;
        } catch (IOException | RuntimeException failed) {
            close("could not open: " + failed);
            return false;
        }
    }

    /**
     * Append a sample or a note.
     *
     * <p>The caller decides how often; this class only decides when the bytes reach the disk.
     */
    public void line(String text) {
        if (out == null) {
            return;
        }
        // <b>The cap is checked before the write, not after.</b> A file closed by a check that runs
        // after the line has been appended keeps growing by one line per sample while claiming to
        // have stopped, and the "it stopped" line appears only when the run ends.
        if (written >= MAX_BYTES) {
            write("# log reached " + MAX_BYTES + " bytes; samples from here on are dropped");
            flush();
            try {
                out.close();
            } catch (IOException ignored) {
                // The file is already the size it was meant to be; nothing to report.
            }
            out = null;
            return;
        }
        write(text);
        if (++sinceFlush >= FLUSH_LINES) {
            flush();
        }
    }

    /** A line that must survive a crash on the next tick: written and flushed at once. */
    public void event(String text) {
        line(text);
        flush();
    }

    public void flush() {
        if (out == null) {
            return;
        }
        try {
            out.flush();
            sinceFlush = 0;
        } catch (IOException failed) {
            out = null;
        }
    }

    /** End the file, naming why the run ended. */
    public void close(String reason) {
        if (out == null) {
            return;
        }
        try {
            write("# end " + reason + "  bytes=" + written);
            out.flush();
            out.close();
        } catch (IOException ignored) {
            // The reason is the diagnostic; a disk that refused it cannot be told either.
        }
        out = null;
    }

    private void write(String text) {
        try {
            out.write(text);
            out.write('\n');
            written += text.length() + 1;
        } catch (IOException failed) {
            out = null;
        }
    }

    /**
     * Note that a start was refused, beside the unit's own files.
     *
     * <p><b>The refusal is the run that left no trace.</b> Pressing the button and getting nothing is
     * answered by one line on the panel that nobody has open an hour later, and by nothing at all in
     * the world. Kept in one file per unit, appended, because the interesting thing about a refusal
     * is usually that it happened twenty times in a row.
     *
     * @param directory where to write
     * @param unit      the unit's position, used as the file's name
     * @param reason    what the start answered
     */
    public static void refused(Path directory, String unit, String train, String reason) {
        if (!enabled) {
            return;
        }
        try {
            Files.createDirectories(directory);
            Path file = directory.resolve(unit + "-refused.log");
            // A refusal is one line; a file of them that nobody has read for a month is still
            // small. The cap keeps a stuck button from being the only thing on the disk.
            if (Files.exists(file) && Files.size(file) > (1L << 20)) {
                Files.delete(file);
            }
            String line = String.format(Locale.ROOT, "%s  train %s  refused %s%n",
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",
                            Locale.ROOT)), train, reason);
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ignored) {
            // A refusal that cannot be written is still a refusal; nothing here may throw into the
            // command or the tick that asked.
        }
    }
}

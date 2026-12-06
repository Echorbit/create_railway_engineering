package com.echorbit.railwayengineering.logic.channel;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import java.lang.reflect.Method;
import net.neoforged.fml.ModList;

/**
 * Makes a {@link ChannelPort}, using AFN when it is installed and a no-op port when it is not.
 *
 * <p>This class is deliberately ignorant of AFN's types. The adapter that does know them
 * ({@code compat.afn.AfnChannelPort}) is reached by name, and any failure on the way — mod absent,
 * class missing, an older AFN without the channel API, a linkage error from a signature that moved —
 * degrades to {@link ChannelPort#NONE} instead of taking the block entity down with it. That is the
 * whole point of the indirection: a mod that is optional cannot be allowed to break the loading of
 * the blocks that merely *may* use it.
 *
 * <p>The lookup happens once per JVM (the result is cached), and {@link #available()} is answered
 * from the mod list before any reflection is attempted.
 */
public final class ChannelPorts {

    /** Only this class names AFN. Kept in sync with the adapter's package by hand. */
    private static final String ADAPTER = "com.echorbit.railwayengineering.compat.afn.AfnChannelPort";

    /** {@code null} until asked: AFN installed or not. */
    private static Boolean loaded;
    /** Whether the failure has been logged already; the bus would otherwise repeat it per device. */
    private static boolean warned;

    /** A port that transmits: measuring sections only ever send. */
    public static ChannelPort sender(String channel) {
        return create(true, channel);
    }

    /** A port that receives: the controlled retarder only ever listens. */
    public static ChannelPort receiver(String channel) {
        return create(false, channel);
    }

    /** Whether AFN is installed and its channel API answered. */
    public static boolean available() {
        if (loaded == null) {
            loaded = ModList.get() != null && ModList.get().isLoaded("create_afn");
        }
        return loaded;
    }

    private static ChannelPort create(boolean sending, String channel) {
        if (!available()) {
            return ChannelPort.NONE;
        }
        try {
            Class<?> adapter = Class.forName(ADAPTER);
            Method factory = adapter.getMethod("create", boolean.class, String.class);
            Object port = factory.invoke(null, sending, channel);
            return port instanceof ChannelPort typed ? typed : ChannelPort.NONE;
        } catch (ReflectiveOperationException | LinkageError e) {
            // An AFN build without the channel API (or one whose API moved) is not an error the
            // player can act on: the blocks keep working over Create's network, they just stay
            // 0-15. Say so once in the log so it is diagnosable, then stop asking.
            loaded = false;
            if (!warned) {
                warned = true;
                CreateRailwayEngineering.LOGGER.warn(
                        "AFN is installed but its channel API could not be used ({}); "
                                + "measuring sections and controlled retarders fall back to "
                                + "Create's redstone link only", e.toString());
            }
            return ChannelPort.NONE;
        }
    }

    private ChannelPorts() {
    }
}

package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Turn a bogey style id into a localisable name.
 *
 * <p>Create's {@code AllBogeyStyles.BOGEY_STYLES} is a {@code Map<ResourceLocation, BogeyStyle>} whose entries
 * carry {@code displayName} (a translatable Component the client renders in the current language). That class is
 * not imported directly: its registration chain involves registrate types, which may be incomplete on the offline
 * compile classpath; reading two public fields by reflection is enough, and it degrades to showing the id when
 * unreadable.
 */
public final class BogeyNames {
    private static boolean resolved;
    private static boolean ready;
    private static Field stylesField;
    private static Field displayNameField;

    private BogeyNames() {
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> styles = Class.forName("com.simibubi.create.AllBogeyStyles");
            stylesField = styles.getField("BOGEY_STYLES");
            Class<?> style = Class.forName("com.simibubi.create.content.trains.bogey.BogeyStyle");
            displayNameField = style.getField("displayName");
            ready = true;
        } catch (Throwable ignored) {
            ready = false;
        }
    }

    public static Component of(String id) {
        if (id == null || id.isEmpty()) {
            return Component.translatable("create_railway_engineering.goggles.bogey.unknown");
        }
        resolve();
        if (ready) {
            try {
                ResourceLocation rl = ResourceLocation.tryParse(id);
                Object map = stylesField.get(null);
                if (rl != null && map instanceof Map<?, ?> m) {
                    Object style = m.get(rl);
                    if (style != null) {
                        Object name = displayNameField.get(style);
                        if (name instanceof Component c) {
                            return c;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Degrade to the id
            }
        }
        return Component.literal(id);
    }
}

package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Field;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * 把转向架样式的 id 变成可本地化的名字。
 *
 * <p>Create 的 {@code AllBogeyStyles.BOGEY_STYLES} 是 {@code Map<ResourceLocation, BogeyStyle>}，
 * 每项带 {@code displayName}（一个 translatable Component，客户端按当前语言渲染）。
 * 我们不直接 import 那个类：它所在的注册链里有 registrate 类型，离线编译的 classpath 不一定齐；
 * 反射读两个 public 字段就够，读不到时退化成显示 id。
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
                // 退化成 id
            }
        }
        return Component.literal(id);
    }
}

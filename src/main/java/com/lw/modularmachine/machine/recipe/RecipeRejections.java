package com.lw.modularmachine.machine.recipe;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * Internal diagnostics for a single rejected declaration. Never log script
 * bodies or serialized data.
 */
public final class RecipeRejections {

    private static final Logger LOGGER = LogUtils.getLogger();

    private RecipeRejections() {}

    public static void warn(String source, Object machine, Object id, String phase, String reason) {
        LOGGER.warn("Skipping {} [machine={}, id={}, phase={}]: {}", source, text(machine), text(id), phase, text(reason));
    }

    private static String text(Object value) {
        if (value == null) {
            return "<missing>";
        }
        String text = value.toString();
        int end = Math.min(256, text.length());
        for (int i = 0; i < end; i++) {
            char c = text.charAt(i);
            if (c == '{' || Character.isISOControl(c)) {
                end = i;
                break;
            }
        }
        return end < text.length() ? text.substring(0, end) + "..." : text;
    }
}

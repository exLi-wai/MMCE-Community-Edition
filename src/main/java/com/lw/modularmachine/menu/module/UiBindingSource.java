package com.lw.modularmachine.menu.module;

import java.util.Map;

/** Missing properties resolve to EMPTY. A module receives the property without its instance prefix. */
@FunctionalInterface
public interface UiBindingSource {

    UiBindingSource EMPTY = key -> UiBindingValue.EMPTY;

    UiBindingValue get(String key);

    static UiBindingSource snapshot(Map<String, UiBindingValue> values) {
        var copy = Map.copyOf(values);
        return key -> copy.getOrDefault(key, UiBindingValue.EMPTY);
    }

    default int integer(String key) {
        return Math.toIntExact(longValue(key));
    }

    default long longValue(String key) {
        return get(key) instanceof UiBindingValue.LongValue n ? n.value() : 0;
    }

    default double ratio(String key) {
        return Math.clamp(get(key).number(0), 0, 1);
    }
}

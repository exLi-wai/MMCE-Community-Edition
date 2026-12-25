package com.lw.modularmachine.menu.module;

import java.math.BigDecimal;

@FunctionalInterface
public interface UiBindingPredicate {

    UiBindingPredicate ALWAYS = source -> true;

    enum Comparison {
        LT,
        LE,
        GT,
        GE
    }

    boolean test(UiBindingSource source);

    static UiBindingPredicate exists(String key) {
        return source -> source.get(key) != UiBindingValue.EMPTY;
    }

    static UiBindingPredicate equal(String key, UiBindingValue expected) {
        return source -> expected.equals(source.get(key));
    }

    static UiBindingPredicate flag(String key) {
        return equal(key, new UiBindingValue.BooleanValue(true));
    }

    static UiBindingPredicate compare(String key, Comparison operator, UiBindingValue threshold) {
        BigDecimal target = numeric(threshold);
        if (target == null) {
            throw new IllegalArgumentException("Expected a numeric threshold");
        }
        return source -> {
            BigDecimal current = numeric(source.get(key));
            if (current == null) {
                return false;
            }
            int order = current.compareTo(target);
            return switch (operator) {
                case LT -> order < 0;
                case LE -> order <= 0;
                case GT -> order > 0;
                case GE -> order >= 0;
            };
        };
    }

    private static BigDecimal numeric(UiBindingValue value) {
        return switch (value) {
            case UiBindingValue.LongValue n -> BigDecimal.valueOf(n.value());
            case UiBindingValue.DoubleValue n -> BigDecimal.valueOf(n.value());
            default -> null;
        };
    }
}

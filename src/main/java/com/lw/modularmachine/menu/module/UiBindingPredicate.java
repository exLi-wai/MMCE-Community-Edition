package com.lw.modularmachine.menu.module;

import java.math.BigDecimal;
import java.util.List;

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

    // Keep indeterminate values through negation. Only a proven match may show a control.
    enum Result {

        YES,
        NO,
        UNKNOWN;

        static Result of(boolean matches) {
            return matches ? YES : NO;
        }
    }

    @FunctionalInterface
    interface Condition extends UiBindingPredicate {

        Result evaluate(UiBindingSource source);

        @Override
        default boolean test(UiBindingSource source) {
            return evaluate(source) == Result.YES;
        }
    }

    static Condition exists(String key) {
        return source -> source.get(key) == UiBindingValue.EMPTY ? Result.UNKNOWN : Result.YES;
    }

    static Condition equal(String key, UiBindingValue expected) {
        var target = numeric(expected);
        return source -> {
            var value = source.get(key);
            if (target != null) {
                var current = numeric(value);
                return current == null ? Result.UNKNOWN : Result.of(current.compareTo(target) == 0);
            }
            if (value == UiBindingValue.EMPTY || !expected.getClass().isInstance(value)) {
                return Result.UNKNOWN;
            }
            return Result.of(expected.equals(value));
        };
    }

    static Condition flag(String key) {
        return equal(key, new UiBindingValue.BooleanValue(true));
    }

    static Condition compare(String key, Comparison operator, UiBindingValue threshold) {
        BigDecimal target = numeric(threshold);
        if (target == null) {
            throw new IllegalArgumentException("Expected a numeric threshold");
        }
        return source -> {
            BigDecimal current = numeric(source.get(key));
            if (current == null) {
                return Result.UNKNOWN;
            }
            int order = current.compareTo(target);
            return Result.of(switch (operator) {
                case LT -> order < 0;
                case LE -> order <= 0;
                case GT -> order > 0;
                case GE -> order >= 0;
            });
        };
    }

    static Condition not(Condition child) {
        return source -> switch (child.evaluate(source)) {
            case YES -> Result.NO;
            case NO -> Result.YES;
            case UNKNOWN -> Result.UNKNOWN;
        };
    }

    static Condition all(List<Condition> children) {
        return group(List.copyOf(children), Result.NO, Result.YES);
    }

    static Condition any(List<Condition> children) {
        return group(List.copyOf(children), Result.YES, Result.NO);
    }

    private static Condition group(List<Condition> children, Result decisive, Result otherwise) {
        return source -> {
            boolean unknown = children.isEmpty();
            for (var child : children) {
                var result = child.evaluate(source);
                if (result == decisive) {
                    return decisive;
                }
                unknown |= result == Result.UNKNOWN;
            }
            return unknown ? Result.UNKNOWN : otherwise;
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

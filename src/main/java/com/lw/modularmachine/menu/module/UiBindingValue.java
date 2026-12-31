package com.lw.modularmachine.menu.module;

import net.neoforged.neoforge.fluids.FluidStack;

import java.util.Objects;

/** The complete set of values that may cross a UI binding. */
public sealed interface UiBindingValue {

    record LongValue(long value) implements UiBindingValue {}

    record DoubleValue(double value) implements UiBindingValue {

        public DoubleValue {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite binding");
            }
        }
    }

    record BooleanValue(boolean value) implements UiBindingValue {}

    record TextValue(String value) implements UiBindingValue {

        public TextValue {
            Objects.requireNonNull(value);
        }
    }

    record FluidValue(FluidStack value) implements UiBindingValue {

        public FluidValue {
            value = value.copyWithAmount(1);
        }

        @Override
        public FluidStack value() {
            return value.copy();
        }

        public boolean isEmpty() {
            return value.isEmpty();
        }

        public boolean sameFluid(FluidValue other) {
            return !value.isEmpty() && FluidStack.isSameFluidSameComponents(value, other.value);
        }
    }

    enum EmptyValue implements UiBindingValue {
        INSTANCE
    }

    UiBindingValue EMPTY = EmptyValue.INSTANCE;

    default double number(double fallback) {
        return switch (this) {
            case LongValue n -> n.value();
            case DoubleValue n -> n.value();
            default -> fallback;
        };
    }

    default String text() {
        return switch (this) {
            case LongValue n -> Long.toString(n.value());
            case DoubleValue n -> Double.toString(n.value());
            case BooleanValue b -> Boolean.toString(b.value());
            case TextValue t -> t.value();
            case FluidValue ignored -> "";
            case EmptyValue ignored -> "";
        };
    }
}

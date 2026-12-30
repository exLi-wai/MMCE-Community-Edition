package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.ParallelControllerPayloads;

/** Screen-local, read-only binding sources for controller templates. */
final class ControllerUiBindings {

    private ControllerUiBindings() {}

    static UiBindingValue machine(MachinePayloads.ControllerStatusPayload status, String key) {
        if (status == null) {
            return switch (key) {
                case "controller.ready" -> new UiBindingValue.BooleanValue(false);
                default -> UiBindingValue.EMPTY;
            };
        }
        return switch (key) {
            case "controller.ready" -> new UiBindingValue.BooleanValue(true);
            case "controller.formed" -> new UiBindingValue.BooleanValue("CONFIRMED".equals(status.structureState()));
            case "controller.structure_state" -> new UiBindingValue.TextValue(status.structureState());
            case "controller.machine" -> {
                if (status.machineId() == null) {
                    yield UiBindingValue.EMPTY;
                }
                yield new UiBindingValue.TextValue(status.machineId().toString());
            }
            case "controller.state" -> new UiBindingValue.TextValue(status.recipeStatus());
            case "controller.run_state" -> new UiBindingValue.TextValue(status.runState());
            case "controller.progress" -> new UiBindingValue.LongValue(status.progress());
            case "controller.duration" -> new UiBindingValue.LongValue(status.duration());
            case "controller.ratio" -> {
                double ratio = status.duration() <= 0 ? 0 : (double) status.progress() / status.duration();
                yield new UiBindingValue.DoubleValue(ratio);
            }
            case "controller.tick_micros" -> new UiBindingValue.LongValue(status.averageTickMicros());
            case "controller.search_micros" -> new UiBindingValue.LongValue(status.averageSearchMicros());
            case "controller.production_allowed" -> new UiBindingValue.BooleanValue(status.productionAllowed());
            default -> UiBindingValue.EMPTY;
        };
    }

    static UiBindingValue parallel(ParallelControllerPayloads.Status status, String key) {
        if (status == null) {
            return "parallel.ready".equals(key) ? new UiBindingValue.BooleanValue(false) : UiBindingValue.EMPTY;
        }
        return switch (key) {
            case "parallel.ready" -> new UiBindingValue.BooleanValue(true);
            case "parallel.editable" -> new UiBindingValue.BooleanValue(status.editable());
            case "parallel.value" -> new UiBindingValue.LongValue(status.value());
            case "parallel.maximum" -> new UiBindingValue.LongValue(status.maximum());
            case "parallel.ratio" -> {
                double ratio = status.maximum() <= 0 ? 0 : (double) status.value() / status.maximum();
                yield new UiBindingValue.DoubleValue(ratio);
            }
            default -> UiBindingValue.EMPTY;
        };
    }
}

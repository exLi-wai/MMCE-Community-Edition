package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/** One edit of the last row. Only the owning builder can supply its writers. */
record KubeJSRowEditSupport(
                            Consumer<String> selector,
                            DoubleConsumer chance,
                            TriggerEditable trigger,
                            Consumer<Boolean> outputCheck) {

    // Inputs accept the flag as a no-op. A missing writer rejects only true.
    private static final Consumer<Boolean> INPUT = ignored -> {};
    static final String COMPLETE_SPACE = "Triggered outputs require complete output space";

    record TriggerEditable(int tick, IntConsumer time, Consumer<Boolean> repeatable) {}

    static KubeJSRowEditSupport resource(Consumer<String> selector, DoubleConsumer chance, TriggerEditable trigger, boolean output, Consumer<Boolean> outputCheck) {
        if (!output) {
            return new KubeJSRowEditSupport(selector, chance, trigger, INPUT);
        }
        if (trigger == null) {
            return new KubeJSRowEditSupport(selector, chance, null, null);
        }
        return new KubeJSRowEditSupport(selector, chance, trigger, ignored -> {
            if (ignored && trigger.tick() > 0) {
                throw new IllegalArgumentException(COMPLETE_SPACE);
            }
            outputCheck.accept(ignored);
        });
    }

    static KubeJSRowEditSupport group(List<IngredientArrayData.Group> rows, boolean output) {
        return new KubeJSRowEditSupport(
                value -> KubeJSIngredientArrayBuilder.setLastGroupSelector(rows, value),
                value -> KubeJSIngredientArrayBuilder.setLastGroupChance(rows, value),
                null,
                output ? null : INPUT);
    }

    static KubeJSRowEditSupport energy(int count, boolean output, Consumer<String> tag, String ambiguous) {
        return new KubeJSRowEditSupport(value -> {
            if (count != 1) {
                throw new IllegalArgumentException(ambiguous);
            }
            tag.accept(value);
        }, null, null, output ? null : INPUT);
    }

    void setTag(String value, String unsupported, String invalidPrefix) {
        try {
            ResourceSelector.require(value);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IllegalArgumentException(invalidPrefix + invalid.getMessage(), invalid);
        }
        require(selector, unsupported).accept(value);
    }

    void setChance(Object value, String unsupported) {
        double probability = KubeJSNumbers.probability(value);
        require(chance, unsupported).accept(probability);
    }

    void setTriggerTime(int ticks, String unsupported) {
        require(trigger, unsupported).time().accept(ticks);
    }

    void setTriggerRepeatable(boolean repeatable, String unsupported) {
        require(trigger, unsupported).repeatable().accept(repeatable);
    }

    void setIgnoreOutputCheck(boolean ignored) {
        if (outputCheck == null) {
            if (ignored) {
                throw new IllegalArgumentException("Ignoring output capacity requires one completion item, fluid or chemical row");
            }
            return;
        }
        outputCheck.accept(ignored);
    }

    private static <T> T require(T writer, String message) {
        if (writer == null) {
            throw new IllegalArgumentException(message);
        }
        return writer;
    }
}

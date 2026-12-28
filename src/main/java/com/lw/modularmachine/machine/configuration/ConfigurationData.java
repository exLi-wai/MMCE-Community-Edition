package com.lw.modularmachine.machine.configuration;

import net.minecraft.network.chat.Component;

import java.util.List;

/** Internal immutable snapshot. All byte counts exclude the component envelope. */
public interface ConfigurationData {

    ConfigurationType<?> type();

    Component typeName();

    void appendTooltip(List<Component> tooltip);

    long payloadBytes();

    /** Large snapshots must return a small value of the same type for inventory sizing. */
    default ConfigurationData syncSample() {
        return this;
    }

    default Component syncFailure() {
        return feedback("unavailable");
    }

    static Component name(String key) {
        return Component.translatable("tooltip.mmcece.configuration_card.type." + key);
    }

    static Component feedback(String key, Object... arguments) {
        return Component.translatable("message.mmcece.configuration_card." + key, arguments);
    }

    static Component applied(ConfigurationData data) {
        return feedback("applied", data.typeName());
    }

    static Component incompatible() {
        return feedback("incompatible");
    }
}

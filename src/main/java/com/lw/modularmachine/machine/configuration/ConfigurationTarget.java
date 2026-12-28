package com.lw.modularmachine.machine.configuration;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Objects;
import java.util.function.Supplier;

/** Prepare once per owner, without mutation or external callbacks. */
public interface ConfigurationTarget {

    Preparation prepareConfiguration(ServerPlayer player, ConfigurationSnapshot snapshot);

    sealed interface Preparation permits Skip, Rejected, Exclusive, Staged {}

    enum Skip implements Preparation {
        INSTANCE
    }

    record Rejected(Component reason) implements Preparation {

        public Rejected {
            Objects.requireNonNull(reason);
        }
    }

    /** A domain transaction that can still reject before writing or publishes inline. Must run alone. */
    record Exclusive(Supplier<Component> commit) implements Preparation {

        public Exclusive {
            Objects.requireNonNull(commit);
        }
    }

    /**
     * All fallible work belongs in preparation. Install only assigns prepared state, without
     * validation, callbacks or failure. Publish once all owners have installed.
     */
    record Staged(Runnable install, Runnable publish, Component message) implements Preparation {

        public Staged {
            Objects.requireNonNull(install);
            Objects.requireNonNull(publish);
            Objects.requireNonNull(message);
        }
    }
}

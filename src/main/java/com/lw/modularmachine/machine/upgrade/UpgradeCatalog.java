package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;

import java.util.List;

/**
 * Internal immutable slot sources. Only a complete installation publishes a
 * snapshot.
 */
public record UpgradeCatalog(List<UpgradeEntry> entries, long revision, List<UpgradeRestrictions.Installed> installed) {

    /** Physical slot address domain only. Each slot may supply multiple entries. */
    public static final int MAX_SLOTS = 256;

    public UpgradeCatalog {
        if (revision < 0) {
            throw new IllegalArgumentException("Negative factory upgrade revision");
        }
        entries = List.copyOf(entries);
        installed = List.copyOf(installed);
    }

    public static UpgradeCatalog compile(List<UpgradeEntry> entries, long revision) {
        return compile(entries, revision, List.of());
    }

    public static UpgradeCatalog compile(List<UpgradeEntry> entries, long revision, List<UpgradeRestrictions.Installed> installed) {
        return new UpgradeCatalog(entries, revision, installed);
    }

    public UpgradeSnapshot snapshot() {
        return UpgradeSnapshot.fromEntries(entries, revision);
    }

    // Combine exact sources across buses before publishing the owner's ratios.
    static UpgradeSnapshot compose(List<UpgradeCatalog> buses) {
        long revision = 0;
        for (var bus : buses) {
            revision = Math.max(revision, bus.revision());
        }

        return UpgradeSnapshot.fromEntries(() -> buses.stream().flatMap(bus -> bus.entries.stream()).iterator(), revision);
    }
}

package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;

import java.util.List;

/**
 * One captured bus interpretation; callers retain their own
 * epoch/thread/structure gates.
 */
record UpgradeSourceStamp(UpgradeBusBlockEntity bus, long revision, UpgradeCatalog catalog) {

    static boolean matches(UpgradeBusOwner owner, List<UpgradeSourceStamp> sources) {
        var buses = owner.upgradeCallbackBuses();
        if (buses.size() != sources.size()) {
            return false;
        }
        for (int index = 0; index < sources.size(); index++) {
            var source = sources.get(index);
            if (buses.get(index) != source.bus() || source.bus().upgradeRevision() != source.revision() || source.bus().upgradeCatalog(owner) != source.catalog()) {
                return false;
            }
        }
        return true;
    }
}

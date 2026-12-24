package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradeCatalogTest {

    @Test
    void compilesSlotEntriesFromOneParallelBaseline() {
        var speed = entry("speed", 0, 2, 1, 1, 1, 1, 1);
        var parallel = entry("parallel", 3, 1, 1, 1, 1, 1, 1);
        var catalog = UpgradeCatalog.compile(List.of(speed, parallel), 9);
        assertEquals(2, catalog.entries().size());
        assertEquals(4, catalog.snapshot().parallelLimit());
        assertEquals(2, catalog.snapshot().speedNumerator());
        assertEquals(9, catalog.snapshot().revision());
    }

    @Test
    void emptyCatalogPublishesIdentityAndRejectsInvalidRevisions() {
        var empty = UpgradeCatalog.compile(List.of(), 7);
        assertEquals(List.of(), empty.entries());
        assertEquals(UpgradeSnapshot.identity(7), empty.snapshot());
        assertThrows(IllegalArgumentException.class, () -> UpgradeCatalog.compile(List.of(), -1));
    }

    @Test
    void composesExpandedBindingsIndependentlyOfPhysicalSlotCount() {
        var entry = entry("parallel", 0, 1, 1, 1, 1, 1, 1);
        assertEquals(257, UpgradeCatalog.compile(Collections.nCopies(257, entry), 1).entries().size());
    }

    @Test
    void truncatesOnlyTheCompleteProductForAllThreeFactors() {
        var upgrade = entry("combined", 1, 11, 10, 9, 10, 1, 3);
        int[][] cases = { { 1, 110, 90 }, { 2, 121, 81 }, { 3, 133, 72 }, { 4, 146, 65 }, { 5, 161, 59 }, { 6, 177, 53 }, { 10, 259, 34 },
                { 20, 672, 12 }, { 50, 11739, 1 } };
        for (var row : cases) {
            var snapshot = upgrade.multipliedBy(row[0]).snapshot(7);
            assertEquals(row[0] + 1, snapshot.parallelLimit());
            assertEquals(row[1] * snapshot.speedDenominator(), 100 * snapshot.speedNumerator());
            assertEquals(row[2], snapshot.energyPerTick(100));
            assertEquals(UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(snapshot)), snapshot);
        }
        assertEquals(33, upgrade.snapshot(0).fluidPerTick(100));
        assertEquals(11, upgrade.multipliedBy(2).snapshot(0).fluidPerTick(100));
        assertEquals(1, upgrade.multipliedBy(6).snapshot(0).fluidPerTick(1));
    }

    @Test
    void decimalBoundariesNeverRoundUpOrRoundBeforeComposition() {
        var example = entry("fraction", 0, 1999999, 1000000, 987654, 1000000, 6727500, 1000000);
        var snapshot = example.snapshot(0);
        assertEquals("1.99", snapshot.speed().toString());
        assertEquals(98, snapshot.energyPerTick(100));
        assertEquals(672, snapshot.fluidPerTick(100));
        var boost = entry("boost", 0, 2, 1, 2, 1, 2, 1);
        var merged = UpgradeCatalog.compile(List.of(example, boost), 0).snapshot();
        assertEquals("3.99", merged.speed().toString());
        assertEquals(197, merged.energyPerTick(100));
        assertEquals(1345, merged.fluidPerTick(100));
    }

    @Test
    void identicalAcrossSlotsBusesAndSourceOrder() {
        var upgrade = entry("mixed", 2, 11, 10, 9, 10, 11, 10);
        var expected = new UpgradeSnapshot(3, 13, 177, 100, 53, 100, 177, 100);
        for (int[] groups : new int[][] { { 6 }, { 3, 3 }, { 1, 5 }, { 5, 1 }, { 2, 2, 2 }, { 1, 1, 1, 1, 1, 1 } }) {
            var entries = Arrays.stream(groups).mapToObj(upgrade::multipliedBy).toList();
            assertEquals(expected, UpgradeCatalog.compile(entries, 3).snapshot());
            var buses = entries.stream().map(e -> UpgradeCatalog.compile(List.of(e), 0).snapshot().withRevision(3)).toList();
            assertEquals(expected, UpgradeSnapshot.compose(buses));
            var catalogs = entries.stream().map(e -> UpgradeCatalog.compile(List.of(e), 3)).toList();
            assertEquals(expected, UpgradeCatalog.compose(catalogs));
        }
        var third = entry("fraction", 0, 1, 3, 1, 3, 1, 3);
        var triple = entry("triple", 0, 3, 1, 3, 1, 3, 1);
        var sources = List.of(third, triple, upgrade.multipliedBy(6));
        assertEquals(expected, UpgradeCatalog.compile(sources, 3).snapshot());
        assertEquals(expected, UpgradeCatalog.compile(sources.reversed(), 3).snapshot());
    }

    @Test
    void guardsRealBoundsWithoutBoundingIntegerComponentsOrExpandingStacks() {
        var identity = entry("one", 0, 1, 1, 1, 1, 1, 1);
        assertEquals(UpgradeSnapshot.identity(0), identity.multipliedBy(Integer.MAX_VALUE).snapshot(0));
        var large = entry("large", 0, 1771561, 1000000, 115, 100, 1005, 1000).snapshot(1);
        assertEquals(177, large.speedNumerator());
        assertEquals(115, large.energyPerTick(100));
        assertEquals(100, large.fluidPerTick(100));
        var tiny = entry("tiny", 0, 1, 1000, 1, Integer.MAX_VALUE, 1, 10).multipliedBy(Integer.MAX_VALUE).snapshot(0);
        assertEquals(100, tiny.durationFor(1));
        assertEquals(1, tiny.energyPerTick(100));
        assertEquals(1, tiny.fluidPerTick(100));
        assertThrows(ArithmeticException.class, () -> tiny.durationFor(Integer.MAX_VALUE));
        assertThrows(
                ArithmeticException.class,
                () -> entry("parallel", 2, 1, 1, 1, 1, 1, 1).multipliedBy(Integer.MAX_VALUE));
        assertThrows(
                ArithmeticException.class,
                () -> entry("huge", 0, 1, 1, 10, 1, 1, 1).multipliedBy(Integer.MAX_VALUE).snapshot(0).energyPerTick(1));
        assertThrows(IllegalArgumentException.class, () -> entry("bad", 0, 1, 0, 1, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> entry("bad", 0, 1, 1, -1, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> entry("bad", 0, 1, 1, 1, 1, 0, 1));
        var fast = entry("speed", 0, 2, 1, 1, 1, 1, 1);
        assertEquals(256, fast.multipliedBy(8).snapshot(1).stepsPerTick());
        assertEquals(512, fast.multipliedBy(9).snapshot(1).stepsPerTick());
        var fastBus = UpgradeCatalog.compile(List.of(fast.multipliedBy(9)), 1);
        var slowBus = UpgradeCatalog.compile(List.of(entry("slow", 0, 1, 2, 1, 1, 1, 1)), 2);
        assertEquals(512, UpgradeCatalog.compose(List.of(fastBus)).speedNumerator());
        assertEquals(256, UpgradeCatalog.compose(List.of(fastBus, slowBus)).speedNumerator());
        assertEquals(256, UpgradeCatalog.compose(List.of(slowBus, fastBus)).speedNumerator());
        var discount = entry("discount", 0, 1, 1, 99, 100, 1, 1).snapshot(1);
        assertEquals(Long.MAX_VALUE - Long.MAX_VALUE / 100, discount.energyPerTick(Long.MAX_VALUE));
    }

    @Test
    void cancelsLargeFactorsBeforePublishingAnyIntFraction() {
        var boost = entry("boost", 0, 2, 1, 2, 1, 2, 1);
        var discount = entry("discount", 0, 1, 2, 1, 2, 1, 2);
        for (int count : new int[] { 32, 64, Integer.MAX_VALUE }) {
            var large = boost.multipliedBy(count);
            var small = discount.multipliedBy(count);
            assertEquals(1, large.snapshot(1).durationFor(Integer.MAX_VALUE));
            assertEquals(UpgradeSnapshot.identity(1), UpgradeCatalog.compile(List.of(large, small), 1).snapshot());
            assertEquals(
                    UpgradeSnapshot.identity(1),
                    UpgradeCatalog
                            .compose(List.of(UpgradeCatalog.compile(List.of(small), 1), UpgradeCatalog.compile(List.of(large), 1))));
        }
        var split = List.of(boost.multipliedBy(16), discount.multipliedBy(32), boost.multipliedBy(16));
        assertEquals(UpgradeSnapshot.identity(1), UpgradeCatalog.compile(split, 1).snapshot());
    }

    @Test
    void cancelsEquivalentCompositeBasesBeforeTruncatingFeesAndDuration() {
        var boost = entry("boost", 0, 21, 20, 21, 20, 21, 20);
        var discount = entry("discount", 0, 400, 441, 400, 441, 400, 441);
        for (int count : new int[] { 19, 20, 21, 24, 1_000_000_000 }) {
            var a = boost.multipliedBy(2 * count);
            var b = discount.multipliedBy(count);
            var same = UpgradeCatalog.compile(List.of(a, b), 7).snapshot();
            var reversed = UpgradeCatalog
                    .compose(List.of(UpgradeCatalog.compile(List.of(b), 7), UpgradeCatalog.compile(List.of(a), 7)));
            assertEquals(UpgradeSnapshot.identity(7), same, "count=" + count);
            assertEquals(same, reversed);
            var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(reversed));
            assertEquals(same, restored);
            assertEquals(100, restored.durationFor(100));
            assertEquals(100, restored.energyPerTick(100));
            assertEquals(100, restored.fluidPerTick(100));
        }
    }

    @Test
    void threeWayCancellationPreservesExactAndJustBelowHundredths() {
        var a = entry("a", 0, 11, 10, 11, 10, 11, 10).multipliedBy(32);
        var b = entry("b", 0, 6, 5, 6, 5, 6, 5).multipliedBy(32);
        var c = entry("c", 0, 25, 33, 25, 33, 25, 33).multipliedBy(32);
        assertEquals(UpgradeSnapshot.identity(3), UpgradeCatalog.compile(List.of(a, b, c), 3).snapshot());
        var residual = entry("residual", 0, 115, 100, 999999999, 1000000000, 1005, 1000);
        var expected = new UpgradeSnapshot(3, 1, 115, 100, 99, 100, 1, 1);
        assertEquals(expected, UpgradeCatalog.compile(List.of(a, b, c, residual), 3).snapshot());
        assertEquals(
                expected,
                UpgradeSnapshot.compose(
                        List.of(residual.snapshot(3), UpgradeCatalog.compile(List.of(c, b), 3).snapshot(), a.snapshot(3))));
    }

    @Test
    void resolvesRealDiscountsCloserThanTheInitialWorkingPrecision() {
        // The seven numerators multiply to 10^60 - 1. No common factor can
        // cancel against the denominator and no rounding up is permitted.
        int[] factors = { 434794151, 464968011, 357457803, 182892901, 241000241, 450849963, 696341191 };
        var entries = new ArrayList<UpgradeEntry>();
        var product = BigInteger.ONE;
        for (int i = 0; i < factors.length; i++) {
            int n = factors[i];
            int d = i < 4 ? 1_000_000_000 : 100_000_000;
            product = product.multiply(BigInteger.valueOf(n));
            entries.add(entry("near_" + i, 0, n, d, n, d, n, d));
        }
        assertEquals(BigInteger.TEN.pow(60).subtract(BigInteger.ONE), product);
        var combined = UpgradeCatalog.compile(entries, 2).snapshot();
        assertEquals(new UpgradeSnapshot(2, 1, 99, 100, 99, 100, 99, 100), combined);
        assertEquals(102, combined.durationFor(100));
        assertEquals(99, combined.energyPerTick(100));
        assertEquals(99, combined.fluidPerTick(100));

        entries.add(entry("extra", 0, 177, 100, 3, 2, 1, 2));
        var buses = entries.reversed().stream().map(e -> UpgradeCatalog.compile(List.of(e), 2)).toList();
        var expected = new UpgradeSnapshot(2, 1, 176, 100, 149, 100, 49, 100);
        assertEquals(expected, UpgradeCatalog.compose(buses));
        assertEquals(
                expected,
                UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(UpgradeCatalog.compile(entries, 2).snapshot())));
    }

    private static UpgradeEntry entry(String path, int parallel, int speedNum, int speedDen, int energyNum, int energyDen, int fluidNum, int fluidDen) {
        return new UpgradeEntry(
                ResourceLocation.fromNamespaceAndPath("mmcece", path),
                parallel,
                speedNum,
                speedDen,
                energyNum,
                energyDen,
                fluidNum,
                fluidDen);
    }
}

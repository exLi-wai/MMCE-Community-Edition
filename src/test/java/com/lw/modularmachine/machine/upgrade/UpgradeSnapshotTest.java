package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeRatio;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradeSnapshotTest {

    @Test
    void identityAndBoundedScalingAreDeterministic() {
        var identity = UpgradeSnapshot.identity(3);
        assertEquals(20, identity.durationFor(20));
        var faster = new UpgradeSnapshot(4, 8, 2, 1, 1, 2, 1, 2);
        assertEquals(10, faster.durationFor(20));
        assertEquals(5, faster.energyPerTick(10));
        assertEquals(5, faster.fluidPerTick(10));
        assertEquals(2, faster.stepsPerTick());
        assertEquals(1, identity.stepsPerTick());
    }

    @Test
    void rejectsInvalidUpgradeValues() {
        assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshot.identity(-1));
        assertThrows(IllegalArgumentException.class, () -> new UpgradeSnapshot(0, 0, 1, 1, 1, 1, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshot.identity(0).durationFor(0));
        assertThrows(IllegalArgumentException.class, () -> new UpgradeSnapshot(0, 1, 0, 1, 1, 1, 1, 1));
    }

    @Test
    void rejectsScalingOverflowInsteadOfWrapping() {
        var snapshot = new UpgradeSnapshot(1, 1, 1, 1, 2, 1, 2, 1);
        assertThrows(ArithmeticException.class, () -> snapshot.energyPerTick(Long.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> snapshot.fluidPerTick(Long.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> snapshot.fluidPerTick(Integer.MAX_VALUE));
    }

    @Test
    void composesUpgradeEffectsDeterministically() {
        var composed = UpgradeSnapshot
                .compose(List.of(new UpgradeSnapshot(2, 2, 2, 1, 1, 1, 1, 1), new UpgradeSnapshot(5, 3, 3, 2, 2, 1, 1, 2)));
        assertEquals(5, composed.revision());
        assertEquals(4, composed.parallelLimit());
        assertEquals(3, composed.speedNumerator());
        assertEquals(1, composed.speedDenominator());
    }

    private static UpgradeSnapshot energyProduct(int divisor, int... factors) {
        var entries = new ArrayList<UpgradeEntry>();
        for (int factor : factors) {
            entries.add(new UpgradeEntry(ResourceLocation.parse("test:factor"), 0, 1, 1, factor, divisor, 1, 1));
            divisor = 1;
        }

        return UpgradeSnapshot.fromEntries(entries, 2);
    }

    @Test
    void paysWideValuesWithoutUsingTheCompatibilityView() {
        var wide = new UpgradeSnapshot(2, 1, 1, 1, 715827883, 100, 715827883, 100);
        var triple = new UpgradeSnapshot(2, 1, 1, 1, 3, 1, 3, 1);
        var result = UpgradeSnapshot.compose(List.of(wide, triple));
        assertFalse(result.energy().fitsFraction());
        assertThrows(ArithmeticException.class, result::energyNumerator);
        assertThrows(ArithmeticException.class, result::fluidDenominator);
        assertEquals("21474836.49", result.energy().toString());
        assertEquals(2147483649L, result.energyPerTick(100));
        assertEquals(21474837L, result.fluidPerTick(1));
        assertThrows(ArithmeticException.class, () -> result.fluidPerTick(100));
        var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(result));
        assertEquals(result, restored);
        assertEquals(result.hashCode(), restored.hashCode());
        assertEquals(2147483649L, restored.energyPerTick(100));
    }

    @Test
    void truncatesBeforeTestingTheSpeedAndLongBoundaries() {
        assertEquals(256, new UpgradeSnapshot(1, 1, 256009, 1000, 1, 1, 1, 1).stepsPerTick());
        var fast = new UpgradeSnapshot(1, 1, 25601, 100, 1, 1, 1, 1);
        assertEquals(257, fast.stepsPerTick());
        assertEquals(100, fast.durationFor(25601));
        assertEquals(101, fast.durationFor(25602));
        var maximum = energyProduct(1, 7, 7, 73, 127, 337, 92737, 649657);
        // Exact products of positive int factors give MAX + 0.00942 and MAX + 0.0107.
        var below = energyProduct(100000, 2, 11, 151, 311, 2153, 7829, 26263, 2016671);
        var above = energyProduct(10000, 3, 19, 67, 241, 8039, 39679, 314166793);
        assertEquals(maximum, below);
        assertEquals(Long.MAX_VALUE, below.energyPerTick(1));
        assertEquals(Long.MAX_VALUE, maximum.energyPerTick(1));
        assertThrows(ArithmeticException.class, () -> maximum.energyPerTick(2));
        assertThrows(ArithmeticException.class, () -> above.energyPerTick(1));
        assertThrows(IllegalArgumentException.class, () -> above.energyPerTick(-1));
        assertEquals(0, above.energyPerTick(0));
    }

    @Test
    void highSpeedPreservesTheExactSourceAndOneTickMinimum() {
        var id = ResourceLocation.parse("test:speed");
        var boost = new UpgradeEntry(id, 0, 11, 10, 1, 1, 1, 1).multipliedBy(59).snapshot(0);
        assertEquals("276.80", boost.speed().toString());
        assertEquals(5, boost.durationFor(1384));
        assertEquals(6, boost.durationFor(1385));
        assertEquals(1, boost.durationFor(100));

        var two = new UpgradeEntry(id, 0, 2, 1, 1, 1, 1, 1);
        var half = new UpgradeEntry(id, 0, 1, 2, 1, 1, 1, 1);
        for (int power : new int[] { 31, 60, 63, 1000 }) {
            var fast = two.multipliedBy(power).snapshot(0);
            var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(fast));
            assertEquals(fast, restored);
            assertEquals(1, restored.durationFor(Integer.MAX_VALUE));
            assertEquals(Integer.MAX_VALUE, restored.stepsPerTick());
            assertEquals(
                    UpgradeSnapshot.identity(0),
                    UpgradeSnapshot.compose(List.of(restored, half.multipliedBy(power).snapshot(0))));
        }
    }

    @Test
    void enormousPowersRemainComposableAndAreNeverSaturated() {
        var id = ResourceLocation.parse("test:power");
        var two = new UpgradeEntry(id, 0, 1, 1, 2, 1, 1, 1);
        var half = new UpgradeEntry(id, 0, 1, 1, 1, 2, 1, 1);
        assertEquals(1L << 60, two.multipliedBy(60).snapshot(0).energyPerTick(1));
        for (int power : new int[] { 63, 1000, Integer.MAX_VALUE }) {
            var huge = two.multipliedBy(power).snapshot(0);
            var saved = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(huge));
            assertEquals(huge, saved);
            assertEquals(0, saved.energyPerTick(0));
            assertThrows(ArithmeticException.class, () -> saved.energyPerTick(1));
            assertEquals(
                    UpgradeSnapshot.identity(0),
                    UpgradeSnapshot.compose(List.of(saved, half.multipliedBy(power).snapshot(0))));
        }
        var a = two.multipliedBy(1000).snapshot(0);
        var b = UpgradeSnapshot.compose(List.of(a, new UpgradeSnapshot(0, 1, 1, 1, 100001, 100000, 1, 1)));
        assertEquals(a.energy().toString(), b.energy().toString());
        assertNotEquals(a, b);
    }

    @Test
    void feeMatchesIndependentIntegerArithmeticAcrossAllHundredths() {
        for (int hundredths = 1; hundredths <= 300; hundredths++) {
            var value = new UpgradeSnapshot(1, 1, 1, 1, hundredths, 100, 1, 1);
            for (long base : new long[] { 0, 1, 99, 100, 101, 9007199254740993L, Long.MAX_VALUE / 2, Long.MAX_VALUE }) {
                var exact = BigInteger.valueOf(base).multiply(BigInteger.valueOf(hundredths)).add(BigInteger.valueOf(99))
                        .divide(BigInteger.valueOf(100));
                if (exact.bitLength() > 63) {
                    assertThrows(ArithmeticException.class, () -> value.energyPerTick(base));
                } else {
                    assertEquals(exact.longValueExact(), value.energyPerTick(base));
                }
            }
        }
    }

    @Test
    void rejectsBrokenSourceRecordsBeforeReconstruction() {
        var tag = UpgradeSnapshotCodec.write(UpgradeSnapshot.identity(0));
        assertEquals(4, tag.getInt("schema"));
        for (int[] invalid : List.of(
                new int[] {},
                new int[] { 1, 2, 0 },
                new int[] { 1, 1, 0, 1 },
                new int[] { 1, 2, 0, 0 },
                new int[] { 1, 2, Integer.MIN_VALUE, 0 },
                new int[] { 2, 2, 0, 1, 2, 0, 1 },
                new int[] { 2, 3, 0, 1, 2, 0, 1 },
                new int[] { UpgradeRatio.MAX_FACTORS + 1 },
                new int[] { Integer.MAX_VALUE })) {
            tag.putIntArray("energy", invalid);
            assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshotCodec.read(tag));
        }
        tag.putIntArray("energy", new int[] { 2, 2, Integer.MAX_VALUE, -1, 4, 0, 1 });
        assertThrows(ArithmeticException.class, () -> UpgradeSnapshotCodec.read(tag));
    }
}

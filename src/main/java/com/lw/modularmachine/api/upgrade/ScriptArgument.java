package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.util.math.ExactIntegers;

/**
 * Raw script argument for upgrade constructors. Keeping this parameter distinct
 * prevents the script overloads from competing with mixed int/Integer Java
 * calls.
 */
public record ScriptArgument(Object value) {

    int nonNegativeInt(String field) {
        return ExactIntegers.intValueExact(value, field, 0);
    }
}

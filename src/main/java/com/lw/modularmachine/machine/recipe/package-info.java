/**
 * Internal recipe declaration validation, compilation and atomic catalog
 * publication. MachineRecipeService owns the published generation; its
 * declaration sources and reload staging remain together here. Captured
 * execution and paid-run state belong to execution, detached allocation proofs
 * to allocation, and search caches to search. Extension contracts and their
 * value types belong to api.recipe.
 */
package com.lw.modularmachine.machine.recipe;

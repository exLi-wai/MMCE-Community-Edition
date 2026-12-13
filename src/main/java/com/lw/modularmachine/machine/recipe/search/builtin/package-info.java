/**
 * Internal built-in resource search strategies and bounded condition-leaf
 * compilation. The parent search registry assembles these strategies; each
 * search owns its captured views and resumable planning state. Strategies query
 * catalog definitions and captured resources without committing inventory or
 * world changes. Public entry points exist only for internal registry assembly
 * and captured-view queries.
 */
package com.lw.modularmachine.machine.recipe.search.builtin;

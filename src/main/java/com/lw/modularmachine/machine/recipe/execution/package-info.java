/**
 * Internal captured execution tickets, prepared starts, frozen paid runs and
 * cooperating startup, tick and output transactions. Controllers and factory
 * owners retain run state and work budgets; tickets and prepared plans retain
 * their existing revision and generation checks. Resource leases resolve before
 * notifications. Package-visible collaborators stay with their transaction
 * owners; public members only support internal coordination with the
 * surrounding recipe domain.
 */
package com.lw.modularmachine.machine.recipe.execution;

/**
 * Internal factory paid-run state, recovery and advancement coordination.
 * FactoryRunState owns the persisted run sets. Coordinators use the existing
 * shared recipe execution and resource transactions; moving a run between
 * lifecycle states does not create another payment owner.
 */
package com.lw.modularmachine.machine.factory.run;

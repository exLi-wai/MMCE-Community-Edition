/**
 * Internal client preview coordination. model owns catalog generations and
 * scene capture; render owns drawing, mesh caches and GPU resource cleanup;
 * screen owns preview UI. Public scene, camera and render contracts live in
 * api.client.preview. ClientMachineCatalog owns server display generations and
 * disconnect cleanup for blueprints, JEI and EMI. Render-thread capture and GPU
 * work remain separate from detached packing and sorting; close, replacement
 * and resource reload release resources through their existing owners.
 */
package com.lw.modularmachine.client.preview;

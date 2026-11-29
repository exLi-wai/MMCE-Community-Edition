function addChemicalAliases(builder) {
  const oxygen = 'mekanism:oxygen'
  const stages = ['Input', 'Output', 'PerTickInput', 'PerTickOutput']
  stages.forEach((stage, index) => {
    builder['addGas' + stage](oxygen, 1000 + index).setChance(0.25)
      ['addGas' + stage](oxygen, '9007199254740993').setChance(0.5)
      ['addChemical' + stage](RecipeBuilder.chemical(oxygen, 3 + index)).setChance(0.75)
      ['addChemical' + stage + 's']([RecipeBuilder.chemical(oxygen, 4), RecipeBuilder.chemical(oxygen, 5)])
  })
  return builder
}

MMCECERecipeAdapterEvents.register(event => {
  addChemicalAliases(event.create('mmcece:test_missing_resource_ports', 'minecraft:furnace'))
    .setImportId('typed_resource_probe')
    .setSourceRecipes(['minecraft:iron_ingot_from_smelting_iron_ore'])
    .addManaInput(100)
    .addAuraInput(100)
    .addWillInput(1)
    .addVisInput(1)
    .addEmberInput(1.25)
    .build()
})

ServerEvents.recipes(event => {
  const recipe = addChemicalAliases(RecipeBuilder.newBuilder(event, 'kubejs:chemical_aliases',
    'mmcece:test_missing_resource_ports', 20))
  try {
    recipe.setChance(0.125)
    throw new Error('setChance accepted a bulk chemical append')
  } catch (error) {
    if (!String(error).includes('Chance requires the last')) throw error
  }
  recipe.build()
  try {
    recipe.addGasInput('mekanism:oxygen', 1)
    throw new Error('A built recipe accepted another chemical row')
  } catch (error) {
    if (!String(error).includes('Machine recipe builder is built')) throw error
  }
})

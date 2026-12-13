ServerEvents.tags('item', event => {
  const probe = Java.loadClass('com.lw.modularmachine.integration.kubejs.recipe.KubeJSAdapterResourcesRhinoGameTest')
  event.add('mmcece_test:reload_choice', probe.tagMember())
})

function addTaggedItemRows(builder) {
  return builder.addItemInput('#c:ingots/iron', 2)
    .addItemInputs(['minecraft:flint', '#minecraft:planks', Item.of('minecraft:paper', 3)])
    .addInput('#minecraft:wool')
    .addInputs(['#minecraft:logs', Item.of('minecraft:clay_ball', 4)])
    .addCatalystInput('#minecraft:planks', ['optional planks'], [])
    .addIngredientArrayInput(IngredientArrayBuilder.newBuilder().addChancedIngredient('#minecraft:wool', 0.25))
    .addItemInput('#mmcece_test:reload_choice', 3)
}

function addChemicalRows(builder) {
  const oxygen = 'mekanism:oxygen'
  const stages = ['Input', 'Output', 'PerTickInput', 'PerTickOutput']
  stages.forEach((stage, index) => {
    const oldName = 'addGas' + stage
    if (oldName in builder || (oldName + 's') in builder) {
      throw new Error('Unexpected Gas method for ' + stage)
    }
    const add = 'addChemical' + stage
    builder[add](oxygen, 1000 + index).setChance(0.25)
      [add](oxygen, '9007199254740993').setChance(0.5)
      [add](RecipeBuilder.chemical(oxygen, 3 + index)).setChance(0.75)
      [add + 's']([RecipeBuilder.chemical(oxygen, 4), RecipeBuilder.chemical(oxygen, 5)])
  })
  return builder
}

MMCECERecipeAdapterEvents.register(event => {
  const builder = event.create('mmcece:test_missing_resource_ports', 'minecraft:furnace')
  addChemicalRows(addTaggedItemRows(builder))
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
  const builder = RecipeBuilder.newBuilder(event, 'kubejs:chemical_overloads', 'mmcece:test_missing_resource_ports', 20)
  const recipe = addChemicalRows(addTaggedItemRows(builder).addItemInputIgnoringComponents('#minecraft:logs', 7))
  try {
    recipe.setChance(0.125)
    throw new Error('setChance accepted a bulk chemical append')
  } catch (error) {
    if (!String(error).includes('Chance requires the last')) throw error
  }
  recipe.build()
  try {
    recipe.addChemicalInput('mekanism:oxygen', 1)
    throw new Error('A built recipe accepted another chemical row')
  } catch (error) {
    if (!String(error).includes('Machine recipe builder is built')) throw error
  }
})

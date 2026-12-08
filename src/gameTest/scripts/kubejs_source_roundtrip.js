MMCECERecipeAdapterEvents.register(event => {
  event.create('mmcece:test_source_roundtrip', 'minecraft:furnace')
    .setImportId('source_roundtrip')
    .setSourceRecipes(['mmcece:i1_source_smelting'])
    .setDuration(100)
    .build()
})

ServerEvents.recipes(event => {
  RecipeBuilder.newBuilder(event, 'kubejs:source_roundtrip', 'mmcece:test_source_roundtrip', 100)
    .addItemInput('#mmcece_test:source_roundtrip_members', 2)
    .setInputAllocation('mixed')
    .addItemOutput('minecraft:stone')
    .build()
})

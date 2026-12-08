ServerEvents.tags('item', event => {
  event.add('mmcece_test:search_input', 'minecraft:brick')
})

ServerEvents.recipes(event => {
  RecipeBuilder.newBuilder(event, 'kubejs:search_tag_e2e', 'mmcece:test_recipe_resources', 20)
    .addItemInput('#mmcece_test:search_input', 1)
    .addItemOutput('minecraft:stone')
    .build()
})

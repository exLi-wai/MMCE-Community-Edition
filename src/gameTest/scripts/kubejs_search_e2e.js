ServerEvents.tags('item', event => {
  const probe = Java.loadClass('com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeSearchGameTests')
  event.add('mmcece_test:search_input', probe.tagMember())
})

ServerEvents.recipes(event => {
  RecipeBuilder.newBuilder(event, 'kubejs:search_tag_e2e', 'mmcece:test_recipe_resources', 20)
    .addItemInput('#mmcece_test:search_input', 1)
    .addIngredientArrayInput(IngredientArrayBuilder.newBuilder().addIngredient(Fluid.of('minecraft:water', 100)))
    .addItemOutput('minecraft:stone')
    .build()
})

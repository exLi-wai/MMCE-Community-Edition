ServerEvents.recipes(event => {
  const machine = 'mmcece:test_missing_resource_ports'
  const recipe = (id, ticks) => RecipeBuilder.newBuilder(event, id, machine, ticks)
    .addItemInput('minecraft:dirt').addItemOutput('minecraft:iron_ingot')

  recipe('mmcece_reload:edited', 80).addPreCheckHandler(ctx => {}).build()
  recipe('mmcece_reload:removed', 20).addPreCheckHandler(ctx => {})
  if (Platform.isLoaded('mmcece_missing_fixture')) {
    recipe('mmcece_reload:edited_disabled', 20).addPreCheckHandler(ctx => {}).build()
    recipe('mmcece_reload:disabled', 33).build()
  }

  recipe('mmcece_reload:winner', 41).addPreCheckHandler(ctx => {}).build()
  recipe('mmcece_reload:winner', 42).addPostCheckHandler(ctx => {}).build()
  RecipeBuilder.newBuilder(event, 'mmcece_reload:fallback', 'mmcece:missing_typed_reload', 1)
    .addItemInput('minecraft:dirt').addItemOutput('minecraft:stone').addPreCheckHandler(ctx => {}).build()
  recipe('mmcece_reload:fallback', 43).build()
  recipe('mmcece_reload:invalid_early', 31).addItemInput('minecraft:dirt', -1).build()
  RecipeBuilder.newBuilder(event, 'minecraft:crafting_table', 'mmcece:missing_typed_reload', 1)
    .addItemInput('minecraft:dirt').addItemOutput('minecraft:stone').build()
  recipe('mmcece_reload:replacement', 32).build()
  recipe('minecraft:stick', 31).build()
})

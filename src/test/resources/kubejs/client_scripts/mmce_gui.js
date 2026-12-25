MMCECEGuiEvents.register(event => {
  event.register('mmcece_testaddon:mixed_hatch', gui => {
    gui.window(240, 210).layout('absolute')
      .region('items', 10, 10, 90, 54, 4, true)
      .region('water', 114, 10, 20, 60)
      .region('player.inventory', 18, 80, 126, 90, 6, true)
      .region('player.hotbar', 28, 178, 162, 18, 9, true)
      .addExclusion(-44, 28, 40, 12)

    gui.at('background', 142, 10, 88, 16)
      .gradient(0xffc6c6c6, 0xffeeeeee, true)
    gui.at('foreground', 142, 12, 88, 12)
      .visibleWhen(s => s.has('gauge_water.amount'))
      .dynamicText(s => s.text('gauge_water.amount'), 0xff303030, false)
      .dynamicTooltip(s => 'Water ' + s.text('gauge_water.amount'))
    gui.at('behind_slots', 142, 30, 80, 6)
      .progress('gauge_water.ratio', 'left_to_right', 0xff3286bc)
    gui.at('overlay', -42, 6, 40, 16).floating()
      .button('Water', 'gauge_water.activate', a => {
        if (a.isAvailable('gauge_water.activate')) a.trigger('gauge_water.activate')
      })
    gui.at('foreground', 142, 42, 80, 14).draw((s, c) => {
      c.rectangle(0, 0, 80, 14, 0xff303030)
      c.progress(1, 1, 78, 12, s.ratio('gauge_water.ratio'), 0xff3286bc)
      c.text(3, 2, 'Water', 0xffffffff)
      c.tooltip('Water')
    })
  })

  event.register('mmcece:machine_controller', gui => {
    gui.at('overlay', -54, 8, 52, 16).floating()
      .visibleWhen(s => s.flag('controller.ready'))
      .button('Info', 'controller.toggle_info')
  })
  event.register('mmcece:upgrade_bus', gui => {
    gui.at('overlay', -54, 8, 52, 16).floating()
      .button('Next', 'upgrade.scroll_down')
  })
  event.register('mmcece:network_port', gui => {
    gui.at('overlay', -54, 8, 52, 16).floating()
      .visibleWhen(s => s.flag('network.online'))
      .text('Online', 0xffffffff, true)
  })
})

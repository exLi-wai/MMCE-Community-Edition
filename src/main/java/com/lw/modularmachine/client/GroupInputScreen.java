package com.lw.modularmachine.client;

import com.lw.modularmachine.menu.GroupInputMenu;
import com.lw.modularmachine.network.GroupInputPayloads;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/** Original 176x166 group configuration layout and shared legacy texture. */
public final class GroupInputScreen extends MachineContainerScreen<GroupInputMenu> {
  private EditBox input;
  private Button toggle;
  private GroupInputPayloads.Status displayed;

  public GroupInputScreen(GroupInputMenu menu, Inventory inventory, Component title) {
    super(menu, inventory, title, SMART_INTERFACE_TEXTURE, 166);
  }

  @Override
  protected void init() {
    super.init();
    displayed = null;
    input = addRenderableWidget(
        IntegerFields.create(font, leftPos + 73, topPos + 48, Component.translatable("menu.mmcece.group.value")));
    toggle = addRenderableWidget(
        Button.builder(Component.empty(), button -> toggle()).bounds(leftPos + 119, topPos + 60, 50, 20).build());
    addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> {
      if (minecraft != null && minecraft.gameMode != null) {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0);
      }
    }).bounds(leftPos + imageWidth, topPos + 4, 40, 20).build());
    syncStatus();
  }

  @Override
  protected void containerTick() {
    super.containerTick();
    syncStatus();
  }

  private void syncStatus() {
    var current = menu.status();
    if (current != null && current != displayed) {
      displayed = current;
      input.setValue(Integer.toString(current.preferredGroup()));
      input.setFocused(false);
    }
    boolean editable = current != null && current.editable();
    input.setEditable(editable && current.group() > 0);
    toggle.active = editable;
    toggle.setMessage(
        Component.translatable(
            current != null && current.group() > 0 ? "menu.mmcece.group.disable" : "menu.mmcece.group.enable"));
  }

  private void toggle() {
    var status = menu.status();
    if (status != null && status.editable()) {
      menu.requestGroup(status.group() > 0 ? -1 : status.preferredGroup());
    }
  }

  private void submit() {
    var status = menu.status();
    if (status == null || !status.editable() || status.group() < 0) {
      return;
    }
    int value = IntegerFields.read(input).orElse(0);
    if (value > 0 && value != status.group()) {
      menu.requestGroup(value);
      return;
    }
    input.setValue(Integer.toString(status.preferredGroup()));
  }

  @Override
  public boolean keyPressed(int key, int scanCode, int modifiers) {
    return IntegerFields
        .keyPressed(input, key, scanCode, modifiers, this::submit, () -> super.keyPressed(key, scanCode, modifiers));
  }

  @Override
  public boolean mouseClicked(double mouseX, double mouseY, int button) {
    if (button == 0 && input.isFocused() && !input.isMouseOver(mouseX, mouseY) && !toggle.isMouseOver(mouseX, mouseY)) {
      submit();
    }

    return super.mouseClicked(mouseX, mouseY, button);
  }

  @Override
  protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
    graphics.drawString(font, Component.translatable("menu.mmcece.group.title"), 4, 4, 0xFFFFFF, true);
    graphics.drawString(font, Component.translatable("menu.mmcece.group.tooltip"), 6, 24, 0xFFFFFF, true);
    graphics.drawString(font, Component.translatable("menu.mmcece.group.value"), 6, 49, 0xFFFFFF, true);
  }
}

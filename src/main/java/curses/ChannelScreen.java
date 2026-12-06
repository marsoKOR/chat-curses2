package curses;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Asks for a Twitch username when the game starts. */
public class ChannelScreen extends Screen {
    private final Screen parent;
    private EditBox box;

    public ChannelScreen(Screen parent) {
        super(Component.literal("Chat Curses"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        box = new EditBox(this.font, cx - 100, this.height / 2 - 10, 200, 20, Component.literal("Twitch name"));
        box.setMaxLength(60);
        box.setHint(Component.literal("Twitch username"));
        if (!ChatCurses.channel.isEmpty()) box.setValue(ChatCurses.channel);
        this.addRenderableWidget(box);
        this.setInitialFocus(box);
        this.addRenderableWidget(Button.builder(Component.literal("Save"), b -> save())
                .bounds(cx - 100, this.height / 2 + 18, 98, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("Skip"), b -> onClose())
                .bounds(cx + 2, this.height / 2 + 18, 98, 20).build());
    }

    private void save() {
        String name = ChatCurses.cleanName(box.getValue());
        if (name == null) {
            box.setValue("");
            box.setHint(Component.literal("Not a valid Twitch name, try again"));
            return;
        }
        ChatCurses.setChannel(name);
        onClose();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        String title = "Chat Curses: whose Twitch chat votes on the curses?";
        g.drawString(this.font, title, this.width / 2 - this.font.width(title) / 2, this.height / 2 - 40, 0xFFFFFFFF, true);
        String sub = "Type your Twitch name (or a friend's). Change it later with /curseschannel";
        g.drawString(this.font, sub, this.width / 2 - this.font.width(sub) / 2, this.height / 2 - 26, 0xFFAAAAAA, true);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }
}

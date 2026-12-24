package dev.devpanda.factorynetwork.client.screen;

import dev.devpanda.factorynetwork.util.Texts;
import dev.devpanda.bamboocef.web.api.FnWeb;
import dev.devpanda.factorynetwork.client.EditorApp;
import dev.devpanda.factorynetwork.client.menu.TerminalMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Keeps the terminal usable while the browser runtime downloads or starts. */
public final class WebEditorLoadingScreen extends Screen {
    private final Screen parent;
    private final TerminalMenu menu;
    private int ticks;

    public WebEditorLoadingScreen(Screen parent, TerminalMenu menu) {
        super(Component.literal("Manifold-Editor"));
        this.parent = parent;
        this.menu = menu;
    }

    @Override
    protected void init() {
        int y = height / 2 + 28;
        addRenderableWidget(Button.builder(Component.literal(Texts.of("msg.factorynetwork.web_editor_loading_screen.try_again")), b -> tryOpen())
                .bounds(width / 2 - 155, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal(Texts.of("msg.factorynetwork.web_editor_loading_screen.classic_editor")),
                        b -> minecraft.setScreen(new CodeScreen(parent, menu.position())))
                .bounds(width / 2 + 5, y, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal(Texts.of("msg.factorynetwork.web_editor_loading_screen.back_terminal")), b -> onClose())
                .bounds(width / 2 - 100, y + 26, 200, 20).build());
    }

    private void tryOpen() {
        EditorApp.open(minecraft, parent, menu);
    }

    @Override
    public void tick() {
        if (minecraft.player == null || minecraft.player.containerMenu != menu) {
            minecraft.setScreen(null);
            return;
        }
        if (++ticks % 20 == 0) {
            boolean preparing = switch (FnWeb.status().state()) {
                case NOT_STARTED, NOT_DOWNLOADED, READY -> true;
                default -> false;
            };
            if (preparing) tryOpen();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 48, 0x78DC8C);
        var status = FnWeb.status();
        String text = switch (status.state()) {
            case NOT_STARTED -> Texts.of("msg.factorynetwork.web_editor_loading_screen.preparing_editor");
            case NOT_DOWNLOADED -> Texts.of("msg.factorynetwork.web_editor_loading_screen.downloading_bamboocef_editor_opens_automatically_afterwards");
            case READY -> Texts.of("msg.factorynetwork.web_editor_loading_screen.opening_editor");
            case UNSUPPORTED -> Texts.of("msg.factorynetwork.web_editor_loading_screen.web_editor_not_available_on_this");
            default -> Texts.of("msg.factorynetwork.web_editor_loading_screen.bamboocef_could_not_start_editor_classic");
        };
        graphics.drawWordWrap(font, Component.literal(text), Math.max(16, width / 2 - 210),
                height / 2 - 20, Math.min(420, width - 32), 0xD3DBD5);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

package dev.gangrelay.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/** /crew settings: every option in one place, saved to config/gang_relay.properties when closed. */
final class SettingsScreen extends Screen {
    SettingsScreen() { super(Component.literal("Gang Relay settings")); }

    static boolean flag(String key, boolean def) { return Boolean.parseBoolean(Relay.cfg.getProperty(key, String.valueOf(def))); }
    static void flip(String key, boolean def) { Relay.cfg.setProperty(key, String.valueOf(!flag(key, def))); }

    @Override
    protected void init() {
        int x = width / 2 - 100, y = Math.max(28, height / 2 - 120);
        toggle(x, y, () -> "Sounds: " + onOff(Relay.sounds()), () -> flip("sounds", true));
        toggle(x, y += 24, () -> "Ping text: " + onOff(Relay.pingText()), () -> flip("ping_text", true));
        toggle(x, y += 24, () -> "Gang HUD: " + (Relay.hudHidden() ? "hidden" : "shown"), () -> flip("hud_hidden", false));
        toggle(x, y += 24, () -> "Revenge mark my killer: " + onOff(flag("revenge_mark", true)), () -> flip("revenge_mark", true));
        toggle(x, y += 24, () -> "Auto-update: " + onOff(flag("auto_update", true)), () -> flip("auto_update", true));
        stepper(x, y += 24, () -> "Low-HP alert: " + Math.round(Relay.lowHp() / 2) + " ❤",
                d -> Relay.cfg.setProperty("lowhp_hearts", String.valueOf(Math.clamp(Math.round(Relay.lowHp() / 2) + d, 1, 10))));
        stepper(x, y += 24, () -> "Marker size: " + Relay.markerScale(), d -> HudEditor.markerSize(d * 0.1f));
        addRenderableWidget(Button.builder(Component.literal("Edit layout…"), b -> minecraft.setScreen(new HudEditor())).bounds(x, y += 30, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Start ready check"), b -> { onClose(); GangRelayClient.startReadyCheck(); })
                .bounds(x + 102, y, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Marked players…"), b -> { Relay.saveConfig(); minecraft.setScreen(new TargetsScreen()); }).bounds(x, y += 24, 200, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x, y + 24, 200, 20).build());
    }

    static String onOff(boolean b) { return b ? "on" : "off"; }

    /** Full-width button whose label refreshes after each click. */
    void toggle(int x, int y, Supplier<String> label, Runnable action) {
        addRenderableWidget(Button.builder(Component.literal(label.get()), b -> { action.run(); b.setMessage(Component.literal(label.get())); })
                .bounds(x, y, 200, 20).build());
    }

    /** Label button in the middle with − / + on each side. */
    void stepper(int x, int y, Supplier<String> label, java.util.function.IntConsumer step) {
        var mid = Button.builder(Component.literal(label.get()), b -> {}).bounds(x + 24, y, 152, 20).build();
        mid.active = false;
        addRenderableWidget(Button.builder(Component.literal("−"), b -> { step.accept(-1); mid.setMessage(Component.literal(label.get())); }).bounds(x, y, 20, 20).build());
        addRenderableWidget(mid);
        addRenderableWidget(Button.builder(Component.literal("+"), b -> { step.accept(1); mid.setMessage(Component.literal(label.get())); }).bounds(x + 180, y, 20, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        g.centeredText(font, title, width / 2, Math.max(28, height / 2 - 120) - 16, 0xFFFFFFFF);
    }

    @Override
    public void onClose() {
        Relay.saveConfig();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

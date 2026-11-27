package dev.gangrelay.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Layout editor (/crew edit): drag HUD elements, drag the corner handle or scroll to resize.
 * Positions are saved as fractions of the screen so they survive GUI-scale / window-size changes.
 */
final class HudEditor extends Screen {
    static final int HANDLE = 6;
    private String dragging;
    private boolean resizing;
    private double offX, offY;
    private float startScale;
    private int startW;

    HudEditor() { super(Component.literal("Gang HUD layout")); }

    @Override
    protected void init() {
        int cx = width / 2, y = height - 50;
        addRenderableWidget(Button.builder(Component.literal("Markers −"), b -> markerSize(-0.1f)).bounds(cx - 192, y, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Markers +"), b -> markerSize(0.1f)).bounds(cx - 118, y, 70, 20).build());
        addRenderableWidget(Button.builder(pingTextLabel(), b -> {
            Relay.cfg.setProperty("ping_text", String.valueOf(!Relay.pingText()));
            b.setMessage(pingTextLabel());
        }).bounds(cx - 44, y, 88, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Reset"), b -> reset()).bounds(cx + 48, y, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(cx + 122, y, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Settings…"), b -> { Relay.saveConfig(); minecraft.setScreen(new SettingsScreen()); }).bounds(width - 84, 4, 80, 20).build());
    }

    static Component pingTextLabel() { return Component.literal("Ping text: " + (Relay.pingText() ? "on" : "off")); }

    static void markerSize(float d) {
        Relay.cfg.setProperty("marker_scale", String.valueOf(Math.round(Math.clamp(Relay.markerScale() + d, 0.2f, 2f) * 10) / 10f));
    }

    static void reset() {
        Relay.cfg.keySet().removeIf(k -> k.toString().startsWith("hud_") && !k.equals("hud_hidden"));
        Relay.cfg.setProperty("marker_scale", "0.5");
        Relay.cfg.remove("ping_text");
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {} // keep the game visible

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        g.centeredText(font, "Drag to move · drag the corner or scroll to resize · marker size " + Relay.markerScale() + " (preview in the middle)", width / 2, 6, 0xFFFFFFFF);
        for (var e : Hud.bounds.entrySet()) {
            int[] b = e.getValue();
            boolean hot = e.getKey().equals(dragging) || inside(b, mx, my);
            int c = hot ? 0xFFFFFF55 : 0xAAFFFFFF;
            g.fill(b[0] - 1, b[1] - 1, b[0] + b[2] + 1, b[1], c);
            g.fill(b[0] - 1, b[1] + b[3], b[0] + b[2] + 1, b[1] + b[3] + 1, c);
            g.fill(b[0] - 1, b[1], b[0], b[1] + b[3], c);
            g.fill(b[0] + b[2], b[1], b[0] + b[2] + 1, b[1] + b[3], c);
            g.fill(b[0] + b[2] - HANDLE, b[1] + b[3] - HANDLE, b[0] + b[2], b[1] + b[3], c); // resize handle
        }
    }

    static boolean inside(int[] b, double x, double y) { return x >= b[0] && x <= b[0] + b[2] && y >= b[1] && y <= b[1] + b[3]; }

    static boolean onHandle(int[] b, double x, double y) {
        return x >= b[0] + b[2] - HANDLE - 2 && x <= b[0] + b[2] + 2 && y >= b[1] + b[3] - HANDLE - 2 && y <= b[1] + b[3] + 2;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent ev, boolean doubleClick) {
        if (super.mouseClicked(ev, doubleClick)) return true;
        for (var e : Hud.bounds.entrySet()) {
            int[] b = e.getValue();
            if (onHandle(b, ev.x(), ev.y()) || inside(b, ev.x(), ev.y())) {
                dragging = e.getKey();
                resizing = onHandle(b, ev.x(), ev.y());
                offX = ev.x() - b[0];
                offY = ev.y() - b[1];
                startScale = Hud.scale(dragging);
                startW = Math.max(1, b[2]);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent ev, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(ev, dx, dy);
        int[] b = Hud.bounds.get(dragging);
        if (resizing) Hud.setScale(dragging, startScale * (float) Math.max(10, ev.x() - b[0]) / startW);
        else Hud.setPos(dragging, (float) ((ev.x() - offX) / width), (float) ((ev.y() - offY) / height));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent ev) {
        dragging = null;
        return super.mouseReleased(ev);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        for (var e : Hud.bounds.entrySet())
            if (inside(e.getValue(), mx, my)) { Hud.setScale(e.getKey(), Hud.scale(e.getKey()) + (float) sy * 0.1f); return true; }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void onClose() {
        Relay.saveConfig();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

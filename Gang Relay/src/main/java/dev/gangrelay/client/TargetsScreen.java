package dev.gangrelay.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Objects;

/**
 * /crew targets: every marked player, seen or not, with Unmark buttons. Your own marks can always be removed;
 * the leader can remove anyone's (the relay enforces the same rule).
 */
final class TargetsScreen extends Screen {
    private int shownMarks = -1;

    TargetsScreen() { super(Component.literal("Marked players")); }

    static boolean canUnmark(String marker) {
        return Objects.equals(marker, Relay.you) || Objects.equals(Relay.you, Relay.leader);
    }

    static void unmark(String target) {
        var m = Relay.msg("mark");
        m.addProperty("target", target);
        m.addProperty("on", false);
        Relay.send(m);
    }

    @Override
    protected void init() {
        shownMarks = Relay.marks.size();
        int x = width / 2 - 130, y = 40;
        for (var e : Relay.marks.entrySet()) {
            String target = e.getKey(), marker = e.getValue();
            var b = Button.builder(Component.literal("Unmark"), btn -> unmark(target)).bounds(x + 200, y, 60, 18).build();
            b.active = canUnmark(marker);
            addRenderableWidget(b);
            y += 22;
            if (y > height - 60) break; // ponytail: no scrolling; 30 marks max and they rarely pile up
        }
        boolean leader = Objects.equals(Relay.you, Relay.leader);
        addRenderableWidget(Button.builder(Component.literal(leader ? "Clear all" : "Clear mine"), b ->
                Relay.marks.forEach((t, by) -> { if (canUnmark(by)) unmark(t); })).bounds(width / 2 - 102, height - 34, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(width / 2 + 2, height - 34, 100, 20).build());
    }

    @Override
    public void tick() {
        if (Relay.marks.size() != shownMarks) rebuildWidgets(); // marks changed (ours or a teammate's): refresh rows
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        g.centeredText(font, title, width / 2, 14, 0xFFFFFFFF);
        if (!Relay.connected()) { g.centeredText(font, "You're not in a party.", width / 2, 44, 0xFFAAAAAA); return; }
        if (Relay.marks.isEmpty()) { g.centeredText(font, "Nobody is marked.", width / 2, 44, 0xFFAAAAAA); return; }
        int x = width / 2 - 130, y = 45;
        for (var e : Relay.marks.entrySet()) {
            var ent = minecraft.level == null ? null : minecraft.level.players().stream()
                    .filter(p -> GangRelayClient.uuid(p).equals(e.getKey())).findFirst().orElse(null);
            String state = ent == null ? "not in range" : GangRelayClient.canSee(ent) ? "◉ in sight" : "nearby, hidden";
            g.text(font, "⚔ " + GangRelayClient.playerName(e.getKey()), x, y, Hud.argb(Relay.color(e.getValue()), 0xFF), true);
            g.text(font, "by " + Relay.nameOf(e.getValue()) + " · " + state, x + 90, y, 0xFFAAAAAA, true);
            y += 22;
            if (y > height - 55) break;
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}

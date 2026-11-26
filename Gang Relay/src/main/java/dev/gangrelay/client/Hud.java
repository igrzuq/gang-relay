package dev.gangrelay.client;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.Map;
import java.util.Objects;

/** Everything is drawn as 2D HUD projected from world positions: no custom 3D rendering, survives MC updates better. */
final class Hud {
    static final Map<String, String> ICON = Map.of("enemy", "⚔", "go", "➜", "retreat", "⟲", "defend", "⛨", "death", "☠", "help", "✚");
    static final Map<String, Integer> KIND_COLOR = Map.of("enemy", 0xFF5555, "go", 0x55FF55, "retreat", 0xFFAA00, "defend", 0x55AAFF, "death", 0xAAAAAA, "help", 0xFF55FF);
    static final double HIDE_NEAR = 16; // teammate closer than this: no floating marker (outline shows them instead)
    static final Map<String, Vec3> smooth = new java.util.HashMap<>();
    static long lastFrame;
    static final int WHITE = 0xFFFFFFFF;

    static void draw(GuiGraphicsExtractor g, DeltaTracker delta) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || !Relay.connected() || Relay.hudHidden()) return;
        var cam = mc.gameRenderer.getMainCamera();
        if (!cam.isInitialized()) return;
        Matrix4f m = cam.getViewRotationProjectionMatrix(new Matrix4f());
        Vec3 cp = cam.position();
        String dim = mc.level.dimension().identifier().toString();
        long now = System.currentTimeMillis();

        // smooth: glide displayed positions toward the latest update (updates come 3x/s)
        float dt = lastFrame == 0 ? 0 : Math.min((now - lastFrame) / 1000f, 0.25f);
        lastFrame = now;
        smooth.keySet().retainAll(Relay.members.keySet());

        // teammates: loaded entity position if we have it (exact), else relayed position (smoothed)
        for (var mem : Relay.members.values()) {
            if (mem.pos() == null || !dim.equals(mem.dim())) continue;
            var ent = mc.level.players().stream().filter(p -> GangRelayClient.uuid(p).equals(mem.uuid())).findFirst();
            Vec3 target = ent.map(e -> e.position()).orElse(mem.pos());
            Vec3 shown = smooth.merge(mem.uuid(), target, (old, t) -> old.distanceTo(t) > 64 ? t : old.lerp(t, Math.min(1, dt * 10)));
            if (shown.distanceTo(mc.player.position()) < HIDE_NEAR) continue;
            Vec3 at = shown.add(0, 2.3, 0);
            boolean stale = now - mem.seen() > 12000;
            boolean low = mem.hp() > 0 && mem.hp() <= Relay.lowHp();
            boolean flash = low && (now / 300) % 2 == 0;
            int col = argb(flash ? 0xFF3030 : Relay.color(mem.uuid()), stale ? 0x80 : 0xFF);
            String label = (mem.uuid().equals(Relay.leader) ? "★" : "") + mem.name() + (mem.combat() ? " ⚔" : "")
                    + (low ? " ✚" : "") + " " + Math.round(at.distanceTo(cp)) + "m";
            marker(g, mc, m, cp, at, "▼", label, col, true);
        }

        // rally point: stays until the leader clears it
        if (Relay.rally != null && dim.equals(Relay.rallyDim))
            marker(g, mc, m, cp, Relay.rally.add(0, 1, 0), "⚑", "RALLY " + Math.round(Relay.rally.distanceTo(cp)) + "m", 0xFFFFD700, true);

        // marked enemies: small label over their head, only while we can actually see them (no edge arrows)
        if (!Relay.marks.isEmpty()) for (var p : mc.level.players()) {
            String by = Relay.marks.get(GangRelayClient.uuid(p));
            if (by == null || !GangRelayClient.canSee(p)) continue;
            Vec3 at = p.position().add(0, p.getBbHeight() + 0.8, 0);
            marker(g, mc, m, cp, at, "⚔", p.getName().getString(), argb(Relay.color(by), 0xFF), false);
        }

        // pings fade over 10s
        for (var p : Relay.pings) {
            int alpha = (int) (255 * Math.max(0.25, 1 - (now - p.at()) / 10_000.0));
            int col = argb(KIND_COLOR.getOrDefault(p.kind(), 0xFFFFFF), alpha);
            String label = Relay.nameOf(p.uuid()) + " · " + Math.round(p.pos().distanceTo(cp)) + "m";
            marker(g, mc, m, cp, p.pos(), ICON.getOrDefault(p.kind(), "!"), label, col, true);
        }

        sidebar(g, mc);
        if (GangRelayClient.wheelOpen) wheel(g, mc);
        // bottom-right, clear of the chat box (left) and hotbar (centre)
        if (GangRelayClient.partyChatMode) {
            String s = "[Party chat]";
            g.text(mc.font, s, g.guiWidth() - mc.font.width(s) - 4, g.guiHeight() - 26, 0xFF55FFFF, true);
        }
    }

    /** Projects a world point; on-screen draws icon+label, off-screen clamps an arrow to the screen edge. */
    static void marker(GuiGraphicsExtractor g, Minecraft mc, Matrix4f m, Vec3 cp, Vec3 at, String icon, String label, int col, boolean edge) {
        Vector4f v = m.transform(new Vector4f((float) (at.x - cp.x), (float) (at.y - cp.y), (float) (at.z - cp.z), 1f));
        int w = g.guiWidth(), h = g.guiHeight();
        boolean behind = v.w <= 0.01f;
        float nx = v.x / Math.abs(v.w), ny = v.y / Math.abs(v.w);
        if (!behind && Math.abs(nx) <= 1 && Math.abs(ny) <= 1) {
            scaled(g, (nx + 1) / 2 * w, (1 - ny) / 2 * h, () -> {
                g.centeredText(mc.font, icon, 0, -10, col);
                g.centeredText(mc.font, label, 0, 0, col);
            });
            return;
        }
        if (!edge) return;
        if (behind) { nx = -nx; ny = -ny; }
        float s = Math.max(Math.abs(nx), Math.abs(ny));
        if (s < 1e-4f) { nx = 0; ny = -1; s = 1; }
        nx /= s; ny /= s;
        int sx = (int) Math.clamp((nx + 1) / 2 * w, 12, w - 12), sy = (int) Math.clamp((1 - ny) / 2 * h, 12, h - 12);
        String arrow = Math.abs(nx) >= Math.abs(ny) ? (nx > 0 ? "▶" : "◀") : (ny > 0 ? "▲" : "▼");
        scaled(g, sx, sy, () -> g.centeredText(mc.font, arrow, 0, -4, col));
    }

    /** Draw at (x, y) shrunk by marker_scale from config (default 0.5) so markers don't cover the screen. */
    static void scaled(GuiGraphicsExtractor g, float x, float y, Runnable draw) {
        float s = Relay.markerScale();
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(s, s);
        draw.run();
        g.pose().popMatrix();
    }

    static final Identifier HEART_FULL = Identifier.withDefaultNamespace("hud/heart/full");
    static final Identifier HEART_HALF = Identifier.withDefaultNamespace("hud/heart/half");
    static final Identifier HEART_EMPTY = Identifier.withDefaultNamespace("hud/heart/container");

    static void sidebar(GuiGraphicsExtractor g, Minecraft mc) {
        int y = 4;
        var me = mc.player;
        String myId = Objects.requireNonNullElse(Relay.you, GangRelayClient.uuid(me));
        y = row(g, mc, y, myId, Objects.equals(Relay.you, Relay.leader), me.getName().getString(), me.getHealth(), me.getMaxHealth(), me.getAbsorptionAmount(),
                GangRelayClient.lastHurt > System.currentTimeMillis() - 8000, "");
        for (var mem : Relay.members.values()) {
            String dist = mem.pos() == null ? "" : Math.round(mem.pos().distanceTo(me.position())) + "m";
            y = row(g, mc, y, mem.uuid(), mem.uuid().equals(Relay.leader), mem.name(), mem.hp(), mem.maxHp(), mem.abs(), mem.combat(), dist);
        }
        if (Relay.marks.isEmpty()) return;
        y += 3;
        g.text(mc.font, "Targets", 4, y, 0xFFAAAAAA, true);
        y += 10;
        for (var e : Relay.marks.entrySet()) {
            var ent = mc.level.players().stream().filter(p -> GangRelayClient.uuid(p).equals(e.getKey())).findFirst();
            boolean seen = ent.isPresent() && GangRelayClient.canSee(ent.get());
            String line = "⚔ " + GangRelayClient.playerName(e.getKey()) + (seen ? " ◉" : "") + "  by " + Relay.nameOf(e.getValue());
            g.fill(2, y - 1, 6 + mc.font.width(line), y + 9, 0x60000000);
            g.text(mc.font, line, 4, y, argb(Relay.color(e.getValue()), 0xFF), true);
            y += 10;
        }
    }

    static final Identifier HEART_GOLD = Identifier.withDefaultNamespace("hud/heart/absorbing_full");
    static final Identifier HEART_GOLD_HALF = Identifier.withDefaultNamespace("hud/heart/absorbing_half");

    /** Row: 16px head | name + distance, hearts underneath (10 per line, golden absorption after red, max 2 lines). */
    static int row(GuiGraphicsExtractor g, Minecraft mc, int y, String uuid, boolean leader, String name,
                   float hp, float max, float abs, boolean combat, String dist) {
        int red = (int) Math.ceil(Math.max(max, 1) / 2), gold = (int) Math.ceil(abs / 2), slots = red + gold;
        boolean asText = slots > 20; // e.g. 100 max HP: hearts would be unreadable
        int lines = asText ? 1 : (slots + 9) / 10, h = 12 + lines * 7;

        g.fill(2, y - 2, 112, y + h, 0x60000000);
        PlayerFaceExtractor.extractRenderState(g, skin(mc, uuid), 4, y, 16);
        g.text(mc.font, (leader ? "★" : "") + name, 23, y, argb(Relay.color(uuid), 0xFF), true);
        String right = (combat ? "⚔ " : "") + dist;
        g.text(mc.font, right, 110 - mc.font.width(right), y, combat ? 0xFFFF5555 : WHITE, true);

        if (asText) {
            String t = "❤ " + Math.round(hp) + "/" + Math.round(max) + (abs > 0 ? "  +" + Math.round(abs) : "");
            g.text(mc.font, t, 23, y + 10, hp <= 6 ? 0xFFFF5555 : 0xFFFF8888, true);
            return y + h + 3;
        }
        g.pose().pushMatrix();
        g.pose().translate(23, y + 10);
        g.pose().scale(0.75f, 0.75f);
        int halves = Math.round(Math.max(hp, 0)), goldHalves = Math.round(abs);
        for (int i = 0; i < slots; i++) {
            int x = (i % 10) * 8, yy = (i / 10) * 9;
            if (i < red) {
                g.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_EMPTY, x, yy, 9, 9);
                if (halves >= i * 2 + 2) g.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_FULL, x, yy, 9, 9);
                else if (halves == i * 2 + 1) g.blitSprite(RenderPipelines.GUI_TEXTURED, HEART_HALF, x, yy, 9, 9);
            } else {
                int j = i - red;
                g.blitSprite(RenderPipelines.GUI_TEXTURED, goldHalves >= j * 2 + 2 ? HEART_GOLD : HEART_GOLD_HALF, x, yy, 9, 9);
            }
        }
        g.pose().popMatrix();
        return y + h + 3;
    }

    /** Skin from the tab list (anyone on this server), else the default skin for that uuid. */
    static PlayerSkin skin(Minecraft mc, String uuid) {
        var id = GangRelayClient.toUuid(uuid);
        var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(id);
        return info != null ? info.getSkin() : DefaultPlayerSkin.get(id);
    }

    static void wheel(GuiGraphicsExtractor g, Minecraft mc) {
        int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2, r = 40;
        int[][] off = {{0, -r}, {r, 0}, {0, r}, {-r, 0}};
        int chosen = GangRelayClient.wheelChoice();
        for (int i = 0; i < 4; i++) {
            String k = GangRelayClient.WHEEL[i];
            int col = argb(KIND_COLOR.get(k), i == chosen ? 0xFF : 0x90);
            if (i == chosen) g.fill(cx + off[i][0] - 26, cy + off[i][1] - 12, cx + off[i][0] + 26, cy + off[i][1] + 12, 0x80000000);
            g.centeredText(mc.font, ICON.get(k), cx + off[i][0], cy + off[i][1] - 9, col);
            g.centeredText(mc.font, k.toUpperCase(), cx + off[i][0], cy + off[i][1] + 1, col);
        }
    }

    static int argb(int rgb, int alpha) { return (alpha << 24) | (rgb & 0xFFFFFF); }
}

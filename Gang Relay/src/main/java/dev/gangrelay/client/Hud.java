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
    static final Map<String, String> ICON = Map.of("enemy", "⚔", "go", "➜", "retreat", "⟲", "defend", "⛨", "death", "☠", "help", "✚", "here", "✦");
    static final Map<String, Integer> KIND_COLOR = Map.of("enemy", 0xFF5555, "go", 0x55FF55, "retreat", 0xFFAA00, "defend", 0x55AAFF, "death", 0xAAAAAA, "help", 0xFF55FF, "here", 0x55FFFF);
    static final double HIDE_NEAR = 16; // teammate closer than this: no floating marker (outline shows them instead)
    static final Map<String, Vec3> smooth = new java.util.HashMap<>();
    static long lastFrame;
    static final int WHITE = 0xFFFFFFFF;

    static void draw(GuiGraphicsExtractor g, DeltaTracker delta) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        boolean editing = mc.screen instanceof HudEditor;
        if (!editing && (!Relay.connected() || Relay.hudHidden())) { bounds.clear(); return; }
        var cam = mc.gameRenderer.getMainCamera();
        if (!cam.isInitialized()) return;
        Matrix4f m = cam.getViewRotationProjectionMatrix(new Matrix4f());
        Vec3 cp = cam.position();
        String dim = GangRelayClient.worldId(); // same server + subserver + dimension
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
        if (!Relay.marks.isEmpty() || Relay.focus != null) for (var p : mc.level.players()) {
            String id = GangRelayClient.uuid(p), by = Relay.marks.get(id);
            boolean focus = id.equals(Relay.focus);
            if ((by == null && !focus) || !GangRelayClient.canSee(p)) continue;
            Vec3 at = p.position().add(0, p.getBbHeight() + 0.8, 0);
            if (focus) marker(g, mc, m, cp, at, "◎", "FOCUS " + p.getName().getString(), argb(GangRelayClient.focusColor(), 0xFF), false);
            else marker(g, mc, m, cp, at, "⚔", p.getName().getString(), argb(Relay.color(by), 0xFF), false);
        }

        // pings fade over their lifetime (10s, shared coordinates 60s)
        for (var p : Relay.pings) {
            if (!dim.equals(p.dim())) continue;
            int alpha = (int) (255 * Math.max(0.25, 1 - (now - p.at()) / (double) GangRelayClient.pingLife(p)));
            int col = argb(KIND_COLOR.getOrDefault(p.kind(), 0xFFFFFF), alpha);
            String label = Relay.nameOf(p.uuid()) + " · " + Math.round(p.pos().distanceTo(cp)) + "m";
            marker(g, mc, m, cp, p.pos(), ICON.getOrDefault(p.kind(), "!"), Relay.pingText() ? label : null, col, true);
        }

        // editor preview: a sample ping and teammate marker at the current marker size / ping style
        if (editing) {
            int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2 - 30;
            scaled(g, cx - 50, cy, () -> sampleMarker(g, mc, ICON.get("enemy"), Relay.pingText() ? "Teammate · 42m" : null, argb(KIND_COLOR.get("enemy"), 0xFF)));
            scaled(g, cx + 50, cy, () -> sampleMarker(g, mc, "▼", "Teammate 42m", argb(0x55FFFF, 0xFF)));
        }

        if (GangRelayClient.wheelOpen) wheel(g, mc, GangRelayClient.wheelChoice());

        // movable elements: drawn at their saved position/scale (see HudEditor)
        placed(g, "sidebar", 0, 0, (gg) -> sidebar(gg, mc, editing));
        if (Relay.focus != null || editing) placed(g, "focus", 0.42f, 0.02f, (gg) -> {
            String s = "◎ FOCUS: " + (Relay.focus == null ? "Enemy" : GangRelayClient.playerName(Relay.focus));
            gg.fill(0, 0, mc.font.width(s) + 8, 13, 0x90000000);
            gg.text(mc.font, s, 4, 3, argb(GangRelayClient.focusColor(), 0xFF), true);
            return new int[]{mc.font.width(s) + 8, 13};
        });
        else bounds.remove("focus");
        if (!Relay.marks.isEmpty() || editing) placed(g, "targets", 0, 0.45f, (gg) -> targets(gg, mc, editing));
        else bounds.remove("targets");
        if (!feed.isEmpty() || editing) placed(g, "feed", 1, 0, (gg) -> feed(gg, mc, editing));
        else bounds.remove("feed");
        if (now < Relay.readyShowUntil || editing) placed(g, "ready", 0.4f, 0.06f, (gg) -> ready(gg, mc, editing));
        else bounds.remove("ready");
        // bottom-right, clear of the chat box (left) and hotbar (centre)
        if (GangRelayClient.partyChatMode || editing) placed(g, "chat", 1, 0.9f, (gg) -> {
            String s = "[Party chat]";
            gg.text(mc.font, s, 2, 2, 0xFF55FFFF, true);
            return new int[]{mc.font.width(s) + 4, 12};
        });
        else bounds.remove("chat");
    }

    static void sampleMarker(GuiGraphicsExtractor g, Minecraft mc, String icon, String label, int col) {
        if (label == null) { g.centeredText(mc.font, icon, 0, -4, col); return; }
        g.centeredText(mc.font, icon, 0, -10, col);
        g.centeredText(mc.font, label, 0, 0, col);
    }

    /** Projects a world point; on-screen draws icon (+ label unless null), off-screen clamps an arrow to the screen edge. */
    static void marker(GuiGraphicsExtractor g, Minecraft mc, Matrix4f m, Vec3 cp, Vec3 at, String icon, String label, int col, boolean edge) {
        Vector4f v = m.transform(new Vector4f((float) (at.x - cp.x), (float) (at.y - cp.y), (float) (at.z - cp.z), 1f));
        int w = g.guiWidth(), h = g.guiHeight();
        boolean behind = v.w <= 0.01f;
        float nx = v.x / Math.abs(v.w), ny = v.y / Math.abs(v.w);
        if (!behind && Math.abs(nx) <= 1 && Math.abs(ny) <= 1) {
            scaled(g, (nx + 1) / 2 * w, (1 - ny) / 2 * h, () -> sampleMarker(g, mc, icon, label, col));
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

    // --- movable layout ---
    static final Map<String, int[]> bounds = new java.util.HashMap<>(); // id -> screen x, y, w, h (for the editor)
    static final Map<String, int[]> lastSize = new java.util.HashMap<>(); // id -> unscaled w, h from last frame

    static float cfgF(String k, float def) {
        try { return Float.parseFloat(Relay.cfg.getProperty(k, String.valueOf(def))); } catch (NumberFormatException e) { return def; }
    }
    static float scale(String id) { return Math.clamp(cfgF("hud_" + id + "_s", 1f), 0.5f, 3f); }
    static void setScale(String id, float s) { Relay.cfg.setProperty("hud_" + id + "_s", String.valueOf(Math.clamp(s, 0.5f, 3f))); }
    static void setPos(String id, float fx, float fy) {
        Relay.cfg.setProperty("hud_" + id + "_x", String.valueOf(Math.clamp(fx, 0f, 1f)));
        Relay.cfg.setProperty("hud_" + id + "_y", String.valueOf(Math.clamp(fy, 0f, 1f)));
    }

    /** Draws an element at its saved place (fractions of the screen, clamped on-screen). draw returns its unscaled {w, h}. */
    static void placed(GuiGraphicsExtractor g, String id, float defX, float defY, java.util.function.Function<GuiGraphicsExtractor, int[]> draw) {
        float s = scale(id);
        int[] size = lastSize.getOrDefault(id, new int[]{100, 20});
        int sw = g.guiWidth(), sh = g.guiHeight();
        float x = Math.clamp(cfgF("hud_" + id + "_x", defX) * sw, 0, Math.max(0, sw - size[0] * s));
        float y = Math.clamp(cfgF("hud_" + id + "_y", defY) * sh, 0, Math.max(0, sh - size[1] * s));
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(s, s);
        int[] drawn = draw.apply(g);
        g.pose().popMatrix();
        lastSize.put(id, drawn);
        bounds.put(id, new int[]{(int) x, (int) y, Math.round(drawn[0] * s), Math.round(drawn[1] * s)});
    }

    /** Party list in local coords from (0,0). Returns {width, height}. */
    static int[] sidebar(GuiGraphicsExtractor g, Minecraft mc, boolean editing) {
        int y = 4;
        var me = mc.player;
        String myId = Objects.requireNonNullElse(Relay.you, GangRelayClient.uuid(me));
        y = row(g, mc, y, myId, Objects.equals(Relay.you, Relay.leader), me.getName().getString(), me.getHealth(), me.getMaxHealth(), me.getAbsorptionAmount(),
                GangRelayClient.lastHurt > System.currentTimeMillis() - 8000 || !GangRelayClient.foe().isEmpty(), GangRelayClient.foe(), "", false);
        for (var mem : Relay.members.values()) {
            String dist = mem.pos() == null ? "" : !GangRelayClient.worldId().equals(mem.dim()) ? "away" : Math.round(mem.pos().distanceTo(me.position())) + "m";
            y = row(g, mc, y, mem.uuid(), mem.uuid().equals(Relay.leader), mem.name(), mem.hp(), mem.maxHp(), mem.abs(), mem.combat(), mem.foe(), dist, mem.afk());
        }
        long now = System.currentTimeMillis();
        Relay.gone.values().removeIf(x -> now - x.at() > 30 * 60_000);
        for (var x : Relay.gone.values()) {
            String t = x.name() + "  offline " + Math.max(1, (now - x.at()) / 60_000) + "m";
            g.fill(2, y - 2, W, y + 9, 0x40000000);
            g.text(mc.font, t, 4, y, 0xFF808080, true);
            y += 12;
        }
        if (editing && Relay.members.isEmpty()) { // preview rows so there's something to place
            y = row(g, mc, y, "00000000000000000000000000000001", false, "Teammate", 14, 20, 4, true, "Enemy", "42m", false);
            y = row(g, mc, y, "00000000000000000000000000000002", false, "Teammate", 5, 20, 0, false, "", "130m", true);
        }
        return new int[]{W + 2, y};
    }

    /** Marked enemies list. Returns {w, h}. In the editor with no marks: sample rows. */
    static int[] targets(GuiGraphicsExtractor g, Minecraft mc, boolean editing) {
        java.util.List<String[]> rows = new java.util.ArrayList<>(); // text, marker uuid
        for (var e : Relay.marks.entrySet()) {
            var ent = mc.level.players().stream().filter(p -> GangRelayClient.uuid(p).equals(e.getKey())).findFirst();
            boolean seen = ent.isPresent() && GangRelayClient.canSee(ent.get());
            rows.add(new String[]{"⚔ " + GangRelayClient.playerName(e.getKey()) + (seen ? " ◉" : "") + "  by " + Relay.nameOf(e.getValue()), e.getValue()});
        }
        if (rows.isEmpty() && editing) {
            rows.add(new String[]{"⚔ Enemy ◉  by Teammate", "00000000000000000000000000000001"});
            rows.add(new String[]{"⚔ Enemy  by You", "00000000000000000000000000000002"});
        }
        int w = 0, y = 2;
        g.text(mc.font, "Targets", 4, y, 0xFFAAAAAA, true);
        y += 10;
        for (String[] r : rows) w = Math.max(w, mc.font.width(r[0]));
        for (String[] r : rows) {
            g.fill(2, y - 1, 6 + w, y + 9, 0x60000000);
            g.text(mc.font, r[0], 4, y, argb(Relay.color(r[1]), 0xFF), true);
            y += 10;
        }
        return new int[]{Math.max(w + 8, 60), y};
    }

    /** Ready check box: countdown, count, one line per member with ✔ / ✖ / … */
    static int[] ready(GuiGraphicsExtractor g, Minecraft mc, boolean editing) {
        long now = System.currentTimeMillis();
        boolean preview = editing && now >= Relay.readyShowUntil;
        java.util.List<String[]> rows = new java.util.ArrayList<>(); // name, state, uuid
        if (preview) {
            rows.add(new String[]{"You", "y", "00000000000000000000000000000003"});
            rows.add(new String[]{"Teammate", "n", "00000000000000000000000000000001"});
            rows.add(new String[]{"Teammate", "?", "00000000000000000000000000000002"});
        } else {
            String me = java.util.Objects.requireNonNullElse(Relay.you, "");
            rows.add(new String[]{mc.getUser().getName(), state(me), me});
            for (var mem : Relay.members.values()) rows.add(new String[]{mem.name(), state(mem.uuid()), mem.uuid()});
        }
        long yes = rows.stream().filter(r -> r[1].equals("y")).count();
        boolean open = preview || Relay.readyOpen();
        String head = open ? "READY CHECK " + (preview ? 24 : (Relay.readyUntil - now + 999) / 1000) + "s" : "READY CHECK done";
        String count = yes + "/" + rows.size() + " ready";
        String keys = GangRelayClient.readyYesKey.getTranslatedKeyMessage().getString() + " ✔  " + GangRelayClient.readyNoKey.getTranslatedKeyMessage().getString() + " ✖";
        int w = Math.max(110, Math.max(mc.font.width(head + "  " + count), mc.font.width(keys)) + 8);
        int h = 24 + rows.size() * 10 + (open ? 10 : 0);
        g.fill(0, 0, w, h, 0x90000000);
        g.text(mc.font, head, 4, 3, 0xFFFFFF55, true);
        g.text(mc.font, count, w - 4 - mc.font.width(count), 3, yes == rows.size() ? 0xFF55FF55 : WHITE, true);
        int y = 15;
        for (String[] r : rows) {
            String mark = r[1].equals("y") ? "✔" : r[1].equals("n") ? "✖" : "…";
            int col = r[1].equals("y") ? 0xFF55FF55 : r[1].equals("n") ? 0xFFFF5555 : 0xFFAAAAAA;
            g.text(mc.font, mark, 4, y, col, true);
            g.text(mc.font, r[0], 16, y, argb(Relay.color(r[2]), 0xFF), true);
            y += 10;
        }
        if (open) g.text(mc.font, keys, 4, y + 2, 0xFFAAAAAA, true);
        return new int[]{w, h};
    }

    static String state(String uuid) {
        Boolean b = Relay.readyAnswers.get(uuid);
        return b == null ? "?" : b ? "y" : "n";
    }

    // --- kill feed: last few lines, each fades out after 10s ---
    record FeedLine(String text, int color, long at) {}
    static final java.util.Deque<FeedLine> feed = new java.util.ArrayDeque<>();

    static void addFeed(String text, int color) {
        feed.addFirst(new FeedLine(text, color, System.currentTimeMillis()));
        while (feed.size() > 5) feed.removeLast();
    }

    static int[] feed(GuiGraphicsExtractor g, Minecraft mc, boolean editing) {
        long now = System.currentTimeMillis();
        feed.removeIf(l -> now - l.at() > 10_000);
        var lines = new java.util.ArrayList<>(feed);
        if (lines.isEmpty() && editing) {
            lines.add(new FeedLine("⚔ Teammate killed Enemy", 0x55FF55, now));
            lines.add(new FeedLine("☠ Teammate was killed by Enemy", 0xFF5555, now));
        }
        int w = 0, y = 2;
        for (var l : lines) w = Math.max(w, mc.font.width(l.text()));
        for (var l : lines) {
            int alpha = (int) (255 * Math.clamp(1 - (now - l.at() - 7000) / 3000.0, 0.1, 1)); // fade over the last 3s
            g.fill(2, y - 1, 6 + w, y + 9, (alpha / 3) << 24);
            g.text(mc.font, l.text(), 4, y, argb(l.color(), alpha), true);
            y += 10;
        }
        return new int[]{Math.max(w + 8, 60), Math.max(y, 12)};
    }

    static final Identifier HEART_GOLD = Identifier.withDefaultNamespace("hud/heart/absorbing_full");
    static final Identifier HEART_GOLD_HALF = Identifier.withDefaultNamespace("hud/heart/absorbing_half");

    static final int W = 150; // sidebar width (room for "⚔ EnemyName 42m")

    /** Row: 16px head | name + distance, hearts underneath (10 per line, golden absorption after red, max 2 lines). */
    static int row(GuiGraphicsExtractor g, Minecraft mc, int y, String uuid, boolean leader, String name,
                   float hp, float max, float abs, boolean combat, String foe, String dist, boolean afk) {
        int red = (int) Math.ceil(Math.max(max, 1) / 2), gold = (int) Math.ceil(abs / 2), slots = red + gold;
        boolean asText = slots > 20; // e.g. 100 max HP: hearts would be unreadable
        int lines = asText ? 1 : (slots + 9) / 10, h = 12 + lines * 7;

        g.fill(2, y - 2, W, y + h, 0x60000000);
        PlayerFaceExtractor.extractRenderState(g, skin(mc, uuid), 4, y, 16);
        g.text(mc.font, (leader ? "★" : "") + name, 23, y, afk ? 0xFF808080 : argb(Relay.color(uuid), 0xFF), true);
        String right = (afk ? "AFK " : combat ? "⚔ " + (foe.isEmpty() ? "" : foe + " ") : "") + dist; // "fighting X": the enemy they last hit
        g.text(mc.font, right, W - 2 - mc.font.width(right), y, afk ? 0xFF808080 : combat ? 0xFFFF5555 : WHITE, true);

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

    static void wheel(GuiGraphicsExtractor g, Minecraft mc, int chosen) {
        int cx = g.guiWidth() / 2, cy = g.guiHeight() / 2, r = 40;
        int[][] off = {{0, -r}, {r, 0}, {0, r}, {-r, 0}};
        for (int i = 0; i < 4; i++) {
            String k = GangRelayClient.WHEEL[i];
            int col = argb(KIND_COLOR.get(k), i == chosen ? 0xFF : 0x90);
            if (i == chosen) g.fill(cx + off[i][0] - 26, cy + off[i][1] - 12, cx + off[i][0] + 26, cy + off[i][1] + 12, 0x80000000);
            g.centeredText(mc.font, ICON.get(k), cx + off[i][0], cy + off[i][1] - 9, col);
            g.centeredText(mc.font, k.toUpperCase(), cx + off[i][0], cy + off[i][1] + 1, col);
        }
        // selector dot
        int dx = (int) (GangRelayClient.wheelX * 2), dy = (int) (GangRelayClient.wheelY * 2);
        g.fill(cx + dx - 2, cy + dy - 2, cx + dx + 2, cy + dy + 2, 0xFFFFFFFF);
    }

    static int argb(int rgb, int alpha) { return (alpha << 24) | (rgb & 0xFFFFFF); }
}

package dev.gangrelay.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public class GangRelayClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("gang_relay");
    static final String[] WHEEL = {"enemy", "go", "retreat", "defend"}; // up, right, down, left
    public static boolean wheelOpen;
    static double wheelX, wheelY; // selector offset in "degrees" of mouse movement
    static Vec3 wheelTarget;      // block looked at when the wheel opened

    /** Called by TurnMixin instead of turning the camera while the wheel is held. */
    public static void steerWheel(double dx, double dy) {
        wheelX = Math.clamp(wheelX + dx, -15, 15);
        wheelY = Math.clamp(wheelY + dy, -15, 15);
    }

    /** 0 up, 1 right, 2 down, 3 left, -1 centre. */
    static int wheelChoice() {
        if (wheelX * wheelX + wheelY * wheelY < 9) return -1;
        if (Math.abs(wheelX) > Math.abs(wheelY)) return wheelX > 0 ? 1 : 3;
        return wheelY < 0 ? 0 : 2;
    }

    static final KeyMapping.Category CAT = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("gang_relay", "keys"));
    static final KeyMapping wheelKey = key("wheel", GLFW.GLFW_KEY_G);
    static final KeyMapping markKey = key("mark", GLFW.GLFW_KEY_V);
    static final KeyMapping chatToggleKey = key("chat_toggle", GLFW.GLFW_KEY_Y);
    static final KeyMapping hudKey = key("hud_toggle", GLFW.GLFW_KEY_H);
    // defaults avoid vanilla keys (C/X hotbar, P social, L advancements, F-keys used by F3 combos)
    static final KeyMapping rallyKey = key("rally", GLFW.GLFW_KEY_N);
    static final KeyMapping editKey = key("hud_edit", -1);
    static final KeyMapping readyYesKey = key("ready_yes", GLFW.GLFW_KEY_F6);
    static final KeyMapping readyNoKey = key("ready_no", GLFW.GLFW_KEY_F7);
    static final KeyMapping settingsKey = key("settings", GLFW.GLFW_KEY_RIGHT_SHIFT);
    static final KeyMapping targetsKey = key("targets", -1);
    static final KeyMapping focusKey = key("focus", GLFW.GLFW_KEY_B);
    static final KeyMapping shareKey = key("share_coords", GLFW.GLFW_KEY_J);
    static final KeyMapping clearKey = key("clear", GLFW.GLFW_KEY_K);
    /** Keys that got a default in 1.5.1: bound once on installs where they were saved as unbound. */
    static final KeyMapping[] NEW_DEFAULTS = {rallyKey, settingsKey, focusKey, shareKey, clearKey};
    static boolean openTargets;
    static boolean openSettings;
    static boolean openEditor; // opened next tick (commands run while the chat screen is still closing)
    static final KeyMapping[] pingKeys = {key("ping_enemy", -1), key("ping_go", -1), key("ping_retreat", -1), key("ping_defend", -1)};

    static boolean partyChatMode;
    // ping wheel: hold key, flick the camera, release. Camera snaps back afterwards.
    static long lastPosSent, lastHurt;
    static Vec3 lastPos = Vec3.ZERO;
    static float lastHp, lastAbs, lastMax;
    static boolean wasDead, sosSent;
    static long deathAt, lastHitAt;
    static String killerName, lastHitId, lastHitName, foeName = "", lastFoe = "";
    static long foeAt;

    /** Enemy we hit in the last 8s, shown as "fighting X" in teammates' sidebars. Our own hits only. */
    static String foe() { return System.currentTimeMillis() - foeAt < 8000 ? foeName : ""; }

    static KeyMapping key(String name, int code) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.gang_relay." + name, code, CAT));
    }

    @Override
    public void onInitializeClient() {
        Relay.loadConfig();
        Relay.onInfo = s -> say(Component.literal(s).withStyle(ChatFormatting.GRAY));

        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("gang_relay", "hud"), Hud::draw);
        ClientTickEvents.END_CLIENT_TICK.register(GangRelayClient::tick);

        // auto-rejoin the last party when joining a server
        // kill feed: remember who we last hit (client side only, never cancels the attack)
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() && entity instanceof Player target && !Relay.members.containsKey(uuid(target))) {
                lastHitId = uuid(target);
                lastHitName = target.getName().getString();
                lastHitAt = foeAt = System.currentTimeMillis();
                foeName = lastHitName;
            }
            return InteractionResult.PASS;
        });
        // killer name for our own death: taken from the server death message, if it mentions us
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay || deathAt == 0) return;
            String txt = message.getString(), me = Minecraft.getInstance().getUser().getName();
            if (!txt.contains(me)) return;
            var mm = java.util.regex.Pattern.compile("\\bby (\\w{3,16})").matcher(txt);
            if (mm.find() && !mm.group(1).equals(me)) killerName = mm.group(1);
        });

        Updater.check();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
            if (Updater.status != null) { say(Component.literal(Updater.status).withStyle(ChatFormatting.YELLOW)); Updater.status = null; }
            String last = Relay.cfg.getProperty("party");
            if (last != null && !Relay.connected()) Relay.join(last);
            Relay.connectLobby();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> { Relay.leave(false); Relay.closeLobby(); });

        // party chat toggle: swallow normal chat and send it to the party instead
        ClientSendMessageEvents.ALLOW_CHAT.register(text -> {
            if (!partyChatMode) return true;
            sendChat(text); // when disconnected this only warns: never fall through to public server chat
            return false;
        });

        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> {
            d.register(literal("cc").then(argument("message", StringArgumentType.greedyString())
                    .executes(c -> { sendChat(StringArgumentType.getString(c, "message")); return 1; })));
            d.register(literal("crew")
                    .executes(GangRelayClient::help)
                    .then(literal("create").executes(c -> { Relay.createParty(); return 1; }))
                    .then(literal("join").then(argument("code", StringArgumentType.word())
                            .executes(c -> { Relay.join(StringArgumentType.getString(c, "code").toLowerCase()); return 1; })))
                    .then(literal("leave").executes(c -> { Relay.leave(true); say(Component.literal("Left the party.")); return 1; }))
                    .then(literal("key").then(argument("key", StringArgumentType.word())
                            .executes(c -> setKey(StringArgumentType.getString(c, "key"), null))
                            .then(argument("address", StringArgumentType.word())
                                    .executes(c -> setKey(StringArgumentType.getString(c, "key"), StringArgumentType.getString(c, "address"))))))
                    .then(literal("code").executes(c -> { showCode(); return 1; }))
                    .then(literal("invite").then(argument("name", StringArgumentType.word())
                            .suggests((c, b) -> SharedSuggestionProvider.suggest(c.getSource().getOnlinePlayerNames(), b))
                            .executes(c -> {
                                String n = StringArgumentType.getString(c, "name");
                                if (!n.matches("\\w{3,16}")) { say(Component.literal("Not a valid Minecraft name.")); return 0; }
                                Relay.invite(n);
                                return 1;
                            })))
                    .then(literal("accept").executes(c -> {
                        if (Relay.pendingInvite == null) { say(Component.literal("No pending invite.")); return 0; }
                        Relay.join(Relay.pendingInvite);
                        Relay.pendingInvite = null;
                        return 1;
                    }))
                    .then(literal("kick").then(argument("name", StringArgumentType.word())
                            .executes(c -> memberCmd(c, "kick"))))
                    .then(literal("leader").then(argument("name", StringArgumentType.word())
                            .executes(c -> memberCmd(c, "leader"))))
                    .then(literal("lowhp").then(argument("hearts", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 10)).executes(c -> {
                        int h = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "hearts");
                        Relay.cfg.setProperty("lowhp_hearts", String.valueOf(h));
                        Relay.saveConfig();
                        say(Component.literal("Low-HP alert and help ping at " + h + " ❤ or less"));
                        return 1;
                    })))
                    .then(literal("hud").then(argument("on", StringArgumentType.word()).executes(c -> {
                        setHud(!"off".equalsIgnoreCase(StringArgumentType.getString(c, "on")));
                        return 1;
                    })))
                    .then(literal("edit").executes(c -> { openEditor = true; return 1; }))
                    .then(literal("settings").executes(c -> { openSettings = true; return 1; }))
                    .then(literal("targets").executes(c -> { openTargets = true; return 1; }))
                    .then(literal("focus")
                            .executes(c -> { focusPressed(); return 1; })
                            .then(literal("clear").executes(c -> { setFocus(null); return 1; }))
                            .then(argument("name", StringArgumentType.word()).executes(c -> { focusByName(StringArgumentType.getString(c, "name")); return 1; })))
                    .then(literal("here").executes(c -> { shareCoords(); return 1; }))
                    .then(literal("clear").executes(c -> { clearAll(); return 1; }))
                    .then(literal("ready")
                            .executes(c -> { startReadyCheck(); return 1; })
                            .then(literal("yes").executes(c -> { answerReady(true); return 1; }))
                            .then(literal("no").executes(c -> { answerReady(false); return 1; })))
                    .then(literal("rally")
                            .executes(c -> { setRally(lookTarget()); return 1; })
                            .then(literal("here").executes(c -> { setRally(Minecraft.getInstance().player.position()); return 1; }))
                            .then(literal("clear").executes(c -> { clearRally(); return 1; })))
                    .then(literal("sounds").then(argument("on", StringArgumentType.word()).executes(c -> {
                        boolean on = !"off".equalsIgnoreCase(StringArgumentType.getString(c, "on"));
                        Relay.cfg.setProperty("sounds", String.valueOf(on));
                        Relay.saveConfig();
                        say(Component.literal("Sounds " + (on ? "on" : "off")));
                        return 1;
                    })))
                    .then(literal("pingtext").then(argument("on", StringArgumentType.word()).executes(c -> {
                        boolean on = !"off".equalsIgnoreCase(StringArgumentType.getString(c, "on"));
                        Relay.cfg.setProperty("ping_text", String.valueOf(on));
                        Relay.saveConfig();
                        say(Component.literal("Pings: " + (on ? "icon + text" : "icon only")));
                        return 1;
                    })))
                    .then(literal("size").then(argument("scale", com.mojang.brigadier.arguments.FloatArgumentType.floatArg(0.2f, 2f)).executes(c -> {
                        float s = com.mojang.brigadier.arguments.FloatArgumentType.getFloat(c, "scale");
                        Relay.cfg.setProperty("marker_scale", String.valueOf(s));
                        Relay.saveConfig();
                        say(Component.literal("Marker size " + s));
                        return 1;
                    })))
                    .then(literal("panel").executes(c -> {
                        Relay.panel(url -> say(Component.literal("[Open whitelist panel]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                                .withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
                                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Link works for 1 hour"))))));
                        return 1;
                    })));
        });
    }

    static int help(CommandContext<FabricClientCommandSource> c) {
        say(Component.literal("/crew key <key> <address> | create | join <code> | invite <name> | accept | leave | code | edit | settings | targets | focus [name|clear] | here | clear | ready [yes|no] | rally [here|clear] | lowhp <hearts> | hud on|off | pingtext on|off | kick <name> | leader <name> | sounds on|off | size <0.2-2> | panel\n/cc <message> = party chat")
                .withStyle(ChatFormatting.GRAY));
        return 1;
    }

    static int memberCmd(CommandContext<FabricClientCommandSource> c, String type) {
        String target = Relay.uuidOf(StringArgumentType.getString(c, "name"));
        if (target == null) { say(Component.literal("No online party member with that name.")); return 0; }
        if (!java.util.Objects.equals(Relay.you, Relay.leader)) { say(Component.literal("Only the leader can do that.")); return 0; }
        var m = Relay.msg(type);
        m.addProperty("target", target);
        Relay.send(m);
        return 1;
    }

    /** /crew key <key> [address]: the admin panel's setup line. Address = relay host, stored only in the local config. */
    static int setKey(String key, String address) {
        String k = key.toLowerCase();
        if (!k.matches("[0-9a-f]{64}")) { say(Component.literal("That doesn't look like a key (64 characters 0-9 a-f).")); return 0; }
        if (address != null) {
            String host = address.toLowerCase().replaceFirst("^https?://", "").replaceAll("/+$", "");
            if (!host.matches("[a-z0-9.-]+(:\\d{1,5})?")) { say(Component.literal("That address doesn't look right. Paste the line exactly as the panel shows it.")); return 0; }
            Relay.cfg.setProperty("url", "https://" + host);
        }
        Relay.cfg.setProperty("key", k);
        Relay.saveConfig();
        if (Relay.cfg.getProperty("url", "").isEmpty()) {
            say(Component.literal("Key saved, but no relay address yet. Paste the full line from your admin (key + address).").withStyle(ChatFormatting.YELLOW));
            return 1;
        }
        say(Component.literal("Saved. Now /crew create or /crew join <code>.").withStyle(ChatFormatting.GREEN));
        Relay.connectLobby();
        return 1;
    }

    // --- ready check ---
    static void startReadyCheck() {
        if (!Relay.connected()) { say(Component.literal("You're not in a party.")); return; }
        if (!java.util.Objects.equals(Relay.you, Relay.leader)) { say(Component.literal("Only the leader can start a ready check.")); return; }
        Relay.send(Relay.msg("ready_start"));
    }

    static void answerReady(boolean yes) {
        if (!Relay.readyOpen()) { say(Component.literal("No ready check running.")); return; }
        var m = Relay.msg("ready_answer");
        m.addProperty("yes", yes);
        Relay.send(m);
    }

    static void readyStarted(String by) {
        sound(SoundEvents.NOTE_BLOCK_PLING, 2f);
        overlay("READY CHECK by " + by + ": " + readyYesKey.getTranslatedKeyMessage().getString() + " ready, "
                + readyNoKey.getTranslatedKeyMessage().getString() + " not ready", ChatFormatting.YELLOW);
    }

    static void invited(String from) {
        say(Component.literal(from + " invited you to their crew ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal("[Accept]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
                        .withClickEvent(new ClickEvent.SuggestCommand("/crew accept"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click, then press Enter"))))));
        sound(SoundEvents.NOTE_BLOCK_PLING, 1.5f);
    }

    static void showCode() {
        if (Relay.partyId == null) { say(Component.literal("You're not in a party.")); return; }
        say(Component.literal("Invite code: ").append(Component.literal(Relay.partyId).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
                .withClickEvent(new ClickEvent.CopyToClipboard(Relay.partyId))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy"))))));
    }

    static void sendChat(String text) {
        if (!Relay.connected()) {
            say(Component.literal("Not sent: you're not connected to a party." + (partyChatMode ? " Press Y to switch back to server chat." : ""))
                    .withStyle(ChatFormatting.RED));
            return;
        }
        var m = Relay.msg("chat");
        m.addProperty("text", text);
        Relay.send(m);
    }

    static void partyChat(String uuid, String name, String text) {
        say(Component.literal("[Crew] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(name).withColor(Relay.color(uuid)))
                .append(Component.literal(": " + text).withStyle(ChatFormatting.WHITE)));
    }

    static void say(Component c) {
        var mc = Minecraft.getInstance();
        if (mc.gui != null) mc.gui.getChat().addClientSystemMessage(c);
    }

    static void sound(net.minecraft.core.Holder<net.minecraft.sounds.SoundEvent> s, float pitch) {
        if (Relay.sounds()) Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(s, pitch));
    }

    static void lowHp(String name, float hp) {
        say(Component.literal("⚠ " + name + " is low: " + Math.round(hp / 2) + " ❤").withStyle(ChatFormatting.RED));
        sound(SoundEvents.NOTE_BLOCK_BASS, 0.6f);
    }

    static void pingSound(Relay.Ping p) {
        if (p.kind().equals("death")) { sound(SoundEvents.NOTE_BLOCK_DIDGERIDOO, 0.6f); return; } // teammate down: its own low sound
        sound(p.kind().equals("enemy") ? SoundEvents.NOTE_BLOCK_BELL : SoundEvents.NOTE_BLOCK_PLING,
                p.kind().equals("retreat") ? 0.7f : 1.2f);
    }

    // --- world ID: same server address + same dimension + same world seed (tells subservers apart) ---
    private static Object cachedLevel;
    private static String cachedWorldId = "";

    /**
     * Short hash of server address | dimension | hashed world seed. Sent instead of the plain dimension, so
     * teammates only see each other's markers/pings when they are in the very same world. Hashed, so the relay
     * never learns which server you play on.
     */
    static String worldId() {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return "";
        if (mc.level == cachedLevel) return cachedWorldId;
        var sd = mc.getCurrentServer();
        String server = sd == null ? "singleplayer" : sd.ip.toLowerCase();
        long seed = ((dev.gangrelay.client.mixin.BiomeManagerAccessor) mc.level.getBiomeManager()).gangRelay$hashedSeed();
        String raw = server + "|" + mc.level.dimension().identifier() + "|" + seed;
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            cachedWorldId = java.util.HexFormat.of().formatHex(h, 0, 8);
        } catch (Exception e) { cachedWorldId = raw.hashCode() + ""; }
        cachedLevel = mc.level;
        return cachedWorldId;
    }

    static String uuid(Entity e) { return e.getUUID().toString().replace("-", ""); }

    /** Line of sight from our camera to any of 3 points on the target. ponytail: 3 rays, outline may leak at block edges. */
    public static boolean canSee(Entity target) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return false;
        Vec3 eye = mc.player.getEyePosition();
        for (double h : new double[]{0.2, target.getBbHeight() * 0.55, target.getBbHeight() * 0.9}) {
            Vec3 pt = target.position().add(0, h, 0);
            if (mc.level.clip(new ClipContext(eye, pt, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player)).getType() == HitResult.Type.MISS)
                return true;
        }
        return false;
    }

    /**
     * Outline colour for the glow mixins, or -1 for none. Only while we have line of sight.
     * Teammates: coloured by their health. Marked enemies: colour of whoever marked them.
     */
    public static int markColor(Entity e) {
        if (!(e instanceof AbstractClientPlayer) || !Relay.connected()) return -1;
        String id = uuid(e);
        var mem = Relay.members.get(id);
        if (mem != null) return canSee(e) ? hpColor(mem.hp()) : -1;
        if (id.equals(Relay.focus)) return canSee(e) ? focusColor() : -1;
        String by = Relay.marks.get(id);
        return by != null && canSee(e) ? Relay.color(by) : -1;
    }

    /** Focus outline pulses red/white so it stands out from normal marks. */
    static int focusColor() { return (System.currentTimeMillis() / 250) % 2 == 0 ? 0xFF2020 : 0xFFFFFF; }

    // --- focus target (leader only, one at a time) ---
    static boolean isLeader() { return Relay.you != null && java.util.Objects.equals(Relay.you, Relay.leader); }

    static void setFocus(String target) {
        if (!Relay.connected()) { overlay("Not in a party", ChatFormatting.GRAY); return; }
        if (!isLeader()) { overlay("Only the leader can set the focus target", ChatFormatting.GRAY); return; }
        var m = Relay.msg("focus");
        if (target != null) m.addProperty("target", target);
        Relay.send(m);
    }

    /** Focus the visible enemy under the crosshair; same target again (or nobody) clears it. */
    static void focusPressed() {
        var t = Relay.connected() ? lookedAtPlayer() : null;
        String id = t == null ? null : uuid(t);
        setFocus(id == null || id.equals(Relay.focus) ? null : id);
    }

    /** /crew focus <name>: tab-list lookup, so no line of sight needed to set it (the outline still only shows in sight). */
    static void focusByName(String name) {
        var conn = Minecraft.getInstance().getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(name);
        if (info == null) { say(Component.literal(name + " isn't on this server.")); return; }
        String id = info.getProfile().id().toString().replace("-", "");
        if (Relay.members.containsKey(id) || id.equals(Relay.you)) { say(Component.literal("That's a teammate.")); return; }
        setFocus(id);
    }

    static void focusChanged() {
        if (Relay.focus == null) { overlay("Focus cleared", ChatFormatting.GRAY); return; }
        overlay("◎ FOCUS: " + playerName(Relay.focus), ChatFormatting.RED);
        sound(SoundEvents.NOTE_BLOCK_BELL, 0.8f);
    }

    /** Revenge mark: our killer (named in the server death message) gets marked in our colour. */
    static void revengeMark(String killer) {
        if (killer == null || !SettingsScreen.flag("revenge_mark", true)) return;
        var conn = Minecraft.getInstance().getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(killer);
        if (info == null) return; // not on this server's tab list (e.g. a mob or a nickname)
        String id = info.getProfile().id().toString().replace("-", "");
        if (Relay.members.containsKey(id) || id.equals(Relay.you)) return;
        var m = Relay.msg("mark");
        m.addProperty("target", id);
        m.addProperty("on", true);
        Relay.send(m);
    }

    // --- share coordinates: a 60s waypoint for the crew + a chat line with the numbers ---
    static long pingLife(Relay.Ping p) { return p.kind().equals("here") ? 60_000 : p.kind().equals("death") ? 30_000 : 10_000; }

    static void shareCoords() {
        if (!Relay.connected()) { say(Component.literal("You're not in a party.")); return; }
        sendPing("here", Minecraft.getInstance().player.position());
    }

    static void coordsShared(Relay.Ping p) {
        String xyz = Math.round(p.pos().x) + " " + Math.round(p.pos().y) + " " + Math.round(p.pos().z);
        boolean here = p.dim().equals(worldId());
        say(Component.literal("[Crew] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(Relay.nameOf(p.uuid())).withColor(Relay.color(p.uuid())))
                .append(Component.literal(" ✦ ").withStyle(ChatFormatting.AQUA))
                .append(Component.literal(xyz).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new ClickEvent.CopyToClipboard(xyz))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy")))))
                .append(Component.literal(here ? "" : " (other world)").withStyle(ChatFormatting.GRAY)));
    }

    static int hpColor(float hp) {
        return hp <= Relay.lowHp() ? 0xFF4040 : hp <= 12 ? 0xFFC020 : 0x40FF60;
    }

    // --- rally / hud / feed ---
    static void setRally(Vec3 at) {
        if (!java.util.Objects.equals(Relay.you, Relay.leader)) { say(Component.literal("Only the leader can set the rally point.")); return; }
        if (at == null) { say(Component.literal("Look at a block (or use /crew rally here).")); return; }
        var m = Relay.msg("rally");
        m.addProperty("x", at.x);
        m.addProperty("y", at.y);
        m.addProperty("z", at.z);
        m.addProperty("dim", worldId());
        Relay.send(m);
    }

    /** Rally key toggles: looking at the current rally point (within 6 blocks) clears it, anywhere else moves it there. */
    static void rallyPressed() {
        Vec3 at = lookTarget();
        if (Relay.rally != null && at != null && at.distanceTo(Relay.rally) < 6) clearRally();
        else setRally(at);
    }

    /** One key to tidy up: your marks, plus focus and rally if you lead; also hides pings on your own screen. */
    static void clearAll() {
        if (!Relay.connected()) { overlay("Not in a party", ChatFormatting.GRAY); return; }
        var mine = Relay.marks.entrySet().stream().filter(e -> e.getValue().equals(Relay.you)).map(java.util.Map.Entry::getKey).toList();
        for (String id : mine) TargetsScreen.unmark(id);
        String what = mine.size() + " mark(s)";
        if (isLeader()) {
            if (Relay.focus != null) { setFocus(null); what += ", focus"; }
            if (Relay.rally != null) { clearRally(); what += ", rally"; }
        }
        Relay.pings.clear();
        overlay("Cleared " + what + " and pings", ChatFormatting.GRAY);
    }

    /**
     * 1.5.0 shipped some keys unbound, and Minecraft saved that, so new defaults wouldn't show up.
     * Once per install: bind those still-unbound keys to their default (skipped if the key is already taken).
     */
    static void applyNewDefaults(Minecraft mc) {
        for (var k : NEW_DEFAULTS) {
            if (!k.isUnbound()) continue;
            boolean taken = java.util.Arrays.stream(mc.options.keyMappings).anyMatch(o -> o != k && o.saveString().equals(k.getDefaultKey().getName()));
            if (!taken) k.setKey(k.getDefaultKey());
        }
        KeyMapping.resetMapping();
        mc.options.save();
        Relay.cfg.setProperty("keys_v2", "true");
        Relay.saveConfig();
    }

    static void clearRally() {
        if (!java.util.Objects.equals(Relay.you, Relay.leader)) { say(Component.literal("Only the leader can clear the rally point.")); return; }
        var m = Relay.msg("rally");
        m.addProperty("clear", true);
        Relay.send(m);
    }

    static void setHud(boolean on) {
        Relay.cfg.setProperty("hud_hidden", String.valueOf(!on));
        Relay.saveConfig();
        overlay("Gang HUD " + (on ? "shown" : "hidden"), ChatFormatting.GRAY);
    }

    /** Kill feed goes to its own movable HUD box (see Hud.feed), not chat. */
    static void feed(String uuid, String name, String kind, String other) {
        if (kind.equals("kill")) sound(SoundEvents.NOTE_BLOCK_CHIME, 1.6f);
        if (kind.equals("kill")) Hud.addFeed("⚔ " + name + " killed " + (other.isEmpty() ? "someone" : other), 0x55FF55);
        else Hud.addFeed("☠ " + name + (other.isEmpty() ? " died" : " was killed by " + other), 0xFF5555);
    }

    static void sendFeed(String kind, String other) {
        var m = Relay.msg("feed");
        m.addProperty("kind", kind);
        m.addProperty("other", other == null ? "" : other);
        Relay.send(m);
    }

    static long lastPingSent;
    static final long PING_COOLDOWN = 1000; // relay also drops pings faster than one per 0.7s

    static void overlay(String s, ChatFormatting f) { Minecraft.getInstance().gui.setOverlayMessage(Component.literal(s).withStyle(f), false); }

    static void sendPing(String kind, Vec3 at) {
        if (!Relay.connected()) return;
        if (at == null) { overlay("Nothing to ping there (too far)", ChatFormatting.GRAY); return; }
        long now = System.currentTimeMillis();
        if (!kind.equals("death") && !kind.equals("help") && now - lastPingSent < PING_COOLDOWN) {
            overlay("Ping cooldown " + String.format("%.1f", (PING_COOLDOWN - (now - lastPingSent)) / 1000.0) + "s", ChatFormatting.GRAY);
            return;
        }
        lastPingSent = now;
        var m = Relay.msg("ping");
        m.addProperty("kind", kind);
        m.addProperty("dim", worldId()); // world ID: receivers only show pings from their own server/subserver/dimension
        m.addProperty("x", at.x);
        m.addProperty("y", at.y);
        m.addProperty("z", at.z);
        Relay.send(m);
    }

    /** Block we're looking at, up to 160 blocks. */
    static Vec3 lookTarget() {
        var mc = Minecraft.getInstance();
        HitResult hit = mc.player.pick(160, 1f, false);
        return hit.getType() == HitResult.Type.MISS ? null : hit.getLocation();
    }

    /**
     * Visible non-teammate player nearest the crosshair. Aim help: allowed angle is the target's own angular size
     * plus margin (generous up close), never below 3 degrees. Picks the smallest angle, not the nearest player.
     */
    static AbstractClientPlayer lookedAtPlayer() {
        var mc = Minecraft.getInstance();
        Vec3 eye = mc.player.getEyePosition(), view = mc.player.getViewVector(1f);
        AbstractClientPlayer best = null;
        double bestAngle = Double.MAX_VALUE;
        for (var p : mc.level.players()) {
            if (p == mc.player || Relay.members.containsKey(uuid(p))) continue;
            Vec3 to = p.position().add(0, p.getBbHeight() / 2, 0).subtract(eye);
            double dist = to.length();
            if (dist > 128) continue;
            double angle = Math.toDegrees(Math.acos(Math.clamp(to.normalize().dot(view), -1, 1)));
            double allowed = Math.max(3, Math.toDegrees(Math.atan(1.2 / dist)) + 1.5);
            if (angle < allowed && angle < bestAngle && canSee(p)) { bestAngle = angle; best = p; }
        }
        return best;
    }

    /** Name for any player uuid: tab list (works for anyone on this server), else "?". */
    static String playerName(String undashed) {
        var conn = Minecraft.getInstance().getConnection();
        var info = conn == null ? null : conn.getPlayerInfo(toUuid(undashed));
        return info == null ? "?" : info.getProfile().name();
    }

    static java.util.UUID toUuid(String undashed) {
        return java.util.UUID.fromString(undashed.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5"));
    }

    static void markPressed() {
        if (!Relay.connected()) { overlay("Not in a party", ChatFormatting.GRAY); return; }
        var target = lookedAtPlayer();
        if (target == null) {
            // looking at nobody: clear all of my marks
            var mine = Relay.marks.entrySet().stream().filter(e -> e.getValue().equals(Relay.you)).map(java.util.Map.Entry::getKey).toList();
            for (String id : mine) {
                var m = Relay.msg("mark");
                m.addProperty("target", id);
                m.addProperty("on", false);
                Relay.send(m);
            }
            overlay(mine.isEmpty() ? "No visible enemy under crosshair" : "Cleared " + mine.size() + " mark(s)", ChatFormatting.GRAY);
            return;
        }
        String id = uuid(target);
        boolean on = !java.util.Objects.equals(Relay.you, Relay.marks.get(id)); // toggle own mark
        var m = Relay.msg("mark");
        m.addProperty("target", id);
        m.addProperty("on", on);
        Relay.send(m);
        overlay((on ? "Marked " : "Unmarked ") + target.getName().getString(), on ? ChatFormatting.RED : ChatFormatting.GRAY);
        if (on) sound(SoundEvents.NOTE_BLOCK_BELL, 1.8f);
    }

    static void tick(Minecraft mc) {
        if (mc.player == null) return;
        Relay.lobbyTick();
        var p = mc.player;
        long now = System.currentTimeMillis();
        Relay.pings.removeIf(pg -> now - pg.at() > pingLife(pg));

        while (chatToggleKey.consumeClick()) {
            partyChatMode = !partyChatMode;
            mc.gui.setOverlayMessage(Component.literal(partyChatMode ? "Chat → PARTY" : "Chat → server")
                    .withStyle(partyChatMode ? ChatFormatting.AQUA : ChatFormatting.GRAY), false);
        }

        for (int i = 0; i < pingKeys.length; i++) while (pingKeys[i].consumeClick()) sendPing(WHEEL[i], lookTarget());

        // ping wheel: while held, mouse moves the selector instead of the camera (TurnMixin); you can keep moving
        boolean held = wheelKey.isDown() && mc.screen == null;
        if (held && !wheelOpen) { wheelOpen = true; wheelX = wheelY = 0; wheelTarget = lookTarget(); }
        else if (!held && wheelOpen) {
            wheelOpen = false;
            int c = wheelChoice();
            sendPing(c < 0 ? "go" : WHEEL[c], wheelTarget);
        }
        while (wheelKey.consumeClick()) {} // drain

        while (markKey.consumeClick()) markPressed();

        while (hudKey.consumeClick()) setHud(Relay.hudHidden());
        while (rallyKey.consumeClick()) rallyPressed();
        while (clearKey.consumeClick()) clearAll();
        if (!Relay.cfg.containsKey("keys_v2")) applyNewDefaults(mc);
        while (editKey.consumeClick()) openEditor = true;
        while (settingsKey.consumeClick()) openSettings = true;
        while (targetsKey.consumeClick()) openTargets = true;
        while (focusKey.consumeClick()) focusPressed();
        while (shareKey.consumeClick()) shareCoords();
        if (openTargets && mc.screen == null) { openTargets = false; mc.setScreen(new TargetsScreen()); }
        if (openSettings && mc.screen == null) { openSettings = false; mc.setScreen(new SettingsScreen()); }
        while (readyYesKey.consumeClick()) if (Relay.readyOpen()) answerReady(true);
        while (readyNoKey.consumeClick()) if (Relay.readyOpen()) answerReady(false);
        if (openEditor && mc.screen == null) { openEditor = false; mc.setScreen(new HudEditor()); }

        // own death -> death ping now, kill-feed line 1.5s later (gives the server death message time to name the killer)
        boolean dead = p.isDeadOrDying();
        if (dead && !wasDead) { sendPing("death", p.position()); deathAt = now; killerName = null; }
        wasDead = dead;
        if (deathAt != 0 && now - deathAt > 1500) { sendFeed("death", killerName); revengeMark(killerName); deathAt = 0; }

        // enemy we hit recently just died -> kill feed. ponytail: credits the last hitter we saw, not the server's kill credit.
        if (lastHitId != null) {
            if (now - lastHitAt > 5000) lastHitId = null;
            else for (var pl : mc.level.players()) if (uuid(pl).equals(lastHitId) && pl.isDeadOrDying()) {
                sendFeed("kill", lastHitName);
                lastHitId = null;
                break;
            }
        }

        // own low HP -> one "help" ping at our position, re-armed after healing above the threshold
        float hpNow = p.getHealth();
        if (hpNow > 0 && hpNow <= Relay.lowHp() && !sosSent) { sendPing("help", p.position()); sosSent = true; }
        else if (hpNow > Relay.lowHp() + 2) sosSent = false;

        if (p.hurtTime > 0) lastHurt = now;

        // position: max 3/s, only when moved/hp changed, heartbeat every 5s (free-tier budget: ~30k req/day for 10 players x 14h)
        if (Relay.connected() && now - lastPosSent >= 333) {
            boolean changed = p.position().distanceToSqr(lastPos) > 0.25 || p.getHealth() != lastHp
                    || p.getAbsorptionAmount() != lastAbs || p.getMaxHealth() != lastMax || !foe().equals(lastFoe);
            if (changed || now - lastPosSent >= 5000) {
                var m = Relay.msg("pos");
                m.addProperty("x", p.getX());
                m.addProperty("y", p.getY());
                m.addProperty("z", p.getZ());
                m.addProperty("hp", p.getHealth());
                m.addProperty("max", p.getMaxHealth());
                m.addProperty("abs", p.getAbsorptionAmount());
                m.addProperty("combat", now - lastHurt < 8000 || !foe().isEmpty());
                m.addProperty("foe", foe());
                m.addProperty("dim", worldId());
                Relay.send(m);
                lastPosSent = now;
                lastPos = p.position();
                lastHp = p.getHealth();
                lastAbs = p.getAbsorptionAmount();
                lastMax = p.getMaxHealth();
                lastFoe = foe();
            }
        }
    }
}

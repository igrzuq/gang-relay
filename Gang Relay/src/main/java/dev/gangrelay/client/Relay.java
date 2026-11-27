package dev.gangrelay.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Connection to the crew relay + everything we know about the party. All state is touched on the MC thread. */
public final class Relay {
    /** dim = world ID (see GangRelayClient.worldId), not the plain dimension name. */
    public record Member(String uuid, String name, Vec3 pos, float hp, float maxHp, float abs, boolean combat, String foe, String dim, long seen, long moved) {
        static final long AFK_MS = 120_000;
        /** No movement, hp change or combat for 2 min. Judged on our side from their updates; nothing extra is sent. */
        public boolean afk() { return pos != null && System.currentTimeMillis() - moved > AFK_MS; }
    }
    /** Teammates who disconnected this session: name + when, shown greyed in the sidebar for 30 min. */
    public record Gone(String name, long at) {}
    static final Map<String, Gone> gone = new java.util.LinkedHashMap<>();
    public record Ping(String uuid, String kind, Vec3 pos, String dim, long at) {}

    // --- config (config/gang_relay.properties) ---
    static final Path CONFIG = Path.of("config", "gang_relay.properties");
    static final Properties cfg = new Properties();
    /** Relay address comes from the setup line the admin panel gives out (/crew key <key> <address>), never from the code. */
    static String url() {
        String u = cfg.getProperty("url", "");
        if (u.isEmpty()) throw new IllegalStateException("no relay address set. Paste the full /crew key line from your admin");
        return u;
    }
    static boolean sounds() { return !"false".equals(cfg.getProperty("sounds")); }
    /** Low-HP threshold in HP points (config is in hearts, default 3). */
    static float lowHp() {
        try { return Math.clamp(Float.parseFloat(cfg.getProperty("lowhp_hearts", "3")), 1, 10) * 2; }
        catch (NumberFormatException e) { return 6; }
    }
    static boolean hudHidden() { return "true".equals(cfg.getProperty("hud_hidden")); }
    /** Pings: icon + "name · distance" (default) or icon only. */
    static boolean pingText() { return !"false".equals(cfg.getProperty("ping_text")); }
    static float markerScale() {
        try { return Math.clamp(Float.parseFloat(cfg.getProperty("marker_scale", "0.5")), 0.2f, 2f); }
        catch (NumberFormatException e) { return 0.5f; }
    }

    static void loadConfig() {
        try (var in = Files.newInputStream(CONFIG)) { cfg.load(in); } catch (IOException ignored) {}
    }
    static void saveConfig() {
        try {
            Files.createDirectories(CONFIG.getParent());
            try (var out = Files.newOutputStream(CONFIG)) { cfg.store(out, "Gang Relay"); }
        } catch (IOException e) { GangRelayClient.LOG.warn("config save failed", e); }
    }

    // --- party state ---
    static String partyId, you, leader;
    static Vec3 rally;
    static String focus; // leader's priority target (uuid) or null
    // ready check: answers by uuid (true ready / false not), open until readyUntil, result shown until readyShowUntil
    static java.util.Map<String, Boolean> readyAnswers = java.util.Map.of();
    static long readyUntil, readyShowUntil;

    static boolean readyOpen() { return System.currentTimeMillis() < readyUntil; }
    static String rallyDim;
    static final Map<String, Member> members = new ConcurrentHashMap<>();
    static final Map<String, String> marks = new ConcurrentHashMap<>(); // target uuid -> marker uuid
    static final CopyOnWriteArrayList<Ping> pings = new CopyOnWriteArrayList<>();
    static Consumer<String> onInfo = s -> {};

    private static final HttpClient http = HttpClient.newHttpClient();
    private static WebSocket ws;

    static boolean connected() { return ws != null; }

    /** Per-member colour derived from uuid, so it's the same on everyone's screen. */
    public static int color(String uuid) {
        return Mth.hsvToRgb((uuid.hashCode() & 0xffff) / 65536f, 0.75f, 1f);
    }

    static String nameOf(String uuid) {
        if (uuid.equals(you)) return Minecraft.getInstance().getUser().getName();
        var m = members.get(uuid);
        return m == null ? "?" : m.name();
    }

    static String uuidOf(String name) {
        return members.values().stream().filter(m -> m.name().equalsIgnoreCase(name)).map(Member::uuid).findFirst().orElse(null);
    }

    // --- invite inbox: one idle socket while playing, kept idle on the relay so it costs almost nothing ---
    private static WebSocket lobby;
    static String pendingInvite, pendingFrom;
    static long lastLobbyPing;

    static void connectLobby() {
        if (lobby != null || cfg.getProperty("key", "").isEmpty() || cfg.getProperty("url", "").isEmpty()) return;
        Thread.startVirtualThread(() -> {
            try {
                var b = http.newWebSocketBuilder();
                for (var h : authHeaders()) b.header(h[0], h[1]);
                b.header("x-mod-version", Updater.version());
                lobby = b.buildAsync(URI.create(url().replaceFirst("^http", "ws") + "/lobby"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                        String s = data.toString();
                        w.request(1);
                        if (!s.startsWith("{")) return null; // "pong"
                        var m = JsonParser.parseString(s).getAsJsonObject();
                        Minecraft.getInstance().execute(() -> {
                            pendingInvite = m.get("party").getAsString();
                            pendingFrom = m.get("from").getAsString();
                            GangRelayClient.invited(pendingFrom);
                        });
                        return null;
                    }
                    @Override
                    public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
                        if (lobby == w) lobby = null;
                        if (code == 4010) Minecraft.getInstance().execute(() -> { // admin removed us or issued a new key
                            leave(true);
                            cfg.remove("key");
                            saveConfig();
                            info("Your gang access was changed by the admin. Ask them for a new /crew key line.");
                        });
                        return null;
                    }
                    @Override
                    public void onError(WebSocket w, Throwable e) { if (lobby == w) lobby = null; }
                }).join();
            } catch (Exception e) { GangRelayClient.LOG.warn("invite inbox failed: {}", describe(e)); }
        });
    }

    static void closeLobby() {
        if (lobby != null) lobby.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        lobby = null;
    }

    /** Called every tick: keep-alive every 30s, reconnect if dropped. ponytail: reconnect at most every 30s. */
    static void lobbyTick() {
        long now = System.currentTimeMillis();
        if (now - lastLobbyPing < 30_000) return;
        lastLobbyPing = now;
        if (lobby == null) connectLobby();
        else lobby.sendText("ping", true);
    }

    static void invite(String name) {
        if (partyId == null) { info("Join or create a party first."); return; }
        String body = "{\"to\":\"" + name + "\",\"party\":\"" + partyId + "\"}";
        Thread.startVirtualThread(() -> {
            try {
                var rb = HttpRequest.newBuilder(URI.create(url() + "/invite")).POST(HttpRequest.BodyPublishers.ofString(body));
                for (var h : authHeaders()) rb.header(h[0], h[1]);
                var res = http.send(rb.build(), HttpResponse.BodyHandlers.ofString());
                info(res.statusCode() == 200 ? "Invite sent to " + name + "." :
                        res.statusCode() == 404 ? name + " isn't online with the mod (or isn't whitelisted)." : "Invite failed: " + res.body());
            } catch (Exception e) { info("Invite failed: " + describe(e)); }
        });
    }

    /** Personal key from the admin panel (/crew key), sent as headers. no Mojang login involved. */
    private static String[][] authHeaders() {
        var u = Minecraft.getInstance().getUser();
        String key = cfg.getProperty("key", "");
        if (key.isEmpty()) throw new IllegalStateException("no key set. Ask the admin for one, then /crew key <key>");
        return new String[][]{{"x-gang-key", key}, {"x-mc-uuid", u.getProfileId().toString().replace("-", "")}, {"x-mc-name", u.getName()}};
    }

    static void createParty() {
        Thread.startVirtualThread(() -> {
            try {
                var rb = HttpRequest.newBuilder(URI.create(url() + "/party")).POST(HttpRequest.BodyPublishers.noBody());
                for (var h : authHeaders()) rb.header(h[0], h[1]);
                var res = http.send(rb.build(), HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() == 401) { info("Couldn't create party: key rejected. Check your /crew key line."); return; }
                String id = JsonParser.parseString(res.body()).getAsJsonObject().get("id").getAsString();
                join(id);
            } catch (Exception e) { info("Couldn't create party: " + describe(e)); }
        });
    }

    static void join(String id) {
        if (!id.matches("[0-9a-f]{32}")) { info("That's not a valid invite code."); return; }
        leave(false);
        Thread.startVirtualThread(() -> {
            try {
                var b = http.newWebSocketBuilder();
                for (var h : authHeaders()) b.header(h[0], h[1]);
                b.header("x-mod-version", Updater.version());
                ws = b.buildAsync(URI.create(url().replaceFirst("^http", "ws") + "/party/" + id), new Listener()).join();
                partyId = id;
                cfg.setProperty("party", id);
                saveConfig();
            } catch (Exception e) {
                info("Couldn't join: " + describe(e));
                GangRelayClient.LOG.warn("join failed", e);
            }
        });
    }

    /** Readable error: relay's HTTP status + reason for refused handshakes, else exception type + message. */
    static String describe(Throwable e) {
        while ((e instanceof java.util.concurrent.CompletionException || e instanceof java.util.concurrent.ExecutionException) && e.getCause() != null)
            e = e.getCause();
        if (e instanceof java.net.http.WebSocketHandshakeException h) return switch (h.getResponse().statusCode()) {
            case 401 -> "key rejected. Check /crew key, or ask the admin for a new key.";
            case 403 -> "you were kicked from this party.";
            default -> "relay said " + h.getResponse().statusCode();
        };
        return e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
    }

    static void leave(boolean forget) {
        if (ws != null) ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        ws = null;
        partyId = you = leader = null;
        rally = null;
        focus = null;
        readyUntil = readyShowUntil = 0;
        members.clear();
        gone.clear();
        marks.clear();
        pings.clear();
        if (forget) { cfg.remove("party"); saveConfig(); }
    }

    static void send(JsonObject o) {
        var w = ws;
        if (w != null) w.sendText(o.toString(), true);
    }

    static JsonObject msg(String type) {
        var o = new JsonObject();
        o.addProperty("t", type);
        return o;
    }

    /** Admin panel link (only works for the admin account). Runs off-thread. */
    static void panel(Consumer<String> onUrl) {
        Thread.startVirtualThread(() -> {
            try {
                var rb = HttpRequest.newBuilder(URI.create(url() + "/admin/login")).POST(HttpRequest.BodyPublishers.noBody());
                for (var h : authHeaders()) rb.header(h[0], h[1]);
                var res = http.send(rb.build(), HttpResponse.BodyHandlers.ofString());
                if (res.statusCode() != 200) { info("Only the admin can open the panel."); return; }
                String token = JsonParser.parseString(res.body()).getAsJsonObject().get("token").getAsString();
                Minecraft.getInstance().execute(() -> onUrl.accept(url() + "/admin#" + token));
            } catch (Exception e) { info("Panel login failed: " + describe(e)); }
        });
    }

    static void info(String s) { Minecraft.getInstance().execute(() -> onInfo.accept(s)); }

    private static final class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String s = buf.toString();
                buf.setLength(0);
                Minecraft.getInstance().execute(() -> handle(JsonParser.parseString(s).getAsJsonObject()));
            }
            w.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
            Minecraft.getInstance().execute(() -> {
                if (ws != w) return; // we already moved on
                ws = null;
                if (code == 4003) { info("You were kicked from the party."); leave(true); }
                else if (code == 4008 || code == 4009) { info("Disconnected by the relay: " + reason + ". /crew join to reconnect."); }
                else if (code != 4000) { info("Disconnected from party (" + code + "). /crew join to reconnect."); }
            });
            return null;
        }

        @Override
        public void onError(WebSocket w, Throwable e) {
            Minecraft.getInstance().execute(() -> { if (ws == w) { ws = null; info("Party connection lost: " + describe(e)); } });
        }
    }

    private static void handle(JsonObject m) {
        long now = System.currentTimeMillis();
        String uuid = m.has("uuid") ? m.get("uuid").getAsString() : null;
        switch (m.get("t").getAsString()) {
            case "hello" -> {
                you = m.get("you").getAsString();
                leader = m.get("leader").getAsString();
                for (var e : m.getAsJsonArray("members")) {
                    var o = e.getAsJsonObject();
                    members.put(o.get("uuid").getAsString(), new Member(o.get("uuid").getAsString(), o.get("name").getAsString(), null, 20, 20, 0, false, "", "", now, now));
                }
                gone.keySet().removeAll(members.keySet());
                readMarks(m);
                readRally(m);
                readFocus(m);
                info("Joined party (" + (members.size() + 1) + " online). /crew code for the invite code.");
            }
            case "join" -> {
                members.put(uuid, new Member(uuid, m.get("name").getAsString(), null, 20, 20, 0, false, "", "", now, now));
                gone.remove(uuid);
                info(m.get("name").getAsString() + " joined the party.");
            }
            case "leave" -> {
                var left = members.remove(uuid);
                if (left != null) { info(left.name() + " left the party."); gone.put(uuid, new Gone(left.name(), now)); }
            }
            case "pos" -> {
                var old = members.get(uuid);
                if (old == null) return;
                float hp = m.get("hp").getAsFloat();
                if (hp > 0 && hp <= lowHp() && old.hp() > lowHp()) GangRelayClient.lowHp(old.name(), hp);
                var pos = new Vec3(m.get("x").getAsDouble(), m.get("y").getAsDouble(), m.get("z").getAsDouble());
                boolean combat = m.get("combat").getAsBoolean();
                boolean active = old.pos() == null || pos.distanceToSqr(old.pos()) > 0.01 || hp != old.hp() || combat;
                members.put(uuid, new Member(uuid, old.name(), pos,
                        hp, m.has("max") ? m.get("max").getAsFloat() : 20, m.has("abs") ? m.get("abs").getAsFloat() : 0, combat, m.has("foe") ? m.get("foe").getAsString() : "", m.get("dim").getAsString(), now,
                        active ? now : old.moved()));
            }
            case "ping" -> {
                var p = new Ping(uuid, m.get("kind").getAsString(), new Vec3(m.get("x").getAsDouble(), m.get("y").getAsDouble(), m.get("z").getAsDouble()),
                        m.has("dim") ? m.get("dim").getAsString() : "", now);
                pings.removeIf(old -> old.uuid().equals(p.uuid()) && old.kind().equals(p.kind())); // one of each kind per member
                pings.add(p);
                if (p.dim().equals(GangRelayClient.worldId())) GangRelayClient.pingSound(p); // silent if it's not in our world
                if (p.kind().equals("here")) GangRelayClient.coordsShared(p);
            }
            case "chat" -> GangRelayClient.partyChat(uuid, m.get("name").getAsString(), m.get("text").getAsString());
            case "marks" -> readMarks(m);
            case "focus" -> {
                readFocus(m);
                GangRelayClient.focusChanged();
            }
            case "ready" -> {
                boolean fresh = !readyOpen();
                var answers = new java.util.HashMap<String, Boolean>();
                for (var e : m.getAsJsonObject("answers").entrySet()) answers.put(e.getKey(), e.getValue().getAsBoolean());
                readyAnswers = answers;
                readyUntil = now + m.get("left").getAsLong();
                if (answers.size() >= members.size() + 1) readyUntil = now; // everyone answered
                readyShowUntil = readyUntil + 5000;
                if (fresh && readyOpen()) GangRelayClient.readyStarted(nameOf(m.get("by").getAsString()));
            }
            case "rally" -> {
                readRally(m);
                info(rally == null ? "Rally point cleared." : "New rally point set by the leader.");
            }
            case "feed" -> GangRelayClient.feed(uuid, m.get("name").getAsString(), m.get("kind").getAsString(), m.get("other").getAsString());
            case "leader" -> {
                leader = uuid;
                info(nameOf(uuid) + " is now the party leader.");
            }
            default -> {}
        }
    }

    private static void readRally(JsonObject m) {
        var r = m.get("rally");
        if (r == null || r.isJsonNull()) { rally = null; return; }
        var o = r.getAsJsonObject();
        rally = new Vec3(o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble());
        rallyDim = o.get("dim").getAsString();
    }

    private static void readFocus(JsonObject m) {
        var f = m.has("focus") ? m.get("focus") : m.get("target");
        focus = f == null || f.isJsonNull() ? null : f.getAsString();
    }

    private static void readMarks(JsonObject m) {
        marks.clear();
        for (var e : m.getAsJsonObject("marks").entrySet()) marks.put(e.getKey(), e.getValue().getAsString());
    }
}

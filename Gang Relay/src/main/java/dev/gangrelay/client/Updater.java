package dev.gangrelay.client;

import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Auto-update from this mod's public GitHub releases (built by GitHub Actions from the public source).
 * 1. On game start: ask GitHub for the latest release; if newer, download the jar + its .sha256 and verify.
 * 2. Save it next to the current jar as "*.jar.update" (Fabric ignores that extension).
 * 3. When the game closes, a small temp script waits for Minecraft to release the jar, then swaps the files.
 *    (Windows locks a running jar, so the swap can't happen while playing.)
 * Only contacts api.github.com / github.com. Disable with "auto_update=false" in config/gang_relay.properties.
 */
final class Updater {
    static final String REPO = "igrzuq/gang-relay";
    static String status; // shown in chat on join, null = nothing to say

    static String version() {
        return FabricLoader.getInstance().getModContainer("gang_relay").orElseThrow().getMetadata().getVersion().getFriendlyString();
    }

    static Path currentJar() {
        var paths = FabricLoader.getInstance().getModContainer("gang_relay").orElseThrow().getOrigin().getPaths();
        return paths.size() == 1 && paths.getFirst().toString().endsWith(".jar") ? paths.getFirst() : null; // null in dev
    }

    /** a > b for "1.10.0" style versions. */
    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i].replaceAll("\\D", "")) : 0;
            int q = i < y.length ? Integer.parseInt(y[i].replaceAll("\\D", "")) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    static void check() {
        if ("false".equals(Relay.cfg.getProperty("auto_update"))) return;
        Path jar = currentJar();
        if (jar == null) return;
        Path pending = jar.resolveSibling("gang_relay.jar.update");
        if (Files.exists(pending)) {
            // swap didn't happen last time (launcher may have killed the helper): tell the player how to finish by hand
            status = "Gang Relay: an update is waiting in your mods folder (gang_relay.jar.update). Close the game, delete "
                    + jar.getFileName() + " and rename the .update file to gang_relay.jar.";
            return;
        }
        Thread.startVirtualThread(() -> {
            try {
                var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
                var rel = JsonParser.parseString(http.send(HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + REPO + "/releases/latest"))
                        .header("Accept", "application/vnd.github+json").build(), HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
                String latest = rel.get("tag_name").getAsString().replaceFirst("^v", "");
                if (!newer(latest, version())) return;

                String jarUrl = null, shaUrl = null;
                for (var a : rel.getAsJsonArray("assets")) {
                    String name = a.getAsJsonObject().get("name").getAsString(), url = a.getAsJsonObject().get("browser_download_url").getAsString();
                    if (name.endsWith(".jar") && !name.contains("sources")) jarUrl = url;
                    if (name.endsWith(".jar.sha256")) shaUrl = url;
                }
                if (jarUrl == null || shaUrl == null) return;

                byte[] bytes = http.send(HttpRequest.newBuilder(URI.create(jarUrl)).build(), HttpResponse.BodyHandlers.ofByteArray()).body();
                String expected = http.send(HttpRequest.newBuilder(URI.create(shaUrl)).build(), HttpResponse.BodyHandlers.ofString()).body().trim().split("\\s+")[0];
                String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                if (!actual.equalsIgnoreCase(expected)) {
                    status = "Gang Relay: update " + latest + " failed the checksum check and was NOT installed.";
                    return;
                }
                Files.write(pending, bytes);
                scheduleSwap(jar, pending, jar.resolveSibling("gang_relay-" + latest + ".jar"));
                status = "Gang Relay " + latest + " downloaded (checksum OK). It installs when you close Minecraft.";
            } catch (Exception e) {
                GangRelayClient.LOG.info("update check skipped: {}", Relay.describe(e));
            }
        });
    }

    /** At JVM exit: start a temp script that waits ~3s, deletes the old jar and moves the new one into place. */
    static void scheduleSwap(Path oldJar, Path update, Path newJar) {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                boolean win = System.getProperty("os.name").toLowerCase().contains("win");
                Path script = Files.createTempFile("gang_relay_update", win ? ".bat" : ".sh");
                String s = win
                        ? "@echo off\r\nping -n 4 127.0.0.1 >nul\r\ndel /f /q \"" + oldJar + "\"\r\nmove /y \"" + update + "\" \"" + newJar + "\" >nul\r\ndel \"%~f0\"\r\n"
                        : "sleep 3\nrm -f '" + oldJar + "'\nmv -f '" + update + "' '" + newJar + "'\nrm -f \"$0\"\n";
                Files.writeString(script, s, StandardCharsets.UTF_8);
                (win ? new ProcessBuilder("cmd", "/c", script.toString()) : new ProcessBuilder("sh", script.toString())).start();
            } catch (Exception ignored) {}
        }));
    }

    public static void main(String[] a) { // self-check: java Updater.java
        assert newer("1.10.0", "1.9.9");
        assert newer("1.1.0", "1.0.0");
        assert !newer("1.1.0", "1.1.0");
        assert !newer("1.0.9", "1.1.0");
        assert newer("2.0", "1.9.9");
    }
}

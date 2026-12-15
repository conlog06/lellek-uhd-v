package gg.lellek.hud;

import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Verbindung zum LellekClient-Launcher über Dateien im Ordner {@code lellek/} der Instanz:
 * <ul>
 *   <li>{@code perf.json} – jede Sekunde aktuelle FPS (für Verlauf und Vergleiche im Launcher)</li>
 *   <li>{@code benchmark-request.json} → Benchmark: misst FPS bei mehreren Sichtweiten, dreht dabei die Kamera,
 *       schreibt {@code benchmark-result.json} und stellt die Sichtweite danach wieder her</li>
 * </ul>
 * Ohne Launcher (Ordner fehlt) passiert nichts.
 */
public final class LauncherBridge {
    private LauncherBridge() {}

    private static int tick;
    private static final List<Integer> fpsSecond = new ArrayList<>();
    // Benchmark-Zustand
    private static int[] steps;
    private static int step = -1, stepTick, originalRd;
    private static final List<Integer> stepFps = new ArrayList<>();
    private static final StringBuilder results = new StringBuilder();
    private static final int WARMUP = 60, MEASURE = 240; // Ticks: 3 s Aufwärmen, 12 s messen

    private static Path dir(Minecraft mc) { return mc.gameDirectory.toPath().resolve("lellek"); }

    public static void tick(Minecraft mc) {
        Path d = dir(mc);
        if (!Files.isDirectory(d)) return;
        tick++;
        if (step >= 0) { benchTick(mc, d); return; }
        if (tick % 20 == 0) {
            int fps = mc.getFps();
            String where = mc.level == null ? "menu" : (mc.getCurrentServer() != null ? "server" : "world");
            write(d.resolve("perf.json"), String.format(Locale.ROOT, "{\"fps\":%d,\"at\":%d,\"where\":\"%s\",\"rd\":%d}", fps, System.currentTimeMillis(), where, safeRd(mc)));
            // Benchmark-Anfrage prüfen (nur in einer Welt, ohne offenes Menü)
            Path req = d.resolve("benchmark-request.json");
            if (mc.level != null && mc.player != null && LellekHud.screen(mc) == null && Files.exists(req)) startBench(mc, req);
        }
    }

    private static int safeRd(Minecraft mc) { try { return mc.options.renderDistance().get(); } catch (Throwable t) { return -1; } }

    private static void startBench(Minecraft mc, Path req) {
        int[] s = { 6, 10, 16, 24 };
        try {
            String txt = Files.readString(req, StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"steps\"\\s*:\\s*\\[([0-9,\\s]+)\\]").matcher(txt);
            if (m.find()) { String[] parts = m.group(1).split(","); List<Integer> l = new ArrayList<>(); for (String p : parts) if (!p.isBlank()) l.add(Math.max(2, Math.min(32, Integer.parseInt(p.trim())))); if (!l.isEmpty()) s = l.stream().mapToInt(Integer::intValue).toArray(); }
            Files.deleteIfExists(req);
        } catch (Exception e) { try { Files.deleteIfExists(req); } catch (Exception ignored) {} }
        steps = s; step = 0; stepTick = 0; stepFps.clear(); results.setLength(0);
        originalRd = safeRd(mc);
        applyRd(mc, steps[0]);
        LellekHud.log("Benchmark gestartet: " + java.util.Arrays.toString(steps));
    }

    private static void applyRd(Minecraft mc, int rd) { try { mc.options.renderDistance().set(rd); } catch (Throwable ignored) {} }

    private static void benchTick(Minecraft mc, Path d) {
        if (mc.level == null || mc.player == null) { abort(mc, d, "Welt verlassen"); return; }
        stepTick++;
        // Kamera langsam drehen – gleiche Bewegung bei jeder Stufe
        mc.player.setYRot(mc.player.getYRot() + 360f / (WARMUP + MEASURE));
        mc.getWindow().setTitle(LellekHud.CLIENT_NAME + " – Benchmark " + (step + 1) + "/" + steps.length + " (Sichtweite " + steps[step] + ")");
        if (stepTick > WARMUP && stepTick % 20 == 0) stepFps.add(mc.getFps());
        if (stepTick >= WARMUP + MEASURE) {
            int sum = 0, min = Integer.MAX_VALUE; for (int f : stepFps) { sum += f; min = Math.min(min, f); }
            int avg = stepFps.isEmpty() ? 0 : sum / stepFps.size();
            if (results.length() > 0) results.append(',');
            results.append(String.format(Locale.ROOT, "{\"rd\":%d,\"avg\":%d,\"min\":%d}", steps[step], avg, stepFps.isEmpty() ? 0 : min));
            step++; stepTick = 0; stepFps.clear();
            if (step >= steps.length) finish(mc, d, null); else applyRd(mc, steps[step]);
        }
    }

    private static void abort(Minecraft mc, Path d, String why) { finish(mc, d, why); }

    private static void finish(Minecraft mc, Path d, String error) {
        if (originalRd > 0) applyRd(mc, originalRd);
        String json = String.format(Locale.ROOT, "{\"at\":%d,\"results\":[%s],\"error\":%s}", System.currentTimeMillis(), results,
                error == null ? "null" : "\"" + error + "\"");
        write(d.resolve("benchmark-result.json"), json);
        LellekHud.log("Benchmark fertig: " + results);
        step = -1; steps = null;
    }

    private static void write(Path f, String s) {
        try { Path tmp = f.resolveSibling(f.getFileName() + ".tmp"); Files.writeString(tmp, s, StandardCharsets.UTF_8); Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
        catch (Exception e) { try { Files.writeString(f, s, StandardCharsets.UTF_8); } catch (Exception ignored) {} }
    }
}

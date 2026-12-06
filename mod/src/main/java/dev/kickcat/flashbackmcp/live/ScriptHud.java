package dev.kickcat.flashbackmcp.live;

import dev.kickcat.flashbackmcp.common.plan.Vec3;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.Locale;

/**
 * The panel at the top of the screen while a script runs: what the AI is doing, how to take
 * control, and in guide mode an arrow to the next point. The HUD is not part of Flashback
 * recordings.
 */
public final class ScriptHud {

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GREY = 0xFFB0B0B0;
    private static final int GOLD = 0xFFFFCC55;
    private static final int GREEN = 0xFF66FF88;
    private static final int RED = 0xFFFF6666;

    private ScriptHud() {
    }

    public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        ScriptRunner r = ScriptRunner.current();
        Minecraft mc = Minecraft.getInstance();
        if (r == null || mc.player == null) {
            return;
        }
        boolean running = r.isRunning();
        if (!running && System.currentTimeMillis() - r.endedAt > 6000) {
            return;
        }
        Font font = mc.font;
        int cx = g.guiWidth() / 2;
        int y = 4;

        String title = (r.mode == ScriptRunner.Mode.AUTO ? "AI is walking" : "AI guide") + ": " + r.name;
        String line2;
        int line2Colour;
        if (running) {
            line2 = r.stepText;
            line2Colour = WHITE;
        } else {
            line2 = switch (r.state) {
                case FINISHED -> "Finished";
                case STOPPED -> "Stopped: " + r.reason;
                case FAILED -> "Failed: " + r.reason;
                default -> "";
            };
            line2Colour = r.state == ScriptRunner.State.FAILED ? RED : r.state == ScriptRunner.State.STOPPED ? GOLD : GREEN;
        }
        String line3 = running ? r.progressText : "";
        String hint = running && r.mode == ScriptRunner.Mode.AUTO ? "Press W A S D, Space or Esc to take control" : "";

        int width = Math.max(font.width(title), Math.max(font.width(line2), Math.max(font.width(line3), font.width(hint)))) + 12;
        width = Math.min(width, g.guiWidth() - 8);
        boolean arrow = running && r.mode == ScriptRunner.Mode.GUIDE && r.guideTarget != null;
        int height = 12 + 11 + (line3.isEmpty() ? 0 : 11) + (hint.isEmpty() ? 0 : 11) + (arrow ? 30 : 0) + 2;
        g.fill(cx - width / 2, y - 2, cx + width / 2, y + height, 0x90000000);

        g.centeredText(font, title, cx, y + 1, GOLD);
        y += 12;
        g.centeredText(font, shorten(font, line2, width - 8), cx, y, line2Colour);
        y += 11;
        if (!line3.isEmpty()) {
            g.centeredText(font, line3, cx, y, GREY);
            y += 11;
        }
        if (!hint.isEmpty()) {
            g.centeredText(font, hint, cx, y, GREY);
            y += 11;
        }
        if (arrow) {
            LocalPlayer p = mc.player;
            Vec3 t = r.guideTarget;
            double dx = t.x() - p.getX();
            double dz = t.z() - p.getZ();
            float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float rel = Mth.wrapDegrees(targetYaw - p.getYRot());
            String glyph = ARROWS[Math.floorMod(Math.round(rel / 45f), 8)];
            boolean ahead = Math.abs(rel) < 20;
            g.pose().pushMatrix();
            g.pose().translate(cx, y + 2);
            g.pose().scale(3, 3);
            g.centeredText(font, glyph, 0, 0, ahead ? GREEN : GOLD);
            g.pose().popMatrix();
            double dist = Math.hypot(dx, dz);
            double dy = t.y() - p.getY();
            String extra = String.format(Locale.ROOT, "%.0f m%s", dist, dy > 1.2 ? " (up)" : dy < -1.2 ? " (down)" : "");
            g.text(font, extra, cx + 16, y + 10, WHITE);
        }
        if (running && r.hudNote != null && r.ticks < r.hudNoteUntil) {
            int ny = 4 + height + 4;
            int nw = font.width(r.hudNote) + 12;
            g.fill(cx - nw / 2, ny - 2, cx + nw / 2, ny + 11, 0x90000000);
            g.centeredText(font, r.hudNote, cx, ny, GOLD);
        }
    }

    private static String shorten(Font font, String text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        String s = text;
        while (s.length() > 4 && font.width(s + "...") > width) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "...";
    }
}

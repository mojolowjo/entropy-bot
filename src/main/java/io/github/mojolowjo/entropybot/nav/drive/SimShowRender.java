package io.github.mojolowjo.entropybot.nav.drive;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * Sim view (m0j 2026-11-29, {@code aa nav show}): draws {@link SimShow} in the world, through terrain.
 * <ul>
 *   <li>The steerer's last test: one line per key choice tried, along the ghost's feet tick by tick, its name at the end;
 *       green for the choice it holds, white for the rest, red for a try that hurt.</li>
 *   <li>A steer-only trip ({@code aa nav steer}): the ghost body's whole way as a purple line, a body-sized box where
 *       the real body should be in the playback, and the trip's state over the end.</li>
 *   <li>The route checker's part: a flat square on each planned cell, and the ghost's flight over them as a blue line
 *       (red once it refuses), its verdict at the end.</li>
 * </ul>
 * Drawing only: it reads the published, immutable data and never touches the game state. A failure is logged a few
 * times, never let into the frame loop.
 *
 * <p>Pure: no (rendering; the data is {@link SimShow}, JUnit SimShowTest). Loader notes: NeoForge
 * {@code RenderLevelStageEvent} at {@code AFTER_TRANSLUCENT_BLOCKS}, registered from {@code WatchEvents.register};
 * vanilla {@code RenderType.lines()}, {@code LevelRenderer.renderLineBox}, {@code Font.drawInBatch} with
 * {@code DisplayMode.SEE_THROUGH} as name tags do. Fabric: WorldRenderEvents.AFTER_TRANSLUCENT, the same vanilla calls.
 */
public final class SimShowRender {
    private SimShowRender() {}

    private static int errors;
    /** The name tags' scale (vanilla's 0.025) a little smaller: eight labels sit close together. */
    private static final float LABEL_SCALE = 0.018f;                           // structural: text size in the world

    /** Half the size of the box drawn where a try ends. */
    private static final double END_BOX = 0.12;                                // structural: marker size in blocks
    /** Thicker than vanilla's 1 so a try's line reads from a few blocks off. */
    private static final float LINE_WIDTH = 3f;                                // structural: pixels

    /** A try's name sits this far over its end, each next one a step higher, so eight names do not overlap. */
    private static final double LABEL_UP = 1.0, LABEL_STEP = 0.22;             // structural: label layout in blocks

    public static void onStage(RenderLevelStageEvent e) {
        if (!SimShow.on || e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        SimShow.Test test = SimShow.test;
        SimShow.Route route = SimShow.route;
        SimShow.Trip trip = SimShow.trip;
        if (test == null && route == null && trip == null) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            Vec3 cam = e.getCamera().getPosition();
            PoseStack ps = e.getPoseStack();
            MultiBufferSource.BufferSource buf = mc.renderBuffers().bufferSource();
            ps.pushPose();
            try {
                ps.translate(-cam.x, -cam.y, -cam.z);
                VertexConsumer vc = buf.getBuffer(RenderType.lines());
                if (route != null) {
                    int[] c = route.cells();
                    for (int i = 0; i + 2 < c.length; i += 3) {
                        LevelRenderer.renderLineBox(ps, vc, new AABB(c[i] + 0.15, c[i + 1] + 0.01, c[i + 2] + 0.15, c[i] + 0.85, c[i + 1] + 0.02, c[i + 2] + 0.85), 1f, 0.85f, 0.3f, 1f);
                    }
                    float r = route.refused() ? 1f : 0.25f, g = route.refused() ? 0.25f : 0.55f, b = route.refused() ? 0.25f : 1f;
                    line(ps, vc, route.flight(), r, g, b);
                }
                if (trip != null) {                                             // steer-only trip: the ghost body's whole way, purple
                    line(ps, vc, trip.track(), 0.8f, 0.35f, 1f);
                    int at = trip.at(), n = trip.track().length / 3;
                    if (at >= 0 && at < n) {
                        double x = trip.track()[at * 3], y = trip.track()[at * 3 + 1], z = trip.track()[at * 3 + 2];
                        LevelRenderer.renderLineBox(ps, vc, new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3), 0.8f, 0.35f, 1f, 1f);
                    }
                }
                if (test != null) {
                    for (SimShow.Try t : test.tries()) {
                        float[] col = colour(t, test.held());
                        line(ps, vc, t.points(), col[0], col[1], col[2]);
                        int n = t.size();
                        if (n > 0) {                                            // a small box where the try ends, easier to see than the line
                            double x = t.points()[n * 3 - 3], y = t.points()[n * 3 - 2] + 0.1, z = t.points()[n * 3 - 1];
                            LevelRenderer.renderLineBox(ps, vc, new AABB(x - END_BOX, y, z - END_BOX, x + END_BOX, y + 2 * END_BOX, z + END_BOX), col[0], col[1], col[2], 1f);
                        }
                    }
                }
                RenderSystem.disableDepthTest();
                RenderSystem.lineWidth(LINE_WIDTH);
                try {
                    buf.endBatch(RenderType.lines());
                } finally {
                    RenderSystem.lineWidth(1f);
                    RenderSystem.enableDepthTest();
                }
                Font font = mc.font;
                if (test != null) {
                    int k = 0;
                    for (SimShow.Try t : test.tries()) {
                        int n = t.size();
                        double up = LABEL_UP + LABEL_STEP * k++;                 // stacked: the tries end close together
                        if (n == 0) continue;
                        float[] col = colour(t, test.held());
                        String s = t.name() + (t.name().equals(test.held()) ? " (held)" : "") + (t.hurt() ? " (hurts)" : "");
                        label(ps, e, font, buf, s, t.points()[n * 3 - 3], t.points()[n * 3 - 2] + up, t.points()[n * 3 - 1], col);
                    }
                }
                if (trip != null && trip.track().length >= 3) {
                    double[] f = trip.track();
                    label(ps, e, font, buf, trip.state(), f[f.length - 3], f[f.length - 2] + 2.4, f[f.length - 1], new float[]{0.85f, 0.5f, 1f});
                }
                if (route != null && route.verdict() != null && route.flight().length >= 3) {
                    double[] f = route.flight();
                    label(ps, e, font, buf, "ghost " + route.verdict(), f[f.length - 3], f[f.length - 2] + 2.2, f[f.length - 1],
                            route.refused() ? new float[]{1f, 0.3f, 0.3f} : new float[]{0.4f, 0.7f, 1f});
                }
                buf.endBatch();
            } finally {
                ps.popPose();
            }
        } catch (Throwable t) {
            if (errors++ < 5) LogUtils.getLogger().warn("[entropybot] nav show: draw failed: {}", t.toString());   // structural: log throttle
        }
    }

    /** Green for the held choice, red for a try that hurt, white for the rest (grey vanished on stone in the cloud check). */
    static float[] colour(SimShow.Try t, String held) {
        if (t.hurt()) return new float[]{1f, 0.2f, 0.2f};
        if (t.name().equals(held)) return new float[]{0.2f, 1f, 0.2f};
        return new float[]{1f, 1f, 1f};
    }

    /** A line through the points (x, y, z triples), lifted a little off the feet so it shows above the floor. */
    private static void line(PoseStack ps, VertexConsumer vc, double[] p, float r, float g, float b) {
        PoseStack.Pose pose = ps.last();
        for (int i = 3; i + 2 < p.length; i += 3) {
            float x0 = (float) p[i - 3], y0 = (float) p[i - 2] + 0.1f, z0 = (float) p[i - 1];
            float x1 = (float) p[i], y1 = (float) p[i + 1] + 0.1f, z1 = (float) p[i + 2];
            float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-4f) continue;                                          // structural: a tick standing still
            dx /= len;
            dy /= len;
            dz /= len;
            vc.addVertex(pose.pose(), x0, y0, z0).setColor(r, g, b, 1f).setNormal(pose, dx, dy, dz);
            vc.addVertex(pose.pose(), x1, y1, z1).setColor(r, g, b, 1f).setNormal(pose, dx, dy, dz);
        }
    }

    /** A name-tag style label facing the camera, seen through blocks. */
    private static void label(PoseStack ps, RenderLevelStageEvent e, Font font, MultiBufferSource buf, String s, double x, double y, double z, float[] col) {
        ps.pushPose();
        try {
            ps.translate(x, y, z);
            ps.mulPose(e.getCamera().rotation());
            ps.scale(LABEL_SCALE, -LABEL_SCALE, LABEL_SCALE);
            int rgb = 0xFF000000 | (Math.round(col[0] * 255) << 16) | (Math.round(col[1] * 255) << 8) | Math.round(col[2] * 255);
            font.drawInBatch(s, -font.width(s) / 2f, 0, rgb, false, ps.last().pose(), buf, Font.DisplayMode.SEE_THROUGH, 0x40000000, LightTexture.FULL_BRIGHT);
        } finally {
            ps.popPose();
        }
    }
}

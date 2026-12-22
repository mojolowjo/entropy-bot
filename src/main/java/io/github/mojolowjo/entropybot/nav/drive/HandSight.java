package io.github.mojolowjo.entropybot.nav.drive;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * Which point of a block the eyes see from a place: the middle and the six sides of its real shape (a chest and many mod blocks
 * are smaller than a cube; rules set 5, rule 5), or a grid of points on one side. Pure: no, it reads the live level (JUnit:
 * HandSightTest for the points). Loader notes: vanilla {@code BlockState#getShape}, {@code Level#clip}.
 */
public final class HandSight {
    private HandSight() {}

    /** The order of the sides to place against, by the clicked side: a top first, then the sides, then an underside (set 6, rule 1). */
    public static final List<Direction> FACE_ORDER = List.of(Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.DOWN);

    private static final double IN = 0.01;                                     // structural: just inside a side, so the ray enters through it
    private static final double[] GRID = {0, 0.3, -0.3};                       // structural: the middle of a side, then a third of it either way (the fork's)

    /** A seen point of a side. */
    public record Seen(Vec3 at, Direction face) {}

    /** The middle and the six side middles of the box, in the block's own cell. */
    static List<Vec3> points(AABB b) {
        List<Vec3> l = new ArrayList<>();
        l.add(b.getCenter());
        for (Direction d : FACE_ORDER) l.addAll(points(b, d).subList(0, 1));
        return l;
    }

    /** Nine points on one side of the box, its middle first. */
    static List<Vec3> points(AABB b, Direction d) {
        Vec3 c = b.getCenter();
        double hx = b.getXsize() / 2, hy = b.getYsize() / 2, hz = b.getZsize() / 2;
        List<Vec3> l = new ArrayList<>();
        for (double u : GRID) for (double v : GRID) {
            double x = u * b.getXsize(), y = v * b.getYsize(), z = (d.getAxis() == Direction.Axis.X ? u : v) * b.getZsize();
            l.add(switch (d.getAxis()) {
                case X -> new Vec3(c.x + d.getStepX() * (hx - IN), c.y + y, c.z + z);
                case Y -> new Vec3(c.x + x, c.y + d.getStepY() * (hy - IN), c.z + z);
                case Z -> new Vec3(c.x + x, c.y + y, c.z + d.getStepZ() * (hz - IN));
            });
        }
        return l;
    }

    private static AABB box(Player p, BlockPos on) {
        BlockState st = p.level().getBlockState(on);
        VoxelShape s = st.getShape(p.level(), on);
        return (s.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : s.bounds()).move(on);
    }

    private static BlockHitResult ray(Player p, Vec3 eye, Vec3 to, double reach) {
        Vec3 dir = to.subtract(eye);
        if (dir.lengthSqr() < 1e-9) return null;                               // structural: the eye is on the point
        BlockHitResult r = p.level().clip(new ClipContext(eye, eye.add(dir.normalize().scale(reach)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        return r.getType() == HitResult.Type.BLOCK ? r : null;
    }

    /** A point of the block seen from {@code eye} within {@code reach}, any side; null: none. */
    public static Seen any(Player p, Vec3 eye, double reach, BlockPos on) {
        for (Vec3 v : points(box(p, on))) {
            BlockHitResult r = ray(p, eye, v, reach);
            if (r != null && r.getBlockPos().equals(on)) return new Seen(v, null);
        }
        return null;
    }

    /** The first of the sides seen from {@code eye}; null: none of them. */
    public static Seen side(Player p, Vec3 eye, double reach, BlockPos on, List<Direction> sides) {
        AABB b = box(p, on);
        for (Direction d : sides) for (Vec3 v : points(b, d)) {
            BlockHitResult r = ray(p, eye, v, reach);
            if (r != null && r.getBlockPos().equals(on) && r.getDirection() == d) return new Seen(v, d);
        }
        return null;
    }
}

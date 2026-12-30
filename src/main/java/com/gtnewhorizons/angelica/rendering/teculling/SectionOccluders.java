package com.gtnewhorizons.angelica.rendering.teculling;

import java.util.Arrays;

/**
 * Turns a section's solid blocks into a short list of large solid boxes, used to test whether a tile entity is hidden
 * behind walls ({@link OcclusionBuffer}).
 *
 * <p>The input is the section plus the touching cells of its 26 neighbours. A box may reach one block into the neighbour, so the
 * boxes of two touching sections overlap and a wall that crosses a section border has no seam between its boxes.
 *
 * <p>Every box is solid throughout: each cell in it was opaque in the input. Leaving a box out only means less gets
 * hidden, so small boxes and boxes past {@link #MAX_BOXES} are dropped.
 */
public final class SectionOccluders {

    /** Cells per axis: 16 plus one on each side. Cell 0 is one block before the section's origin. */
    public static final int SIZE = 18;
    public static final int[] NONE = new int[0];
    /** Stands for boxes that are being made. */
    public static final int[] PENDING = new int[0];

    static final int MAX_BOXES = 32;
    /** Smallest largest-face area, in blocks, worth keeping. */
    private static final int MIN_FACE = 4;
    private static final int MAX_SEEDS = 256;

    private static final int X = 0, Y = 1, Z = 2;
    /** Axis orders to grow a seed in; each favours a different wall direction. */
    private static final int[][] ORDERS = {{X, Z, Y}, {X, Y, Z}, {Z, Y, X}};

    /** Rows of opaque cells, bit x of {@code rows[y * SIZE + z]}. */
    private final int[] rows = new int[SIZE * SIZE];
    private final int[] open = new int[SIZE * SIZE];
    private final int[] box = new int[6];
    private final long[] found = new long[MAX_SEEDS];

    public void clear() {
        Arrays.fill(rows, 0);
    }

    /** Index into a section's rows of solid cells, which hold one bit per x. */
    public static int rowIndex(int y, int z) {
        return y << 4 | z;
    }

    /**
     * Adds the section itself (offset 0, 0, 0) or the cells of a neighbour that touch it.
     *
     * @param solidRows the section's solid cells, bit x of element {@link #rowIndex}, or null if it has none
     */
    public void load(int dx, int dy, int dz, short[] solidRows) {
        if (solidRows == null) return;
        final int fromY = dy < 0 ? 15 : 0, toY = dy > 0 ? 0 : 15, fromZ = dz < 0 ? 15 : 0, toZ = dz > 0 ? 0 : 15;
        for (int y = fromY; y <= toY; y++) {
            for (int z = fromZ; z <= toZ; z++) {
                final int row = solidRows[rowIndex(y, z)] & 0xFFFF;
                rows[(y + dy * 16 + 1) * SIZE + z + dz * 16 + 1] |= dx < 0 ? row >> 15 : dx > 0 ? (row & 1) << 17 : row << 1;
            }
        }
    }

    /** Loads a section and its 26 neighbours; element {@code (dz + 1) * 9 + (dy + 1) * 3 + dx + 1} is the one at that offset. */
    public void loadAll(short[][] solidRows) {
        for (int i = 0; i < 27; i++) load(i % 3 - 1, i / 3 % 3 - 1, i / 9 - 1, solidRows[i]);
    }

    /** Whether two versions of a section's solid cells agree wherever they touch the neighbour at this offset. */
    public static boolean sameTouching(int dx, int dy, int dz, short[] a, short[] b) {
        if (a == b) return true;
        final int mask = dx < 0 ? 1 : dx > 0 ? 1 << 15 : 0xFFFF;
        final int fromY = dy > 0 ? 15 : 0, toY = dy < 0 ? 0 : 15, fromZ = dz > 0 ? 15 : 0, toZ = dz < 0 ? 0 : 15;
        for (int y = fromY; y <= toY; y++) {
            for (int z = fromZ; z <= toZ; z++) {
                final int r = rowIndex(y, z);
                if ((((a != null ? a[r] : 0) ^ (b != null ? b[r] : 0)) & mask) != 0) return false;
            }
        }
        return true;
    }

    /** @return packed boxes, largest first; read them with {@link #min} and {@link #max} */
    public int[] build() {
        // Seeds come only from the section's own 16x16x16; the border cells are there to be grown into.
        final int inner = 0xFFFF << 1;
        boolean any = false;
        for (int y = 1; y <= 16; y++) {
            for (int z = 1; z <= 16; z++) {
                final int r = y * SIZE + z;
                any |= (open[r] = rows[r] & inner) != 0;
            }
        }
        if (!any) return NONE;

        int count = 0, seeds = 0;
        scan:
        for (int y = 1; y <= 16; y++) {
            for (int z = 1; z <= 16; z++) {
                final int r = y * SIZE + z;
                while (open[r] != 0) {
                    if (seeds++ == MAX_SEEDS) break scan;
                    final int x = Integer.numberOfTrailingZeros(open[r]);
                    final long best = largestFrom(x, y, z);
                    final int packed = (int) best;
                    cover(packed);
                    if ((int) (best >>> 32) >= MIN_FACE) found[count++] = best;
                }
            }
        }
        if (count == 0) return NONE;
        Arrays.sort(found, 0, count);
        final int[] out = new int[Math.min(count, MAX_BOXES)];
        for (int i = 0; i < out.length; i++) out[i] = (int) found[count - 1 - i];
        return out;
    }

    /** The largest-faced solid box any growth order finds around the cell: face area in the high half, box in the low. */
    private long largestFrom(int x, int y, int z) {
        long best = -1;
        for (int[] order : ORDERS) {
            final int[] b = box;
            b[0] = x; b[1] = y; b[2] = z;
            b[3] = x + 1; b[4] = y + 1; b[5] = z + 1;
            for (int axis : order) {
                while (b[axis] > 0 && slabSolid(b, axis, b[axis] - 1)) b[axis]--;
                while (b[axis + 3] < SIZE && slabSolid(b, axis, b[axis + 3])) b[axis + 3]++;
            }
            final int dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
            final long face = Math.max(dx * dy, Math.max(dx * dz, dy * dz));
            final long candidate = face << 32 | pack(b[0], b[1], b[2], b[3], b[4], b[5]);
            if (candidate > best) best = candidate;
        }
        return best;
    }

    private boolean slabSolid(int[] b, int axis, int at) {
        if (axis == X) {
            for (int y = b[1]; y < b[4]; y++) {
                for (int z = b[2]; z < b[5]; z++) if ((rows[y * SIZE + z] >> at & 1) == 0) return false;
            }
            return true;
        }
        final int mask = (1 << b[3]) - (1 << b[0]);
        if (axis == Y) {
            for (int z = b[2]; z < b[5]; z++) if ((rows[at * SIZE + z] & mask) != mask) return false;
        } else {
            for (int y = b[1]; y < b[4]; y++) if ((rows[y * SIZE + at] & mask) != mask) return false;
        }
        return true;
    }

    private void cover(int packed) {
        final int mask = (1 << max(packed, X) + 1) - (1 << min(packed, X) + 1);
        for (int y = min(packed, Y) + 1; y <= max(packed, Y); y++) {
            for (int z = min(packed, Z) + 1; z <= max(packed, Z); z++) open[y * SIZE + z] &= ~mask;
        }
    }

    private static int pack(int x0, int y0, int z0, int x1, int y1, int z1) {
        return x0 | y0 << 5 | z0 << 10 | x1 << 15 | y1 << 20 | z1 << 25;
    }

    /** Lower bound on an axis (0 x, 1 y, 2 z), in blocks from the section origin, from -1 to 16. */
    public static int min(int packed, int axis) {
        return (packed >> 5 * axis & 31) - 1;
    }

    /** Upper bound on an axis, in blocks from the section origin, from 0 to 17. */
    public static int max(int packed, int axis) {
        return (packed >> 15 + 5 * axis & 31) - 1;
    }
}

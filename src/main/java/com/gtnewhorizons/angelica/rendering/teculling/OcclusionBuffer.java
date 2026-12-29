package com.gtnewhorizons.angelica.rendering.teculling;

import org.joml.Matrix4fc;

import java.util.Arrays;

/**
 * A small depth map drawn on the CPU from solid boxes, used to prove that a box is hidden behind them.
 *
 * <p>Every rounding goes the safe way, so {@link #hidden} never claims a box is hidden when any part of it could be
 * seen; it can only miss some that are:
 * <ul>
 *   <li>a solid box fills a pixel only if every sight line through that pixel hits the box;</li>
 *   <li>the depth it stores is the farthest point at which any of those lines enters it;</li>
 *   <li>a tested box covers every pixel it might touch, at the depth of its nearest corner.</li>
 * </ul>
 *
 * <p>There is no draw order to get right, since each pixel keeps the nearest depth, and no result from an earlier
 * frame is used. Each edge of a solid box's outline is a plane through the eye, and one over depth is linear across the
 * screen, so everything here is a sum of linear functions of the pixel position. That also means boxes beside or
 * behind the camera need no clipping.
 *
 * <p>Coordinates are relative to the same origin as the model view matrix passed to {@link #begin}.
 */
public final class OcclusionBuffer {

    /** Closer than this to the eye nothing is trusted: the game clips geometry at 0.05 blocks. */
    private static final double NEAR = 0.06;

    private int width, height;
    /** One over the depth by which every sight line through the pixel has hit something solid; 0 if some may not. */
    private float[] inverse = new float[0];

    /** Clip x, y and w rows of projection * model view, without translation. */
    private double r00, r01, r02, r10, r11, r12, r30, r31, r32;
    /** Sight line through pixel (px, py), scaled to depth 1: origin + px * stepX + py * stepY, per axis. */
    private final double[] origin = new double[3], stepX = new double[3], stepY = new double[3];
    private final double[] eye = new double[3];

    private final double[] lo = new double[3], hi = new double[3];
    private final double[] edge0 = new double[8], edgeX = new double[8], edgeY = new double[8];
    private final double[] depth0 = new double[3], depthX = new double[3], depthY = new double[3];
    private int edges, fronts;
    private double minPx, minPy, maxPx, maxPy, minW;
    private boolean offScreen;

    /**
     * Clears the map and sets the camera.
     *
     * @return false if the matrices are not a perspective view, in which case nothing may be tested
     */
    public boolean begin(Matrix4fc modelView, Matrix4fc projection, int width, int height) {
        if (this.inverse.length != width * height) this.inverse = new float[width * height];
        else Arrays.fill(this.inverse, 0f);
        this.width = width;
        this.height = height;

        final double[] x = row(projection.m00(), projection.m10(), projection.m20(), projection.m30(), modelView);
        final double[] y = row(projection.m01(), projection.m11(), projection.m21(), projection.m31(), modelView);
        final double[] w = row(projection.m03(), projection.m13(), projection.m23(), projection.m33(), modelView);
        r00 = x[0]; r01 = x[1]; r02 = x[2];
        r10 = y[0]; r11 = y[1]; r12 = y[2];
        r30 = w[0]; r31 = w[1]; r32 = w[2];

        // Cofactors of the 3x3 matrix with rows x, y, w. Its inverse takes (ndc x, ndc y, 1) to a line of depth 1.
        final double c00 = r11 * r32 - r12 * r31, c01 = r12 * r30 - r10 * r32, c02 = r10 * r31 - r11 * r30;
        final double det = r00 * c00 + r01 * c01 + r02 * c02;
        if (!(Math.abs(det) > 1e-9)) return false;
        final double[][] inv = {
            {c00 / det, (r02 * r31 - r01 * r32) / det, (r01 * r12 - r02 * r11) / det},
            {c01 / det, (r00 * r32 - r02 * r30) / det, (r02 * r10 - r00 * r12) / det},
            {c02 / det, (r01 * r30 - r00 * r31) / det, (r00 * r11 - r01 * r10) / det}};
        for (int a = 0; a < 3; a++) {
            stepX[a] = inv[a][0] * 2 / width;
            stepY[a] = inv[a][1] * 2 / height;
            origin[a] = inv[a][2] - inv[a][0] - inv[a][1];
            // The eye is where clip x, y and w are all zero.
            eye[a] = -(inv[a][0] * x[3] + inv[a][1] * y[3] + inv[a][2] * w[3]);
            if (!(Math.abs(eye[a]) < 1e6)) return false;
        }
        return true;
    }

    private static double[] row(double a, double b, double c, double d, Matrix4fc m) {
        return new double[] {
            a * m.m00() + b * m.m01() + c * m.m02() + d * m.m03(),
            a * m.m10() + b * m.m11() + c * m.m12() + d * m.m13(),
            a * m.m20() + b * m.m21() + c * m.m22() + d * m.m23(),
            a * m.m30() + b * m.m31() + c * m.m32() + d * m.m33()};
    }

    /** Eye position on an axis (0 x, 1 y, 2 z), relative to the model view origin. */
    public double eye(int axis) {
        return eye[axis];
    }

    /** Draws a box that is solid throughout. Any order gives the same answers; nearest first is fastest. */
    public void addSolid(double x0, double y0, double z0, double x1, double y1, double z1) {
        lo[0] = x0 - eye[0]; lo[1] = y0 - eye[1]; lo[2] = z0 - eye[2];
        hi[0] = x1 - eye[0]; hi[1] = y1 - eye[1]; hi[2] = z1 - eye[2];

        final int fromRow, toRow;
        if (project()) {
            if (maxPx <= 0 || minPx >= width || maxPy <= 0 || minPy >= height) return;
            // Nothing thinner than a pixel can fill one.
            if (maxPx - minPx < 1 || maxPy - minPy < 1) return;
            // Behind walls already drawn it can add nothing. Drawing near walls first makes this the common case.
            if (covered()) return;
            fromRow = (int) Math.max(0, Math.ceil(minPy));
            toRow = (int) Math.min(height, Math.floor(maxPy));
        } else if (offScreen) {
            return;
        } else {
            fromRow = 0;
            toRow = height;
        }

        fronts = 0;
        for (int a = 0; a < 3; a++) {
            final double plane = lo[a] > 0 ? lo[a] : hi[a] < 0 ? hi[a] : 0;
            if (plane == 0) continue;
            // A line of depth 1 reaches the plane at depth plane / direction, so one over that depth is linear.
            depthX[fronts] = stepX[a] / plane;
            depthY[fronts] = stepY[a] / plane;
            depth0[fronts++] = origin[a] / plane;
        }
        if (fronts == 0) return; // the eye is inside

        edges = 0;
        for (int a = 0; a < 2; a++) {
            for (int b = a + 1; b < 3; b++) {
                final double centerA = (lo[a] + hi[a]) / 2, centerB = (lo[b] + hi[b]) / 2;
                for (int side = 0; side < 4; side++) {
                    final boolean highA = (side & 1) != 0, highB = (side & 2) != 0;
                    final boolean frontA = highA ? hi[a] < 0 : lo[a] > 0;
                    final boolean frontB = highB ? hi[b] < 0 : lo[b] > 0;
                    if (frontA == frontB) continue; // not on the outline
                    final double ea = highA ? hi[a] : lo[a], eb = highB ? hi[b] : lo[b];
                    final double sign = ea * centerB - eb * centerA >= 0 ? 1 : -1;
                    final double sa = -sign * eb, sb = sign * ea;
                    edgeX[edges] = sa * stepX[a] + sb * stepX[b];
                    edgeY[edges] = sa * stepY[a] + sb * stepY[b];
                    edge0[edges++] = sa * origin[a] + sb * origin[b];
                }
            }
        }

        // From here every function is evaluated at the pixel corner where it is smallest.
        for (int e = 0; e < edges; e++) {
            edge0[e] += Math.min(edgeX[e], 0) + Math.min(edgeY[e], 0);
            // Solved for x: the column where the line crosses a row is itself linear in the row.
            if (edgeX[e] != 0) {
                edge0[e] /= -edgeX[e];
                edgeY[e] /= -edgeX[e];
            }
        }
        for (int f = 0; f < fronts; f++) depth0[f] += Math.min(depthX[f], 0) + Math.min(depthY[f], 0);
        for (int f = fronts; f < 3; f++) {
            depth0[f] = depth0[0];
            depthX[f] = depthX[0];
            depthY[f] = depthY[0];
        }

        for (int y = fromRow; y < toRow; y++) fillRow(y);
    }

    private void fillRow(int y) {
        double from = 0, to = width;
        for (int e = 0; e < edges; e++) {
            final double at = edge0[e] + edgeY[e] * y, slope = edgeX[e];
            if (slope > 0) from = Math.max(from, at);
            else if (slope < 0) to = Math.min(to, at + 1);
            else if (at < 0) return;
        }
        final int first = (int) Math.ceil(from), end = (int) Math.floor(to);
        if (first >= end) return;

        // Doubles, since the values must stay exact far from the eye, where they are smallest.
        final double ax = depthX[0], bx = depthX[1], cx = depthX[2];
        final double a = depth0[0] + depthY[0] * y, b = depth0[1] + depthY[1] * y, c = depth0[2] + depthY[2] * y;
        final float[] map = inverse;
        final int row = y * width, last = end - 1;
        // Each is linear, so its largest value on the row is at one of the ends.
        final double largest = Math.min(Math.max(a + ax * first, a + ax * last),
            Math.min(Math.max(b + bx * first, b + bx * last), Math.max(c + cx * first, c + cx * last)));
        if (largest < 1 / NEAR) {
            // Written so the compiler can do several pixels at once; nearly every row takes this path.
            for (int i = first; i < end; i++) {
                map[row + i] = Math.max(map[row + i], (float) Math.min(a + ax * i, Math.min(b + bx * i, c + cx * i)));
            }
        } else {
            for (int i = first; i < end; i++) {
                final double d = Math.min(a + ax * i, Math.min(b + bx * i, c + cx * i));
                if (d < 1 / NEAR) map[row + i] = Math.max(map[row + i], (float) d);
            }
        }
    }

    /** @return true only if solid boxes drawn so far hide every point of this box */
    public boolean hidden(double x0, double y0, double z0, double x1, double y1, double z1) {
        lo[0] = x0 - eye[0]; lo[1] = y0 - eye[1]; lo[2] = z0 - eye[2];
        hi[0] = x1 - eye[0]; hi[1] = y1 - eye[1]; hi[2] = z1 - eye[2];
        return project() && covered();
    }

    /** Whether every pixel the projected box might touch is solid nearer than the box's nearest corner. */
    private boolean covered() {
        final int left = (int) Math.max(0, Math.floor(minPx)), right = (int) Math.min(width, Math.ceil(maxPx));
        final int top = (int) Math.max(0, Math.floor(minPy)), bottom = (int) Math.min(height, Math.ceil(maxPy));
        if (left >= right || top >= bottom) return false; // off screen is the frustum test's business

        // The margin absorbs float rounding in the stored depths.
        final float nearest = (float) (1 / minW * 1.0001);
        for (int y = top; y < bottom; y++) {
            for (int i = y * width + left, n = y * width + right; i < n; i++) {
                if (!(inverse[i] >= nearest)) return false;
            }
        }
        return true;
    }

    /**
     * Finds the pixel rectangle around the corners in {@link #lo} and {@link #hi}, and the depth of the nearest.
     *
     * @return false if a corner is too close to or behind the eye for that; {@link #offScreen} then says whether the
     *         box is outside the view altogether
     */
    private boolean project() {
        minPx = minPy = minW = Double.POSITIVE_INFINITY;
        maxPx = maxPy = Double.NEGATIVE_INFINITY;
        int outside = 31;
        for (int corner = 0; corner < 8; corner++) {
            final double x = (corner & 1) != 0 ? hi[0] : lo[0];
            final double y = (corner & 2) != 0 ? hi[1] : lo[1];
            final double z = (corner & 4) != 0 ? hi[2] : lo[2];
            final double w = r30 * x + r31 * y + r32 * z;
            final double cx = r00 * x + r01 * y + r02 * z, cy = r10 * x + r11 * y + r12 * z;
            outside &= (w <= 0 ? 1 : 0) | (cx > w ? 2 : 0) | (cx < -w ? 4 : 0) | (cy > w ? 8 : 0) | (cy < -w ? 16 : 0);
            minW = Math.min(minW, w);
            if (w < NEAR) continue;
            final double px = (cx / w + 1) * 0.5 * width, py = (cy / w + 1) * 0.5 * height;
            minPx = Math.min(minPx, px);
            maxPx = Math.max(maxPx, px);
            minPy = Math.min(minPy, py);
            maxPy = Math.max(maxPy, py);
        }
        offScreen = outside != 0;
        return minW >= NEAR;
    }
}

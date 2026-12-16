package cn.ratwl.androidloginios.channel.net;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 纯 Java QR 码渲染器（上游 Kotlin QrBitmapGenerator.kt 的移植，Byte 模式 ECC-L v1..14）。 */
public final class QrBitmapGenerator {

    private QrBitmapGenerator() {}

    private static final int[] EXP_TABLE = new int[512];
    private static final int[] LOG_TABLE = new int[256];

    private static final class VersionSpec {
        final int version;
        final int totalCodewords;
        final int ecPerBlock;
        final int blocksG1;
        final int dataG1;
        final int blocksG2;
        final int dataG2;
        final int[] alignPositions;

        VersionSpec(int version, int totalCodewords, int ecPerBlock, int blocksG1, int dataG1,
                    int blocksG2, int dataG2, int[] alignPositions) {
            this.version = version;
            this.totalCodewords = totalCodewords;
            this.ecPerBlock = ecPerBlock;
            this.blocksG1 = blocksG1;
            this.dataG1 = dataG1;
            this.blocksG2 = blocksG2;
            this.dataG2 = dataG2;
            this.alignPositions = alignPositions;
        }
    }

    private static final List<VersionSpec> VERSIONS = new ArrayList<>();

    static {
        VERSIONS.add(new VersionSpec(1, 26, 7, 1, 19, 0, 0, new int[]{}));
        VERSIONS.add(new VersionSpec(2, 44, 10, 1, 34, 0, 0, new int[]{6, 18}));
        VERSIONS.add(new VersionSpec(3, 70, 15, 1, 55, 0, 0, new int[]{6, 22}));
        VERSIONS.add(new VersionSpec(4, 100, 20, 1, 80, 0, 0, new int[]{6, 26}));
        VERSIONS.add(new VersionSpec(5, 134, 26, 1, 108, 0, 0, new int[]{6, 30}));
        VERSIONS.add(new VersionSpec(6, 172, 18, 2, 68, 0, 0, new int[]{6, 34}));
        VERSIONS.add(new VersionSpec(7, 196, 20, 2, 78, 0, 0, new int[]{6, 22, 38}));
        VERSIONS.add(new VersionSpec(8, 242, 24, 2, 97, 0, 0, new int[]{6, 24, 42}));
        VERSIONS.add(new VersionSpec(9, 292, 30, 2, 116, 0, 0, new int[]{6, 26, 46}));
        VERSIONS.add(new VersionSpec(10, 346, 18, 2, 68, 2, 69, new int[]{6, 28, 50}));
        VERSIONS.add(new VersionSpec(11, 404, 20, 4, 81, 0, 0, new int[]{6, 30, 54}));
        VERSIONS.add(new VersionSpec(12, 466, 24, 2, 92, 2, 93, new int[]{6, 32, 58}));
        VERSIONS.add(new VersionSpec(13, 532, 26, 4, 107, 0, 0, new int[]{6, 34, 62}));
        VERSIONS.add(new VersionSpec(14, 581, 30, 3, 115, 1, 116, new int[]{6, 26, 46, 66}));

        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP_TABLE[i] = x;
            LOG_TABLE[x] = i;
            x = x << 1;
            if ((x & 256) != 0) x = x ^ 285;
        }
        for (int i = 255; i < 512; i++) EXP_TABLE[i] = EXP_TABLE[i - 255];
    }

    private static int gfMul(int a, int b) {
        return (a != 0 && b != 0) ? EXP_TABLE[LOG_TABLE[a] + LOG_TABLE[b]] : 0;
    }

    private static int[] rsGenerator(int ecLen) {
        int[] poly = {1};
        for (int i = 0; i < ecLen; i++) {
            int[] next = new int[poly.length + 1];
            for (int j = 0; j < poly.length; j++) {
                next[j] = next[j] ^ poly[j];
                next[j + 1] = next[j + 1] ^ gfMul(poly[j], EXP_TABLE[i]);
            }
            poly = next;
        }
        return poly;
    }

    private static int[] rsRemainder(int[] data, int ecLen) {
        int[] gen = rsGenerator(ecLen);
        int[] rem = new int[ecLen];
        for (int b : data) {
            int factor = b ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            if (factor != 0) {
                for (int i = 0; i < ecLen; i++) {
                    rem[i] = rem[i] ^ gfMul(gen[i + 1], factor);
                }
            }
        }
        return rem;
    }

    private static int bchFormat(int data) {
        int r = data << 10;
        for (int i = 14; i >= 10; i--) {
            if (((r >> i) & 1) != 0) r = r ^ (0x537 << (i - 10));
        }
        return ((data << 10) | r) ^ 0x5412;
    }

    private static int bchVersion(int ver) {
        int r = ver << 12;
        for (int i = 17; i >= 12; i--) {
            if (((r >> i) & 1) != 0) r = r ^ (0x1F25 << (i - 12));
        }
        return (ver << 12) | r;
    }

    public static Bitmap decodeBase64Image(String base64) {
        try {
            String clean = base64.contains("base64,")
                    ? base64.substring(base64.indexOf("base64,") + 7) : base64;
            byte[] bytes = Base64.decode(clean, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Bitmap encodeToBitmap(String text) { return encodeToBitmap(text, 640); }

    public static Bitmap encodeToBitmap(String text, int targetSizePx) {
        try {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            VersionSpec spec = null;
            for (VersionSpec v : VERSIONS) {
                int cap = v.blocksG1 * v.dataG1 + v.blocksG2 * v.dataG2;
                int hdrBits = 4 + (v.version < 10 ? 8 : 16);
                int need = (int) Math.ceil((hdrBits + bytes.length * 8) / 8.0);
                if (need <= cap) { spec = v; break; }
            }
            if (spec == null) return null;

            int ver = spec.version;
            int size = ver * 4 + 17;
            int cap = spec.blocksG1 * spec.dataG1 + spec.blocksG2 * spec.dataG2;

            List<Integer> bits = new ArrayList<>(cap * 8);
            pushBits(bits, 4, 4); // Byte mode
            pushBits(bits, bytes.length, ver < 10 ? 8 : 16);
            for (byte b : bytes) pushBits(bits, b & 0xFF, 8);
            int term = 0;
            while (term < 4 && bits.size() < cap * 8) { bits.add(0); term++; }
            while (bits.size() % 8 != 0) bits.add(0);

            List<Integer> codewords = new ArrayList<>(cap);
            int bitIdx = 0;
            while (bitIdx < bits.size()) {
                int v = 0;
                for (int j = 0; j < 8; j++) v = (v << 1) | bits.get(bitIdx + j);
                codewords.add(v);
                bitIdx += 8;
            }
            int padIndex = 0;
            while (codewords.size() < cap) {
                codewords.add((padIndex & 1) == 1 ? 0x11 : 0xEC);
                padIndex++;
            }

            List<int[]> blocks = new ArrayList<>();
            List<int[]> ecs = new ArrayList<>();
            int offset = 0;
            for (int i = 0; i < spec.blocksG1; i++) {
                int[] slice = new int[spec.dataG1];
                for (int j = 0; j < spec.dataG1; j++) slice[j] = codewords.get(offset + j);
                offset += spec.dataG1;
                blocks.add(slice);
                ecs.add(rsRemainder(slice, spec.ecPerBlock));
            }
            for (int i = 0; i < spec.blocksG2; i++) {
                int[] slice = new int[spec.dataG2];
                for (int j = 0; j < spec.dataG2; j++) slice[j] = codewords.get(offset + j);
                offset += spec.dataG2;
                blocks.add(slice);
                ecs.add(rsRemainder(slice, spec.ecPerBlock));
            }

            List<Integer> finalData = new ArrayList<>(spec.totalCodewords);
            int maxData = Math.max(spec.dataG1, spec.dataG2);
            for (int i = 0; i < maxData; i++) {
                for (int[] b : blocks) if (i < b.length) finalData.add(b[i]);
            }
            for (int i = 0; i < spec.ecPerBlock; i++) {
                for (int[] e : ecs) finalData.add(e[i]);
            }

            int[][] mat = new int[size][size];
            boolean[][] reserved = new boolean[size][size];

            placeFinder(mat, reserved, size, 0, 0);
            placeFinder(mat, reserved, size, 0, size - 7);
            placeFinder(mat, reserved, size, size - 7, 0);

            for (int r : spec.alignPositions) {
                for (int c : spec.alignPositions) {
                    if (reserved[r][c]) continue;
                    for (int dr = -2; dr <= 2; dr++) {
                        for (int dc = -2; dc <= 2; dc++) {
                            setModule(mat, reserved, size, r + dr, c + dc,
                                    Math.max(Math.abs(dr), Math.abs(dc)) != 1);
                        }
                    }
                }
            }

            for (int i = 8; i < size - 8; i++) {
                setModule(mat, reserved, size, 6, i, (i & 1) == 0);
                setModule(mat, reserved, size, i, 6, (i & 1) == 0);
            }
            for (int i = 0; i < 9; i++) {
                if (!reserved[8][i]) setModule(mat, reserved, size, 8, i, false);
                if (!reserved[i][8]) setModule(mat, reserved, size, i, 8, false);
            }
            for (int i = 0; i < 8; i++) {
                setModule(mat, reserved, size, 8, size - 1 - i, false);
                setModule(mat, reserved, size, size - 1 - i, 8, false);
            }
            setModule(mat, reserved, size, size - 8, 8, true);

            if (ver >= 7) {
                int vb = bchVersion(ver);
                for (int i = 0; i < 18; i++) {
                    boolean bit = ((vb >> i) & 1) == 1;
                    int r = i / 3;
                    int c = size - 11 + (i % 3);
                    setModule(mat, reserved, size, r, c, bit);
                    setModule(mat, reserved, size, c, r, bit);
                }
            }

            int bi = 0;
            boolean upward = true;
            int col = size - 1;
            while (col >= 1) {
                if (col == 6) col--;
                for (int step = 0; step < size; step++) {
                    int r = upward ? size - 1 - step : step;
                    for (int d = 0; d <= 1; d++) {
                        int c = col - d;
                        if (reserved[r][c]) continue;
                        int bit = bi < finalData.size() * 8
                                ? (finalData.get(bi >> 3) >> (7 - (bi & 7))) & 1 : 0;
                        bi++;
                        mat[r][c] = bit ^ (((r + c) & 1) == 0 ? 1 : 0); // Mask 0
                    }
                }
                upward = !upward;
                col -= 2;
            }

            int fmt = bchFormat((1 << 3) | 0); // ECC-L + Mask 0
            for (int i = 0; i <= 5; i++) {
                mat[8][i] = fbit(fmt, 14 - i);
                mat[size - 1 - i][8] = fbit(fmt, 14 - i);
            }
            mat[8][7] = fbit(fmt, 8);
            mat[8][8] = fbit(fmt, 7);
            mat[7][8] = fbit(fmt, 6);
            for (int i = 0; i < 6; i++) mat[5 - i][8] = fbit(fmt, 5 - i);
            for (int i = 0; i < 7; i++) mat[8][size - 1 - i] = fbit(fmt, i);
            mat[8][size - 8] = fbit(fmt, 7);
            mat[size - 7][8] = fbit(fmt, 8);

            int quiet = 4;
            int totalModules = size + quiet * 2;
            int scale = Math.max(1, targetSizePx / totalModules);
            int outPx = totalModules * scale;
            int[] pixels = new int[outPx * outPx];
            java.util.Arrays.fill(pixels, Color.WHITE);

            for (int r = 0; r < size; r++) {
                for (int c = 0; c < size; c++) {
                    if (mat[r][c] == 1) {
                        int y0 = (r + quiet) * scale;
                        int x0 = (c + quiet) * scale;
                        for (int dy = 0; dy < scale; dy++) {
                            int rowStart = (y0 + dy) * outPx + x0;
                            for (int dx = 0; dx < scale; dx++) pixels[rowStart + dx] = Color.BLACK;
                        }
                    }
                }
            }
            return Bitmap.createBitmap(pixels, outPx, outPx, Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void pushBits(List<Integer> bits, int value, int len) {
        for (int i = len - 1; i >= 0; i--) bits.add((value >> i) & 1);
    }

    private static void setModule(int[][] mat, boolean[][] reserved, int size, int r, int c, boolean on) {
        if (r >= 0 && r < size && c >= 0 && c < size) {
            mat[r][c] = on ? 1 : 0;
            reserved[r][c] = true;
        }
    }

    private static void placeFinder(int[][] mat, boolean[][] reserved, int size, int r0, int c0) {
        for (int dr = -1; dr <= 7; dr++) {
            for (int dc = -1; dc <= 7; dc++) {
                boolean inBox = dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6;
                boolean on = inBox && (dr == 0 || dr == 6 || dc == 0 || dc == 6
                        || (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4));
                setModule(mat, reserved, size, r0 + dr, c0 + dc, on);
            }
        }
    }

    private static int fbit(int fmt, int i) { return (fmt >> i) & 1; }
}

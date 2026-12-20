package in.picswipe.studio;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** Limited read-only BIFF8 preview. Bounds-check the sector chains and ignore macros. */
final class Legacy {
    static int u(ByteBuffer b, int p) {
        return b.getShort(p) & 65535;
    }

    static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    static void valid(boolean ok) throws IOException {
        if (!ok) throw new IOException("Unsupported workbook");
    }

    static String number(double v) {
        return (long) v == v ? Long.toString((long) v) : Double.toString(v);
    }

    static double rk(int r) {
        double x =
                (r & 2) != 0 ? (double) (r >> 2) : Double.longBitsToDouble(((long) (r & ~3)) << 32);
        return (r & 1) != 0 ? x / 100 : x;
    }

    static ByteBuffer book(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            byte[] header = new byte[512];
            f.readFully(header);
            ByteBuffer h = le(header);
            valid(h.getInt(0) == 0xe011cfd0);
            int sector = 1 << u(h, 30), n = h.getInt(44);
            valid((sector == 512 || sector == 4096) && n > 0 && n <= 109);
            int[] fat = new int[n * sector / 4];
            byte[] data = new byte[sector];
            for (int i = 0; i < n; i++) {
                int pos = h.getInt(76 + 4 * i);
                valid(pos >= 0);
                f.seek((pos + 1L) * sector);
                f.readFully(data);
                le(data).asIntBuffer().get(fat, i * sector / 4, sector / 4);
            }
            int block = h.getInt(48);
            Set<Integer> seen = new HashSet<>();
            while (block >= 0 && seen.size() < 200) {
                valid(block < fat.length && seen.add(block));
                f.seek((block + 1L) * sector);
                f.readFully(data);
                ByteBuffer d = le(data);
                for (int p = 0; p < sector; p += 128) {
                    int len = u(d, p + 64) - 2;
                    if (len < 2 || len > 62) continue;
                    String name = new String(data, p, len, StandardCharsets.UTF_16LE);
                    if (!"Workbook".equals(name) && !"Book".equals(name)) continue;
                    int start = d.getInt(p + 116), length = d.getInt(p + 120);
                    valid(length >= 4096);
                    byte[] bytes = new byte[Math.min(length, Office.MAX)];
                    for (int j = 0; j < bytes.length; j += sector) {
                        valid(start >= 0 && start < fat.length && seen.add(start));
                        f.seek((start + 1L) * sector);
                        f.readFully(bytes, j, Math.min(sector, bytes.length - j));
                        start = fat[start];
                    }
                    return le(bytes);
                }
                block = fat[block];
            }
            throw new IOException();
        }
    }

    static Office.Page read(File file, int index) throws Exception {
        ByteBuffer b = book(file);
        Office.Page out = new Office.Page();
        out.table = true;
        ArrayList<Integer> offsets = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>(), strings = new ArrayList<>();
        for (int i = 0; i + 4 <= b.limit(); ) {
            int id = u(b, i), p = i + 4, last = p + u(b, i + 2);
            if (last > b.limit()) break;
            if (id == 47) throw new IOException();
            if (id == 0x85 && offsets.size() < 256) {
                offsets.add(b.getInt(p));
                int n = b.get(p + 6) & 255;
                boolean utf = (b.get(p + 7) & 1) != 0;
                names.add(
                        new String(
                                b.array(),
                                p + 8,
                                n * (utf ? 2 : 1),
                                utf ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1));
            }
            if (id == 0xfc) {
                for (int k = p + 8; k + 3 <= last; ) {
                    int n = u(b, k), flag = b.get(k + 2) & 255;
                    k += 3;
                    int extra = 0;
                    if ((flag & 8) != 0) {
                        extra = 4 * u(b, k);
                        k += 2;
                    }
                    if ((flag & 4) != 0) {
                        extra = Math.addExact(extra, b.getInt(k));
                        k += 4;
                    }
                    boolean utf = (flag & 1) != 0;
                    n *= utf ? 2 : 1;
                    if (k + n > last || extra < 0 || extra > last) break;
                    strings.add(
                            new String(
                                    b.array(),
                                    k,
                                    n,
                                    utf ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1));
                    k += n + extra;
                }
            }
            if (id == 10) break;
            i = last;
        }
        out.count = offsets.size();
        out.name = names.get(index);
        Map<Integer, String[]> rows = new TreeMap<>();
        for (int i = offsets.get(index); i >= 0 && i + 4 <= b.limit(); ) {
            int id = u(b, i), p = i + 4, last = p + u(b, i + 2);
            if (last > b.limit() || id == 10) break;
            if (id == 0xfd || id == 0x203 || id == 0x27e || id == 0xbd || id == 6 || id == 0x205) {
                int r = u(b, p), c = u(b, p + 2);
                if (r < 40 && c < 12) {
                    String[] row = rows.get(r);
                    if (row == null) {
                        row = new String[12];
                        Arrays.fill(row, "");
                        rows.put(r, row);
                    }
                    if (id == 0xfd) {
                        int at = b.getInt(p + 6);
                        row[c] = at >= 0 && at < strings.size() ? strings.get(at) : "…";
                    } else if (id == 0xbd) {
                        for (int a = p + 4; a + 6 <= last - 2 && c < 12; a += 6)
                            row[c++] = number(rk(b.getInt(a + 2)));
                    } else if (id == 0x27e) row[c] = number(rk(b.getInt(p + 6)));
                    else if (id == 0x205) row[c] = b.get(p + 6) == 0 ? "FALSE" : "TRUE";
                    else row[c] = number(b.getDouble(p + 6));
                }
            }
            i = last;
        }
        out.rows.addAll(rows.values());
        return out;
    }
}

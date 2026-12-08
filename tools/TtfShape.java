import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Минимальный парсер TrueType: контур глифа как Path2D в единицах em (ось Y вверх)
 * и ширина продвижения из hmtx.
 *
 * Нужен потому, что в песочнице нет libfontconfig: java.awt.Font падает с
 * «Fontconfig head is null», а тянуть FreeType ради одной картинки не хочется.
 * Понимает составные глифы (й, ё, É) и вариативные шрифты в их базовом начертании.
 */
public final class TtfShape {

    private final byte[] b;
    private final int head, hhea, hmtx, maxp, cmap, loca, glyf;
    private final int unitsPerEm, indexToLocFormat, numberOfHMetrics;

    public TtfShape(File f) throws IOException {
        b = Files.readAllBytes(f.toPath());
        int numTables = u16(4);
        Map<String, Integer> t = new HashMap<>();
        for (int i = 0; i < numTables; i++) {
            int p = 12 + i * 16;
            t.put(new String(b, p, 4, "ISO-8859-1"), (int) u32(p + 8));
        }
        Integer h = t.get("head"), m = t.get("maxp"), c = t.get("cmap"), l = t.get("loca"),
                g = t.get("glyf"), hh = t.get("hhea"), hm = t.get("hmtx");
        if (h == null || m == null || c == null || l == null || g == null || hh == null || hm == null)
            throw new IOException("не TrueType (нет head/maxp/cmap/loca/glyf/hhea/hmtx): " + f);
        head = h;
        maxp = m;
        cmap = c;
        loca = l;
        glyf = g;
        hhea = hh;
        hmtx = hm;
        unitsPerEm = u16(head + 18);
        indexToLocFormat = i16(head + 50);
        numberOfHMetrics = u16(hhea + 34);
    }

    public int unitsPerEm() { return unitsPerEm; }

    /** Ширина продвижения глифа в единицах em. */
    public int advance(int gid) {
        if (numberOfHMetrics <= 0) return unitsPerEm / 2;
        int g = Math.min(gid, numberOfHMetrics - 1);
        return u16(hmtx + g * 4);
    }

    /** Индекс глифа по коду символа (подтаблицы cmap формата 4). */
    public int glyphIndex(int cp) {
        int n = u16(cmap + 2);
        for (int i = 0; i < n; i++) {
            int rec = cmap + 4 + i * 8;
            int pid = u16(rec), eid = u16(rec + 2);
            int off = cmap + (int) u32(rec + 4);
            if (u16(off) != 4) continue;
            if (!((pid == 3 && (eid == 1 || eid == 10)) || pid == 0)) continue;
            int seg = u16(off + 6) / 2;
            int endP = off + 14;
            int startP = endP + seg * 2 + 2;
            int deltaP = startP + seg * 2;
            int rangeP = deltaP + seg * 2;
            for (int s = 0; s < seg; s++) {
                int end = u16(endP + s * 2), start = u16(startP + s * 2);
                if (cp < start || cp > end) continue;
                int delta = i16(deltaP + s * 2), ro = u16(rangeP + s * 2);
                if (ro == 0) return (cp + delta) & 0xFFFF;
                int addr = rangeP + s * 2 + ro + (cp - start) * 2;
                int g = u16(addr);
                return g == 0 ? 0 : (g + delta) & 0xFFFF;
            }
        }
        return 0;
    }

    private int locaAt(int g) {
        return indexToLocFormat == 0 ? u16(loca + g * 2) * 2 : (int) u32(loca + g * 4);
    }

    public Path2D glyphPath(int gid) throws IOException {
        Path2D.Double out = new Path2D.Double(Path2D.WIND_NON_ZERO);
        appendGlyph(out, gid, 0);
        return out;
    }

    public Path2D glyphPath(char ch) throws IOException {
        return glyphPath(glyphIndex(ch));
    }

    private void appendGlyph(Path2D.Double out, int gid, int depth) throws IOException {
        if (depth > 8) throw new IOException("слишком глубокая вложенность глифов");
        int from = locaAt(gid), to = locaAt(gid + 1);
        if (to <= from) return; // пустой глиф: пробел, табуляция — данных нет вовсе
        int p = glyf + from;
        int nc = i16(p);
        if (nc < 0) { // составной глиф
            int q = p + 10;
            while (true) {
                int flags = u16(q); q += 2;
                int comp = u16(q); q += 2;
                double dx, dy;
                if ((flags & 1) != 0) { dx = i16(q); dy = i16(q + 2); q += 4; }
                else { dx = b[q]; dy = b[q + 1]; q += 2; }
                double a = 1, bb = 0, c = 0, d = 1;
                if ((flags & 8) != 0) { a = d = f2dot14(q); q += 2; }
                else if ((flags & 0x40) != 0) { a = f2dot14(q); d = f2dot14(q + 2); q += 4; }
                else if ((flags & 0x80) != 0) {
                    a = f2dot14(q); bb = f2dot14(q + 2); c = f2dot14(q + 4); d = f2dot14(q + 6); q += 8;
                }
                Path2D.Double part = new Path2D.Double(Path2D.WIND_NON_ZERO);
                appendGlyph(part, comp, depth + 1);
                out.append(part.getPathIterator(new AffineTransform(a, bb, c, d, dx, dy)), false);
                if ((flags & 0x20) == 0) break; // MORE_COMPONENTS
            }
            return;
        }
        if (nc == 0) return; // пробел и пустые глифы

        int q = p + 10;
        int[] ends = new int[nc];
        for (int i = 0; i < nc; i++) { ends[i] = u16(q); q += 2; }
        int insLen = u16(q); q += 2 + insLen;
        int total = ends[nc - 1] + 1;

        int[] flags = new int[total];
        int i = 0;
        while (i < total) {
            int f = b[q++] & 0xFF;
            flags[i++] = f;
            if ((f & 8) != 0) {
                int rep = b[q++] & 0xFF;
                for (int r = 0; r < rep && i < total; r++) flags[i++] = f;
            }
        }
        int[] xs = new int[total], ys = new int[total];
        int v = 0;
        for (i = 0; i < total; i++) {
            int f = flags[i];
            if ((f & 2) != 0) {
                int d = b[q++] & 0xFF;
                v += ((f & 16) != 0) ? d : -d;
            } else if ((f & 16) == 0) {
                v += i16(q); q += 2;
            }
            xs[i] = v;
        }
        v = 0;
        for (i = 0; i < total; i++) {
            int f = flags[i];
            if ((f & 4) != 0) {
                int d = b[q++] & 0xFF;
                v += ((f & 32) != 0) ? d : -d;
            } else if ((f & 32) == 0) {
                v += i16(q); q += 2;
            }
            ys[i] = v;
        }

        int start = 0;
        for (int c = 0; c < nc; c++) {
            int endIdx = ends[c];
            int cnt = endIdx - start + 1;
            int i0 = -1;
            for (int k = 0; k < cnt; k++) if ((flags[start + k] & 1) != 0) { i0 = k; break; }
            if (i0 < 0) { // весь контур из off-curve — берём средние точки
                double mx = (xs[start] + xs[start + 1]) / 2.0, my = (ys[start] + ys[start + 1]) / 2.0;
                out.moveTo(mx, my);
                for (int k = 0; k < cnt; k++) {
                    int a = start + k, b2 = start + ((k + 1) % cnt);
                    out.quadTo(xs[a], ys[a], (xs[a] + xs[b2]) / 2.0, (ys[a] + ys[b2]) / 2.0);
                }
                out.closePath();
                start = endIdx + 1;
                continue;
            }
            out.moveTo(xs[start + i0], ys[start + i0]);
            int k = 1;
            while (k <= cnt) {
                int idx = start + ((i0 + k) % cnt);
                if ((flags[idx] & 1) != 0) {
                    out.lineTo(xs[idx], ys[idx]);
                    k++;
                } else {
                    int nidx = start + ((i0 + k + 1) % cnt);
                    if ((flags[nidx] & 1) != 0) {
                        out.quadTo(xs[idx], ys[idx], xs[nidx], ys[nidx]);
                        k += 2;
                    } else {
                        out.quadTo(xs[idx], ys[idx],
                                (xs[idx] + xs[nidx]) / 2.0, (ys[idx] + ys[nidx]) / 2.0);
                        k++;
                    }
                }
            }
            out.closePath();
            start = endIdx + 1;
        }
    }

    private double f2dot14(int o) { return i16(o) / 16384.0; }

    private int u16(int o) { return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF); }

    private int i16(int o) { int x = u16(o); return x >= 0x8000 ? x - 0x10000 : x; }

    private long u32(int o) { return ((long) u16(o) << 16) | u16(o + 2); }
}

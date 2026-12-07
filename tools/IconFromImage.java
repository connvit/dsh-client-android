import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Собирает иконки приложения из исходной картинки (JPEG, знак на светлом фоне).
 *
 *   javac -encoding UTF-8 -d build/tools tools/IconFromImage.java
 *   java -cp build/tools IconFromImage iconsrc/source/dsh-icon.jpg build/icons3
 *
 * Что делает:
 *   1) фон → прозрачность: alpha = (Lфон − L) / (Lфон − Lзнака);
 *   2) знак перекрашивается в один ровный цвет (как в оригинале) — кромки чистые;
 *   3) масштаб подбирается так, чтобы знак влез в безопасный круг адаптивной иконки;
 *   4) раскладывает PNG по mipmap-* и рисует preview.png для проверки.
 */
public class IconFromImage {

    // фон и цвет знака из оригинала
    static final double L_BG = 243.5;   // яркость фона
    static final double L_INK = 53.0;   // яркость знака
    static final Color INK = new Color(0x35353D);
    static final Color PLATE = new Color(0xF3F3F5);   // цвет подложки = фон оригинала

    static final int[] LEGACY = {48, 72, 96, 144, 192};
    static final String[] LEGACY_DIR = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
    // адаптивная иконка: холст 108dp, безопасный круг 72dp, содержимое ≤ 66dp
    static final int[] FG = {108, 162, 216, 324, 432};

    static BufferedImage src;
    static float[] alpha;         // 0..1, размер src
    static int bx0, by0, bx1, by1; // рамка знака
    static double cx, cy;         // центр знака
    static double maxR;           // максимальный радиус знака от центра
    static double kAdaptive, kLegacy; // доли холста/плитки под знак (для preview)

    public static void main(String[] args) throws Exception {
        src = ImageIO.read(new File(args[0]));
        String out = args[1];
        new File(out).mkdirs();

        buildMask();
        System.out.printf("bbox=%d,%d..%d,%d  (%dx%d)%n", bx0, by0, bx1, by1,
                bx1 - bx0 + 1, by1 - by0 + 1);
        System.out.printf("центр знака = %.1f,%.1f  maxR=%.1f (%.3f ширины рамки)%n",
                cx, cy, maxR, maxR / (bx1 - bx0 + 1));

        double bboxW = bx1 - bx0 + 1;
        // ── доля холста под знак: вписываем в круг радиусом 35/108 (видимый круг 72dp)
        // безопасный круг: 66dp содержимого внутри 108dp холста (видимые 72dp)
        double safeR = 32.0 / 108.0;
        kAdaptive = Math.min(safeR * 108.0 / maxR * bboxW / 108.0, 0.72);
        // ── обычная иконка: 78% ширины плитки, но не шире 94% по радиусу
        kLegacy = Math.min(0.76, 0.94 / (maxR / bboxW));

        System.out.printf("kAdaptive=%.4f (знак %.1f%% холста, %.1f%% видимого круга)  kLegacy=%.4f (%.1f%% плитки)%n",
                kAdaptive, 100 * kAdaptive, 100 * kAdaptive * 108 / 72, kLegacy, 100 * kLegacy);

        for (int i = 0; i < LEGACY.length; i++) {
            int s = LEGACY[i];
            // обычная иконка: скруглённая плитка + знак
            BufferedImage leg = plate(s, s * 0.22);
            drawMark(leg, s * kLegacy);
            write(leg, out + "/legacy/ic_launcher_" + LEGACY_DIR[i] + ".png");

            // круглая версия для лаунчеров, которым нужен android:roundIcon
            BufferedImage rnd = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
            Graphics2D gr = gfx(rnd);
            gr.setColor(PLATE);
            gr.fillOval(0, 0, s, s);
            gr.dispose();
            drawMark(rnd, s * kLegacy);
            write(rnd, out + "/legacy/ic_launcher_round_" + LEGACY_DIR[i] + ".png");

            // передний слой адаптивной: прозрачный холст 108dp
            int f = FG[i];
            BufferedImage fg = new BufferedImage(f, f, BufferedImage.TYPE_INT_ARGB);
            drawMark(fg, f * kAdaptive);
            write(fg, out + "/adaptive/ic_fg_" + LEGACY_DIR[i] + ".png");

            // monochrome: тот же силуэт, белым (система сама красит)
            BufferedImage mono = new BufferedImage(f, f, BufferedImage.TYPE_INT_ARGB);
            drawMark(mono, f * kAdaptive, Color.WHITE);
            write(mono, out + "/adaptive/ic_mono_" + LEGACY_DIR[i] + ".png");

            // подложка адаптивной: ровный цвет, на всякий случай PNG-слоем
            BufferedImage bg = new BufferedImage(f, f, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = gfx(bg);
            g.setColor(PLATE);
            g.fillRect(0, 0, f, f);
            g.dispose();
            write(bg, out + "/adaptive/ic_bg_" + LEGACY_DIR[i] + ".png");
        }

        // крупные версии для магазина и документации
        BufferedImage big = plate(512, 512 * 0.22);
        drawMark(big, 512 * kLegacy);
        write(big, out + "/ic_launcher_512.png");
        BufferedImage bigFg = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        drawMark(bigFg, 512 * kAdaptive);
        write(bigFg, out + "/ic_fg_512.png");

        preview(out + "/preview.png");
        System.out.println("готово: " + out);
    }

    // ─────────── маска ───────────

    static void buildMask() {
        int w = src.getWidth(), h = src.getHeight();
        alpha = new float[w * h];
        bx0 = w; by0 = h; bx1 = -1; by1 = -1;
        double span = L_BG - L_INK;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int p = src.getRGB(x, y);
                double lum = 0.299 * ((p >> 16) & 255) + 0.587 * ((p >> 8) & 255) + 0.114 * (p & 255);
                double a = (L_BG - lum) / span;
                a = Math.max(0, Math.min(1, a));
                // шум JPEG у самого фона гасим, чтобы не было серой вуали
                if (a < 0.06) a = 0;
                alpha[y * w + x] = (float) a;
                if (a > 0.5) {
                    if (x < bx0) bx0 = x;
                    if (y < by0) by0 = y;
                    if (x > bx1) bx1 = x;
                    if (y > by1) by1 = y;
                }
            }
        cx = (bx0 + bx1) / 2.0;
        cy = (by0 + by1) / 2.0;
        maxR = 0;
        for (int y = by0; y <= by1; y++)
            for (int x = bx0; x <= bx1; x++)
                if (alpha[y * w + x] > 0.5) {
                    double d = Math.hypot(x - cx, y - cy);
                    if (d > maxR) maxR = d;
                }
    }

    static BufferedImage maskImage() {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage m = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int a = Math.round(alpha[i] * 255);
            px[i] = (a << 24) | (INK.getRGB() & 0xFFFFFF);
        }
        m.setRGB(0, 0, w, h, px, 0, w);
        return m;
    }

    /** Рисует знак шириной markW по центру холста. */
    static void drawMark(BufferedImage dst, double markW) {
        drawMark(dst, markW, INK);
    }

    static void drawMark(BufferedImage dst, double markW, Color color) {
        double bboxW = bx1 - bx0 + 1;
        // единый масштаб по обеим осям: исходник квадратный, уменьшаем целиком
        double k = markW / bboxW;
        int side = (int) Math.round(src.getWidth() * k);
        BufferedImage scaled = scale(maskImage(), side, side);
        if (!INK.equals(color)) recolor(scaled, color);

        Graphics2D g = gfx(dst);
        g.drawImage(scaled,
                (int) Math.round(dst.getWidth() / 2.0 - cx * k),
                (int) Math.round(dst.getHeight() / 2.0 - cy * k), null);
        g.dispose();
    }

    static BufferedImage scale(BufferedImage img, int w, int h) {
        Image tmp = img.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = gfx(out);
        g.drawImage(tmp, 0, 0, null);
        g.dispose();
        return out;
    }

    static void recolor(BufferedImage img, Color c) {
        int rgb = c.getRGB() & 0xFFFFFF;
        for (int y = 0; y < img.getHeight(); y++)
            for (int x = 0; x < img.getWidth(); x++) {
                int p = img.getRGB(x, y);
                img.setRGB(x, y, (p & 0xFF000000) | rgb);
            }
    }

    static BufferedImage plate(int w, double radius) {
        BufferedImage img = new BufferedImage(w, w, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = gfx(img);
        g.setColor(PLATE);
        g.fill(new RoundRectangle2D.Double(0, 0, w, w, radius * 2, radius * 2));
        g.dispose();
        return img;
    }

    static Graphics2D gfx(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        return g;
    }

    static void write(BufferedImage img, String path) throws Exception {
        File f = new File(path);
        f.getParentFile().mkdirs();
        ImageIO.write(img, "png", f);
    }

    // ─────────── контрольный лист ───────────

    /** Семисегментная цифра — в песочнице нет шрифтов, подписи рисуем линиями. */
    static void digit(Graphics2D g, int d, int x, int y, int h) {
        // сегменты: a верх, b право-верх, c право-низ, d низ, e лево-низ, f лево-верх, g середина
        boolean[][] on = {
            {true, true, true, true, true, true, false},   // 0
            {false, true, true, false, false, false, false}, // 1
            {true, true, false, true, true, false, true},  // 2
            {true, true, true, true, false, false, true},  // 3
            {false, true, true, false, false, true, true}, // 4
            {true, false, true, true, false, true, true},  // 5
            {true, false, true, true, true, true, true},   // 6
            {true, true, true, false, false, false, false}, // 7
            {true, true, true, true, true, true, true},    // 8
            {true, true, true, true, false, true, true},   // 9
        };
        int w = h / 2, t = Math.max(1, h / 9);
        boolean[] s = on[d];
        BasicStroke st = new BasicStroke(t, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER);
        if (s[0]) g.fillRect(x + t, y, w - 2 * t, t);
        if (s[1]) g.fillRect(x + w - t, y + t, t, h / 2 - t);
        if (s[2]) g.fillRect(x + w - t, y + h / 2, t, h / 2 - t);
        if (s[3]) g.fillRect(x + t, y + h - t, w - 2 * t, t);
        if (s[4]) g.fillRect(x, y + h / 2, t, h / 2 - t);
        if (s[5]) g.fillRect(x, y + t, t, h / 2 - t);
        if (s[6]) g.fillRect(x + t, y + h / 2 - t / 2, w - 2 * t, t);
        if (st.getLineWidth() < 0) g.setStroke(st);
    }

    static void number(Graphics2D g, String s, int x, int y, int h) {
        for (int i = 0; i < s.length(); i++) digit(g, s.charAt(i) - '0', x + i * (h / 2 + h / 6), y, h);
    }

    static int numberWidth(String s, int h) {
        return s.length() * (h / 2 + h / 6) - h / 6;
    }

    static void preview(String path) throws Exception {
        int W = 1180, H = 700;
        BufferedImage p = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = gfx(p);
        g.setColor(new Color(0xE7E9EE));
        g.fillRect(0, 0, W, H);

        double kL = kLegacy, kA = kAdaptive;

        // строка 1: обычные иконки разного размера, выровнены по низу
        int baseY = 250, x = 40;
        g.setColor(new Color(0x111827));
        for (int s : LEGACY) {
            BufferedImage leg = plate(s, s * 0.22);
            drawMark(leg, s * kL);
            g.drawImage(leg, x, baseY - s, null);
            g.setColor(new Color(0x6B7280));
            number(g, String.valueOf(s), x, baseY + 10, 14);
            g.setColor(new Color(0x111827));
            x += s + 46;
        }

        // строка 2: адаптивная — круг и squircle, затем тот же знак в 48dp
        int big = 192, y2 = 320;
        BufferedImage fg = new BufferedImage(big, big, BufferedImage.TYPE_INT_ARGB);
        drawMark(fg, big * kA);

        BufferedImage circ = new BufferedImage(big, big, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gc = gfx(circ);
        gc.setColor(PLATE);
        gc.fillOval(0, 0, big, big);
        gc.drawImage(fg, 0, 0, null);
        gc.dispose();
        g.drawImage(circ, 40, y2, null);

        BufferedImage sq = new BufferedImage(big, big, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gs = gfx(sq);
        gs.setColor(PLATE);
        gs.fill(new RoundRectangle2D.Double(0, 0, big, big, big * 0.42, big * 0.42));
        gs.drawImage(fg, 0, 0, null);
        gs.dispose();
        g.drawImage(sq, 40 + big + 34, y2, null);

        BufferedImage small = new BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gm = gfx(small);
        gm.setColor(PLATE);
        gm.fillOval(0, 0, 48, 48);
        gm.drawImage(scale(fg, 48, 48), 0, 0, null);
        gm.dispose();
        g.drawImage(small, 40 + 2 * (big + 34), y2 + (big - 48) / 2, null);
        g.setColor(new Color(0x6B7280));
        number(g, "48", 40 + 2 * (big + 34), y2 + big + 12, 14);

        // строка 3: на тёмных обоях
        g.setColor(new Color(0x14171C));
        g.fillRoundRect(30, 540, 640, 120, 22, 22);
        int dx = 50;
        for (int s : new int[]{48, 72, 96}) {
            BufferedImage leg = plate(s, s * 0.22);
            drawMark(leg, s * kL);
            g.drawImage(leg, dx, 540 + (120 - s) / 2, null);
            dx += s + 26;
        }
        BufferedImage dark = new BufferedImage(96, 96, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gd = gfx(dark);
        gd.setColor(PLATE);
        gd.fillOval(0, 0, 96, 96);
        gd.drawImage(scale(fg, 96, 96), 0, 0, null);
        gd.dispose();
        g.drawImage(dark, dx, 540 + 12, null);

        g.dispose();
        write(p, path);
    }
}

/**
 * Карточка проекта для README и соцпревью GitHub (1280×640).
 *
 * Это оформление, а не снимок с устройства: значок берётся из
 * iconsrc/generated/ic_launcher_512.png, текст набирается контурами шрифтов из
 * assets/fonts через TtfShape (в песочнице нет fontconfig, java.awt.Font падает).
 *
 *   javac -d /tmp/b tools/TtfShape.java tools/Banner.java
 *   java -Djava.awt.headless=true -cp /tmp/b Banner \
 *        iconsrc/generated/ic_launcher_512.png docs/banner.png
 */
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Banner {
    static final int W = 1280;
    static final int H = 640;

    static final Color bgTop = new Color(0x1B1E24);
    static final Color bgBottom = new Color(0x0D0F12);
    static final Color ink = new Color(0xF4F5F7);
    static final Color muted = new Color(0xA7ADB7);
    static final Color faint = new Color(0x828994);
    static final Color dim = new Color(0x5E6570);
    static final Color rule = new Color(0x2C3138);

    static final String BOLD = "assets/fonts/Poppins-Bold.ttf";
    static final String TEXT = "assets/fonts/Rubik[wght].ttf";

    public static void main(String[] args) throws Exception {
        String iconPath = args.length > 0 ? args[0] : "iconsrc/generated/ic_launcher_512.png";
        String outPath = args.length > 1 ? args[1] : "docs/banner.png";

        TtfShape bold = new TtfShape(new File(BOLD));
        TtfShape text = new TtfShape(new File(TEXT));

        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // фон: вертикальный градиент + мягкое свечение за значком
        g.setPaint(new GradientPaint(0, 0, bgTop, 0, H, bgBottom));
        g.fillRect(0, 0, W, H);
        g.setPaint(new RadialGradientPaint(new Point2D.Double(232, 320), 520f,
                new float[]{0f, 0.55f, 1f},
                new Color[]{new Color(0x39, 0x3F, 0x48, 150), new Color(0x2A, 0x2F, 0x36, 60),
                        new Color(0x1B, 0x1E, 0x24, 0)}));
        g.fillRect(0, 0, W, H);

        // значок с тенью
        BufferedImage icon = ImageIO.read(new File(iconPath));
        int size = 224;
        int ix = 118, iy = (H - size) / 2;
        for (int i = 16; i >= 1; i--) {
            g.setColor(new Color(0, 0, 0, Math.round(255 * 0.10f * (16 - i + 1) / 16f)));
            g.fill(new RoundRectangle2D.Double(ix - i * 0.8, iy - i * 0.6 + 16, size + i * 1.6, size + i * 1.2, 58, 58));
        }
        g.drawImage(icon, ix, iy, size, size, null);

        // текст
        int tx = 400;
        draw(g, bold, "DSH Client", tx, 296, 94, 0.0, ink, 0.0);
        draw(g, text, "DeepSeek Harness на Android", tx, 358, 37, 0.0, muted, 0.030);

        g.setColor(rule);
        g.fill(new RoundRectangle2D.Double(tx, 396, 92, 3, 3, 3));

        draw(g, text, "Полноэкранный WebView вокруг своего сервера", tx, 458, 25, 0.0, muted, 0.028);
        draw(g, text, "Вход по паролю или токену · PIN и биометрия", tx, 500, 25, 0.0, faint, 0.028);
        draw(g, text, "Скачивание файлов из чата · без Gradle", tx, 542, 25, 0.0, faint, 0.028);

        // подпись справа снизу
        String tag = "github.com/connvit/dsh-client-android";
        double tw = measure(text, tag, 21, 0.0);
        draw(g, text, tag, W - 64 - tw, H - 46, 21, 0.0, dim, 0.028);

        g.dispose();
        File out = new File(outPath);
        if (out.getParentFile() != null) out.getParentFile().mkdirs();
        ImageIO.write(img, "png", out);
        System.out.println("написано: " + out + " " + img.getWidth() + "×" + img.getHeight());
    }

    /**
     * Рисует строку контурами глифов.
     *
     * @param weightEm толщина обводки в долях em — так базовое начертание
     *                 вариативного Rubik выглядит полужирным; 0 = без обводки
     * @return ширина строки в пикселях
     */
    static double draw(Graphics2D g, TtfShape f, String s, double x, double baseline,
                       double px, double trackingEm, Color color, double weightEm) throws Exception {
        double scale = px / f.unitsPerEm();
        double cursor = x;
        for (int i = 0; i < s.length(); i++) {
            int cp = s.charAt(i);
            int gid = f.glyphIndex(cp);
            Path2D path = f.glyphPath(gid);
            Path2D placed = new Path2D.Double();
            placed.append(path.getPathIterator(
                    new AffineTransform(scale, 0, 0, -scale, cursor, baseline)), false);
            g.setColor(color);
            g.fill(placed);
            if (weightEm > 0) {
                g.setStroke(new BasicStroke((float) (weightEm * px),
                        BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(placed);
            }
            cursor += f.advance(gid) * scale + trackingEm * px;
        }
        return cursor - x;
    }

    static double measure(TtfShape f, String s, double px, double trackingEm) {
        double scale = px / f.unitsPerEm();
        double cursor = 0;
        for (int i = 0; i < s.length(); i++) {
            int gid = f.glyphIndex(s.charAt(i));
            cursor += f.advance(gid) * scale + trackingEm * px;
        }
        return cursor;
    }
}

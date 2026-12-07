import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Как иконка выглядит в лаунчере: обрезка адаптивной иконки до видимых 72dp. */
public class MockLauncher {
    static BufferedImage icon(String dir, int px) throws Exception {
        BufferedImage bg = ImageIO.read(new File(dir + "/adaptive/ic_bg_xxxhdpi.png"));
        BufferedImage fg = ImageIO.read(new File(dir + "/adaptive/ic_fg_xxxhdpi.png"));
        BufferedImage c = new BufferedImage(432, 432, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = c.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(bg, 0, 0, null);
        g.drawImage(fg, 0, 0, null);
        g.dispose();
        // лаунчер показывает центральные 72dp из 108dp
        int crop = 288, off = (432 - crop) / 2;
        BufferedImage inner = c.getSubimage(off, off, crop, crop);
        BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D go = out.createGraphics();
        go.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        go.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        go.drawImage(inner, 0, 0, px, px, null);
        go.dispose();
        return out;
    }

    static BufferedImage mask(BufferedImage src, Shape shape) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setClip(shape);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    static void shadow(Graphics2D g, int x, int y, int s) {
        for (int i = 12; i >= 1; i--) {
            g.setColor(new Color(0, 0, 0, 4));
            g.fillRoundRect(x - i, y - i + 4, s + 2 * i, s + 2 * i, 40 + 2 * i, 40 + 2 * i);
        }
    }

    public static void main(String[] a) throws Exception {
        String dir = a[0];
        int W = 960, H = 560;
        BufferedImage p = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = p.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        // обои
        g.setPaint(new GradientPaint(0, 0, new Color(0x1B2340), W, H, new Color(0x0A0D16)));
        g.fillRect(0, 0, W, H);
        g.setColor(new Color(0x233057));
        g.fillOval(-160, 300, 760, 760);
        g.setColor(new Color(0x161C33));
        g.fillOval(600, -160, 620, 620);

        int s = 190;
        // ряд 1: адаптивная иконка под маской круга, squircle и «мелко» (48dp)
        BufferedImage circle = mask(icon(dir, s), new Ellipse2D.Double(0, 0, s, s));
        shadow(g, 60, 60, s);
        g.drawImage(circle, 60, 60, null);

        BufferedImage sq = mask(icon(dir, s), new RoundRectangle2D.Double(0, 0, s, s, s * 0.44, s * 0.44));
        shadow(g, 300, 60, s);
        g.drawImage(sq, 300, 60, null);

        BufferedImage small = mask(icon(dir, 96), new Ellipse2D.Double(0, 0, 96, 96));
        g.drawImage(small, 550, 60 + (s - 96) / 2, null);

        // ряд 2: легаси-плитка, круглая версия, тематический значок (Android 13+)
        BufferedImage leg = load(dir + "/legacy/ic_launcher_xxxhdpi.png", 150);
        shadow(g, 60, 330, 150);
        g.drawImage(leg, 60, 330, null);

        BufferedImage rnd = load(dir + "/legacy/ic_launcher_round_xxxhdpi.png", 150);
        shadow(g, 260, 330, 150);
        g.drawImage(rnd, 260, 330, null);

        g.drawImage(themed(dir), 460, 330, null);
        g.dispose();
        ImageIO.write(p, "png", new File(a[1]));
        System.out.println("ok");
    }

    static BufferedImage load(String path, int px) throws Exception {
        BufferedImage src = ImageIO.read(new File(path));
        BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, px, px, null);
        g.dispose();
        return out;
    }

    /** Тематический значок: подложка темы + белый силуэт из слоя monochrome. */
    static BufferedImage themed(String dir) throws Exception {
        int px = 150;
        BufferedImage mono = ImageIO.read(new File(dir + "/adaptive/ic_mono_xxxhdpi.png"));
        BufferedImage inner = mono.getSubimage(72, 72, 288, 288);
        BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setColor(new Color(0x2C4A6E));
        g.fillOval(0, 0, px, px);
        BufferedImage tint = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gti = tint.createGraphics();
        gti.drawImage(inner, 0, 0, px, px, null);
        gti.dispose();
        for (int yy = 0; yy < px; yy++)
            for (int xx = 0; xx < px; xx++) {
                int al = (tint.getRGB(xx, yy) >>> 24);
                if (al > 0) tint.setRGB(xx, yy, (al << 24) | 0xE8EEF7);
            }
        g.drawImage(tint, 0, 0, null);
        g.dispose();
        return out;
    }
}

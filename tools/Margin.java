import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Margin {
    public static void main(String[] a) throws Exception {
        BufferedImage fg = ImageIO.read(new File(a[0]));
        int w = fg.getWidth(), h = fg.getHeight();
        double cx = w / 2.0, cy = h / 2.0;
        double maxR = 0, minx = w, maxx = 0, miny = h, maxy = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (((fg.getRGB(x, y) >>> 24) > 128)) {
                    double d = Math.hypot(x + 0.5 - cx, y + 0.5 - cy);
                    if (d > maxR) maxR = d;
                    minx = Math.min(minx, x); maxx = Math.max(maxx, x);
                    miny = Math.min(miny, y); maxy = Math.max(maxy, y);
                }
        double visibleR = w / 2.0 * 72.0 / 108.0;   // радиус видимого круга
        System.out.printf("холст=%dx%d  видимый радиус=%.1fpx%n", w, h, visibleR);
        System.out.printf("знак: x %.0f..%.0f  y %.0f..%.0f  (%.0fx%.0f, %.1f%% холста)%n",
                minx, maxx, miny, maxy, maxx - minx + 1, maxy - miny + 1, 100 * (maxx - minx + 1) / w);
        System.out.printf("центр знака = %.1f,%.1f  (центр холста %.1f,%.1f)%n",
                (minx + maxx) / 2, (miny + maxy) / 2, cx, cy);
        System.out.printf("maxR=%.1fpx  зазор до видимого круга=%.1fpx (%.1f%% радиуса)%n",
                maxR, visibleR - maxR, 100 * (visibleR - maxR) / visibleR);
    }
}

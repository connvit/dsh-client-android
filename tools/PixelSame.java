import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Побайтовое сравнение уже распакованных PNG: aapt2 пережимает файлы. */
public class PixelSame {
    public static void main(String[] a) throws Exception {
        BufferedImage x = ImageIO.read(new File(a[0]));
        BufferedImage y = ImageIO.read(new File(a[1]));
        if (x.getWidth() != y.getWidth() || x.getHeight() != y.getHeight()) {
            System.out.println("РАЗМЕРЫ РАЗНЫЕ: " + x.getWidth() + "x" + x.getHeight()
                    + " vs " + y.getWidth() + "x" + y.getHeight());
            return;
        }
        long diff = 0, max = 0;
        for (int j = 0; j < x.getHeight(); j++)
            for (int i = 0; i < x.getWidth(); i++) {
                int p = x.getRGB(i, j), q = y.getRGB(i, j);
                for (int sh = 0; sh < 32; sh += 8) {
                    int d = Math.abs(((p >>> sh) & 255) - ((q >>> sh) & 255));
                    if (d > 0) { diff++; max = Math.max(max, d); }
                }
            }
        System.out.println((diff == 0 ? "ПИКСЕЛЬ-В-ПИКСЕЛЬ РАВНЫ" : "отличий: " + diff + " (макс " + max + ")")
                + "  " + a[0] + " vs " + a[1]);
    }
}

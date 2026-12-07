import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Проверка слоёв: fg на тёмном и на белом, кроп кромки 1:1. */
public class CheckIcon {
    public static void main(String[] a) throws Exception {
        BufferedImage fg = ImageIO.read(new File(a[0]));
        int w = fg.getWidth(), h = fg.getHeight();
        BufferedImage out = new BufferedImage(w * 2 + 30, h + 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(0x14171C)); g.fillRect(0, 0, w, h + 20);
        g.drawImage(fg, 0, 10, null);
        g.setColor(Color.WHITE); g.fillRect(w + 30, 0, w, h + 20);
        g.drawImage(fg, w + 30, 10, null);
        // кроп кромки 1:1: левый верхний угол знака
        g.dispose();
        ImageIO.write(out, "png", new File(a[1] + "/fg-check.png"));
        BufferedImage crop = fg.getSubimage((int)(w*0.30), (int)(h*0.28), (int)(w*0.30), (int)(h*0.30));
        BufferedImage zoom = new BufferedImage(crop.getWidth()*3, crop.getHeight()*3, BufferedImage.TYPE_INT_RGB);
        Graphics2D gz = zoom.createGraphics();
        gz.setColor(new Color(0x0B1020)); gz.fillRect(0,0,zoom.getWidth(),zoom.getHeight());
        gz.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        gz.drawImage(crop, 0, 0, zoom.getWidth(), zoom.getHeight(), null);
        gz.dispose();
        ImageIO.write(zoom, "png", new File(a[1] + "/fg-zoom.png"));
        System.out.println("ok " + w + "x" + h);
    }
}

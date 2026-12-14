import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.swing.*;

/** A genuine interactive desktop prerequisite, never a substitute for IDE tests. */
public final class GoAcceptanceDesktopChecks {
    private static volatile JFrame window;
    private static volatile JTextField first, second;
    private static volatile JPanel patch;
    private static final Color PATCH = new Color(34, 112, 184);
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || GraphicsEnvironment.isHeadless()) throw new IllegalStateException("A real desktop and screenshot destination are required");
        Rectangle desktop = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        if (desktop.width < 900 || desktop.height < 640) throw new IllegalStateException("Desktop is too small: " + desktop);
        Robot robot = new Robot(); robot.setAutoDelay(50);
        try {
            SwingUtilities.invokeAndWait(() -> {
                window = new JFrame("Go Tools acceptance desktop prerequisite");
                window.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
                first = new JTextField("First", 14); second = new JTextField("Second", 14);
                patch = new JPanel(); patch.setBackground(PATCH); patch.setPreferredSize(new Dimension(160, 80));
                JPanel fields = new JPanel(); fields.add(first); fields.add(second);
                window.add(fields, BorderLayout.NORTH); window.add(patch, BorderLayout.CENTER);
                window.pack(); window.setLocationRelativeTo(null); window.setVisible(true); window.toFront();
            });
            robot.waitForIdle();
            Point p = first.getLocationOnScreen();
            robot.mouseMove(p.x + first.getWidth()/2, p.y + first.getHeight()/2);
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            awaitFocus(first);
            robot.keyPress(KeyEvent.VK_TAB); robot.keyRelease(KeyEvent.VK_TAB); awaitFocus(second);
            robot.keyPress(KeyEvent.VK_SHIFT);
            try { robot.keyPress(KeyEvent.VK_TAB); robot.keyRelease(KeyEvent.VK_TAB); }
            finally { robot.keyRelease(KeyEvent.VK_SHIFT); }
            awaitFocus(first);
            p = patch.getLocationOnScreen();
            Point center = new Point(p.x + patch.getWidth()/2, p.y + patch.getHeight()/2);
            Color actual = robot.getPixelColor(center.x, center.y);
            // Colour-management can change individual channels a little; a black
            // protected screenshot or an unrelated foreground window is not OK.
            if (Math.abs(actual.getRed()-PATCH.getRed()) > 20 || Math.abs(actual.getGreen()-PATCH.getGreen()) > 20 || Math.abs(actual.getBlue()-PATCH.getBlue()) > 20)
                throw new IllegalStateException("Robot cannot see the fixture surface: " + actual);
            var image = robot.createScreenCapture(window.getBounds());
            if (!ImageIO.write(image, "png", Path.of(args[0]).toFile())) throw new IllegalStateException("No PNG writer");
            System.out.println("Native desktop prerequisite PASS " + System.getProperty("os.name") + " " + desktop);
        } finally { if (window != null) SwingUtilities.invokeAndWait(window::dispose); }
    }
    private static void awaitFocus(Component expected) throws InterruptedException {
        for (int i=0; i<100; i++) {
            if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() == expected) return;
            Thread.sleep(50);
        }
        throw new IllegalStateException("Physical Robot focus transition did not reach expected component");
    }
}

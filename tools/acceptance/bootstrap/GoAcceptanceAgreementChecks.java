import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Window;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.swing.*;

/** Real Swing modal fixtures; these do not accept any actual software terms. */
public final class GoAcceptanceAgreementChecks {
    public static void main(String[] args) throws Exception {
        if (args.length != 0) {
            agentCheck(args[0]);
            return;
        }
        SwingUtilities.invokeAndWait(() -> {
            check(false, false);
            check(true, false);
            check(true, true);
            offerCheck(false, false, false);
            offerCheck(true, true, false);
            offerCheck(true, false, false);
        });
        System.out.println("Agreement bootstrap Swing checks PASS");
    }

    private static void agentCheck(String mode) throws Exception {
        if (!mode.equals("allow") && !mode.equals("deny")) throw new IllegalArgumentException(mode);
        boolean approved = mode.equals("allow");
        Path report = Path.of(System.getProperty("go.acceptance.root"), "report");
        // Exercise the real premain and its class-loading gate, but never a real EULA.
        Class.forName("com.intellij.ide.gdpr.AgreementUiBuilder");
        AtomicInteger clicks = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            JDialog dialog = new JDialog((Window) null, GoAcceptanceAgreement.TITLE, Dialog.ModalityType.APPLICATION_MODAL);
            JEditorPane body = new JEditorPane("text/html",
                    "<html>AGPL v3.0 <a href='https://www.gnu.org/licenses/agpl-3.0.en.html'>synthetic fixture</a></html>");
            JCheckBox checkbox = new JCheckBox(GoAcceptanceAgreement.CHECK);
            JButton proceed = new JButton(GoAcceptanceAgreement.CONTINUE);
            proceed.setEnabled(false);
            checkbox.addActionListener(e -> proceed.setEnabled(checkbox.isSelected()));
            proceed.addActionListener(e -> { clicks.incrementAndGet(); dialog.dispose(); });
            JPanel actions = new JPanel(); actions.add(checkbox); actions.add(proceed);
            dialog.add(body, BorderLayout.CENTER); dialog.add(actions, BorderLayout.SOUTH);
            dialog.pack();
            Timer timer = new Timer(100, e -> {
                if (Files.exists(report.resolve("agreement-blocked.txt"))) dialog.dispose();
            });
            Timer watchdog = new Timer(10_000, e -> dialog.dispose());
            watchdog.setRepeats(false); timer.start(); watchdog.start();
            try { dialog.setVisible(true); }
            finally { timer.stop(); watchdog.stop(); dialog.dispose(); }
            if (checkbox.isSelected() != approved) throw new AssertionError("Unexpected consent checkbox state");
        });
        Path expected = report.resolve(approved ? "agreement-action.txt" : "agreement-blocked.txt");
        for (int attempt = 0; attempt < 30 && !Files.exists(expected); attempt++) Thread.sleep(100);
        if (!Files.exists(expected) || clicks.get() != (approved ? 1 : 0)) throw new AssertionError("Unexpected bootstrap outcome: " + mode);
        System.out.println("Agreement premain " + mode + " PASS");
        if (approved) {
            // The real agent must keep watching after the first modal closed.
            SwingUtilities.invokeAndWait(() -> offerCheck(true, false, true));
            Path declined = report.resolve("upgrade-declined.txt");
            for (int attempt = 0; attempt < 30 && !Files.exists(declined); attempt++) Thread.sleep(100);
            if (!Files.exists(declined)) throw new AssertionError("Missing delayed promotion diagnostic");
        }
    }

    private static void offerCheck(boolean known, boolean duplicate, boolean agent) {
        JDialog dialog = new JDialog((Window) null, "", Dialog.ModalityType.APPLICATION_MODAL);
        dialog.add(new JLabel(known ? "OpenIDE Pro — 60 дней бесплатно" : "Another application"), BorderLayout.CENTER);
        AtomicInteger declines = new AtomicInteger(), purchases = new AtomicInteger();
        JButton trial = new JButton("Начать триал"), key = new JButton("Ввести ключ"), later = new JButton("Не сейчас");
        trial.addActionListener(e -> purchases.incrementAndGet());
        key.addActionListener(e -> purchases.incrementAndGet());
        later.addActionListener(e -> { declines.incrementAndGet(); dialog.dispose(); });
        JPanel actions = new JPanel(); actions.add(trial); actions.add(key); actions.add(later);
        if (duplicate) actions.add(new JButton("Не сейчас"));
        dialog.add(actions, BorderLayout.SOUTH); dialog.pack();
        final Throwable[] error = {null};
        Timer watchdog = new Timer(8_000, e -> dialog.dispose());
        watchdog.setRepeats(false); watchdog.start();
        if (!agent) SwingUtilities.invokeLater(() -> {
            try {
                if (GoAcceptanceAgreement.declineUpgrade() != (known && !duplicate)) throw new AssertionError("Wrong offer recognition");
            } catch (Throwable t) { error[0] = t; }
            finally { dialog.dispose(); }
        });
        try { dialog.setVisible(true); } finally { watchdog.stop(); dialog.dispose(); }
        if (error[0] != null) throw new AssertionError(error[0]);
        if (purchases.get() != 0 || declines.get() != (known && !duplicate ? 1 : 0))
            throw new AssertionError("Wrong promotion interaction");
        Object receipt = later.getClientProperty("go.acceptance.upgrade.declined");
        if (receipt != (known && !duplicate ? dialog : null) ||
                trial.getClientProperty("go.acceptance.upgrade.declined") != null ||
                key.getClientProperty("go.acceptance.upgrade.declined") != null)
            throw new AssertionError("Decline proof must belong only to the exact recognized offer");
    }

    private static void check(boolean correctTitle, boolean correctBody) {
        JDialog dialog = new JDialog((Window) null, correctTitle ? GoAcceptanceAgreement.TITLE : "Unrelated consent",
                Dialog.ModalityType.APPLICATION_MODAL);
        JEditorPane body = new JEditorPane("text/html", correctBody
                ? "<html>AGPL v3.0 <a href='https://www.gnu.org/licenses/agpl-3.0.en.html'>license</a></html>"
                : "<html>Other terms</html>");
        JCheckBox checkbox = new JCheckBox(GoAcceptanceAgreement.CHECK);
        JButton proceed = new JButton(GoAcceptanceAgreement.CONTINUE);
        proceed.setEnabled(false);
        checkbox.addActionListener(e -> proceed.setEnabled(checkbox.isSelected()));
        AtomicInteger clicks = new AtomicInteger();
        proceed.addActionListener(e -> { clicks.incrementAndGet(); dialog.dispose(); });
        JPanel actions = new JPanel();
        actions.add(checkbox); actions.add(proceed);
        dialog.add(body, BorderLayout.CENTER); dialog.add(actions, BorderLayout.SOUTH);
        dialog.pack();
        final Throwable[] error = {null};
        SwingUtilities.invokeLater(() -> {
            try {
                GoAcceptanceAgreement.Match match = GoAcceptanceAgreement.find();
                if (!correctTitle) {
                    if (match != null) throw new AssertionError("Unrelated dialog matched");
                } else if (!correctBody) {
                    if (match == null || match.recognized() || GoAcceptanceAgreement.accept(match, true))
                        throw new AssertionError("Unknown terms accepted");
                } else {
                    if (match == null || !match.recognized() || GoAcceptanceAgreement.accept(match, false)
                            || checkbox.isSelected() || !GoAcceptanceAgreement.accept(match, true))
                        throw new AssertionError("Recognized test dialog not advanced");
                }
                if (clicks.get() != (correctTitle && correctBody ? 1 : 0)) throw new AssertionError("Wrong click count");
            } catch (Throwable t) { error[0] = t; }
            finally { dialog.dispose(); }
        });
        dialog.setVisible(true);
        if (error[0] != null) throw new AssertionError(error[0]);
    }
}

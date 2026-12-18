import java.awt.Component;
import java.awt.Container;
import java.awt.Dialog;
import java.awt.Window;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

/** Test-only bootstrap for the pinned free OpenIDE distribution. No IDE API dependency. */
public final class GoAcceptanceAgreement {
    static final String BUILD = "263.7307.200.5";
    static final String TITLE = "OpenIDE Пользовательское соглашение";
    static final String CHECK = "Я подтверждаю, что прочитал(а) и принимаю условия данного Пользовательского соглашения";
    static final String CONTINUE = "Продолжить";
    private static final String BUILDER = "com.intellij.ide.gdpr.AgreementUiBuilder";

    public static void premain(String unused, Instrumentation instrumentation) {
        String value = System.getProperty("go.acceptance.root");
        if (value == null) return;
        // Keep premain free of file-system and AWT initialization: the native
        // launcher installs its own default file-system provider.
        boolean approved = BUILD.equals(System.getProperty("go.acceptance.agreement.build"));
        Thread watcher = new Thread(() -> watch(value, approved, instrumentation), "go-acceptance-agreement");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static void watch(String rootValue, boolean approved, Instrumentation instrumentation) {
        Path report = null;
        try {
            // Do not initialize AWT during IDE bootstrap. Wait for the actual agreement
            // builder class to load; the real IDE has initialized Swing by that point.
            long deadline = System.nanoTime() + 180_000_000_000L;
            while (System.nanoTime() < deadline) {
                boolean loaded = false;
                for (Class<?> type : instrumentation.getAllLoadedClasses()) {
                    if (BUILDER.equals(type.getName())) { loaded = true; break; }
                }
                if (loaded) break;
                Thread.sleep(500);
            }
            if (System.nanoTime() >= deadline) return;
            Path root = Path.of(rootValue);
            report = root.resolve("report");
            if (!Files.isRegularFile(root.resolve("fixture.marker")) || !Files.isDirectory(report)
                    || Files.exists(report.resolve("started.json"))) return;
            // This promotion can arrive long after the EULA has been closed.
            // Its own Not now action is the only allowed interaction.
            Thread promotion = new Thread(() -> watchUpgrade(root), "go-acceptance-upgrade-decline");
            promotion.setDaemon(true);
            promotion.start();
            long firstSeen = 0;
            while (System.nanoTime() < deadline && !Files.exists(report.resolve("started.json"))) {
                final Match[] match = new Match[1];
                SwingUtilities.invokeAndWait(() -> match[0] = find());
                Match candidate = match[0];
                if (candidate != null) {
                    if (firstSeen == 0) firstSeen = System.nanoTime();
                    if (candidate.recognized()) {
                        Files.writeString(report.resolve("agreement-observed.txt"), candidate.body(), StandardCharsets.UTF_8);
                        if (!approved) {
                            block(report, "OpenIDE agreement requires explicit CI authorization: set repository variable GO_ACCEPTANCE_AGREEMENT_BUILD=" + BUILD);
                            return;
                        }
                        final boolean[] clicked = {false};
                        SwingUtilities.invokeAndWait(() -> clicked[0] = accept(candidate, approved));
                        if (!clicked[0]) {
                            block(report, "OpenIDE agreement changed or was not in the expected initial state; not confirmed");
                            return;
                        }
                        Files.writeString(report.resolve("agreement-action.txt"), "Requested acceptance of the recognized free OpenIDE agreement for build " + BUILD + " using its own controls. IDE startup still must complete.\n");
                        System.out.println("[Go acceptance] recognized agreement controls activated; awaiting IDE project activity");
                        return;
                    }
                    if (System.nanoTime() - firstSeen > 5_000_000_000L) {
                        Files.writeString(report.resolve("agreement-observed.txt"), candidate.body(), StandardCharsets.UTF_8);
                        block(report, "Unrecognized OpenIDE agreement controls or text; not confirmed");
                        return;
                    }
                } else firstSeen = 0;
                Thread.sleep(500);
            }
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
            try { if (report != null) block(report, "Agreement bootstrap failed: " + failure.getClass().getName()); }
            catch (Exception ignored) { /* runner still requires actual startup */ }
        }
    }

    private static void watchUpgrade(Path root) {
        Path report = root.resolve("report");
        long deadline = System.nanoTime() + 1_800_000_000_000L;
        try {
            while (System.nanoTime() < deadline && !Files.exists(report.resolve("finished.json"))
                    && !Files.exists(report.resolve("agreement-blocked.txt"))) {
                final boolean[] declined = {false};
                SwingUtilities.invokeAndWait(() -> declined[0] = declineUpgrade());
                if (declined[0]) {
                    Files.writeString(report.resolve("upgrade-declined.txt"),
                            "Clicked the recognized OpenIDE Pro promotion's Not now button; no trial or license was activated.\n");
                    System.out.println("[Go acceptance] declined recognized OpenIDE Pro promotion");
                    return; // A repeated or changed offer is left visible for diagnosis.
                }
                Thread.sleep(250);
            }
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
        }
    }

    /** The observed offer is a modal dialog with three exact choices and the
     * Russian promotional heading. Never close another dialog by Escape, and
     * never click the trial or license entry actions. Called on EDT only. */
    static boolean declineUpgrade() {
        List<JButton> matches = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (!(w instanceof Dialog d) || !d.isShowing() || !d.isModal()) continue;
            StringBuilder body = new StringBuilder(d.getTitle() == null ? "" : d.getTitle()).append('\n');
            collect(d, new ArrayList<>(), new ArrayList<>(), body);
            String text = normalized(body.toString());
            if (!text.contains("OpenIDE Pro") || !text.contains("60 дней бесплатно")) continue;
            List<JButton> trial = new ArrayList<>(), key = new ArrayList<>(), later = new ArrayList<>();
            offerButtons(d, trial, key, later);
            if (trial.size() == 1 && key.size() == 1 && later.size() == 1 && later.get(0).isEnabled()) {
                matches.add(later.get(0));
            }
        }
        if (matches.size() != 1) return false;
        JButton button = matches.get(0);
        Window offer = SwingUtilities.getWindowAncestor(button);
        if (!(offer instanceof Dialog dialog) || !dialog.isShowing() || !dialog.isModal()) return false;
        button.doClick(0);
        // Keep proof on this exact button, even if it was detached by doClick.
        // The companion must also observe the original dialog disappear.
        button.putClientProperty("go.acceptance.upgrade.declined", dialog);
        return true;
    }

    private static void offerButtons(Component c, List<JButton> trial, List<JButton> key, List<JButton> later) {
        if (!c.isShowing()) return;
        if (c instanceof JButton b) {
            switch (normalized(b.getText())) {
                case "Начать триал" -> trial.add(b);
                case "Ввести ключ" -> key.add(b);
                case "Не сейчас" -> later.add(b);
            }
        }
        if (c instanceof Container parent) {
            for (Component child : parent.getComponents()) offerButtons(child, trial, key, later);
        }
    }

    private static void block(Path report, String reason) throws Exception {
        Path temporary = report.resolve("agreement-blocked.tmp");
        Files.writeString(temporary, reason + "\n", StandardCharsets.UTF_8);
        Files.move(temporary, report.resolve("agreement-blocked.txt"), StandardCopyOption.REPLACE_EXISTING);
        System.err.println("[Go acceptance] " + reason);
    }

    record Match(Dialog dialog, JCheckBox checkbox, JButton button, String body) {
        boolean recognized() {
            return checkbox != null && button != null && normalized(body).toLowerCase(Locale.ROOT).contains("agpl v3.0")
                    && body.contains("gnu.org/licenses/agpl-3.0.en.html");
        }
    }

    // All component inspection and interaction happens on the EDT. Match only
    // the exact visible modal observed in the diagnostic screenshot, never a generic OK.
    static Match find() {
        List<Dialog> dialogs = new ArrayList<>();
        for (Window w : Window.getWindows()) {
            if (w instanceof Dialog d && d.isShowing() && d.isModal() && TITLE.equals(d.getTitle())) dialogs.add(d);
        }
        if (dialogs.size() != 1) return null;
        Dialog d = dialogs.get(0);
        List<JCheckBox> checks = new ArrayList<>();
        List<JButton> buttons = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        collect(d, checks, buttons, text);
        return new Match(d, checks.size() == 1 ? checks.get(0) : null,
                buttons.size() == 1 ? buttons.get(0) : null, text.toString());
    }

    private static void collect(Component component, List<JCheckBox> checks, List<JButton> buttons, StringBuilder text) {
        if (!component.isShowing()) return;
        if (component instanceof JCheckBox c && CHECK.equals(normalized(c.getText()))) checks.add(c);
        if (component instanceof JButton b && CONTINUE.equals(normalized(b.getText()))) buttons.add(b);
        if (component instanceof JTextComponent t) {
            // getText includes HTML links for JEditorPane and plain text for text areas.
            String raw = t.getText();
            if (raw != null) text.append(raw, 0, Math.min(raw.length(), 131072)).append('\n');
        }
        if (component instanceof JLabel label && label.getText() != null) {
            String raw = label.getText();
            text.append(raw, 0, Math.min(raw.length(), 131072)).append('\n');
        }
        if (component instanceof Container c) {
            for (Component child : c.getComponents()) collect(child, checks, buttons, text);
        }
    }

    private static String normalized(String text) {
        return text == null ? "" : text.replaceAll("<[^>]*>", " ").replace("&nbsp;", " ")
                .replace('\u00a0', ' ').replaceAll("\\s+", " ").strip();
    }

    static boolean accept(Match expected, boolean approved) {
        if (!approved) return false;
        Match current = find();
        if (current == null || !current.recognized() || current.dialog() != expected.dialog()
                || current.checkbox() != expected.checkbox() || current.button() != expected.button()
                || !current.body().equals(expected.body()) || !current.checkbox().isEnabled()
                || current.checkbox().isSelected() || current.button().isEnabled()) return false;
        current.checkbox().doClick(0);
        if (!current.dialog().isShowing() || !current.checkbox().isSelected() || !current.button().isEnabled()) return false;
        current.button().doClick(0);
        return true;
    }
}

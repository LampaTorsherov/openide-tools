import com.intellij.util.xmlb.XmlSerializer;
import io.github.lampatorsherov.openide.tools.go.GoBeforeRunTask;
import java.util.UUID;

/** Run with the target SDK and compiled plugin. No mock RunManager or environment data. */
public final class BeforeLaunchSmoke {
    public static void main(String[] args) {
        for (boolean enabled : new boolean[]{true, false}) {
            for (boolean inherit : new boolean[]{true, false}) {
                String id = UUID.randomUUID().toString();
                var original = new GoBeforeRunTask();
                original.setToolId(id);
                original.setInheritParent(inherit);
                original.setEnabled(enabled);
                var xml = XmlSerializer.serialize(original.getState());
                if (!id.equals(xml.getAttributeValue("goToolId"))) throw new AssertionError("Missing tool ID");
                var loaded = new GoBeforeRunTask();
                loaded.setEnabled(!enabled);
                loaded.loadState(XmlSerializer.deserialize(xml, GoBeforeRunTask.Data.class));
                if (!original.equals(loaded) || loaded.isEnabled() != enabled || loaded.getInheritParent() != inherit
                        || !id.equals(loaded.getToolId())) throw new AssertionError("State round trip");
                var copy = (GoBeforeRunTask) loaded.clone();
                copy.setToolId(UUID.randomUUID().toString());
                if (!id.equals(loaded.getToolId()) || loaded.equals(copy)) throw new AssertionError("Clone isolation");
                var invalid = loaded.getState();
                invalid.setToolId("invalid");
                if (!id.equals(loaded.getToolId())) throw new AssertionError("Shared state bean");
                loaded.loadState(invalid);
                if (!loaded.getToolId().isEmpty()) throw new AssertionError("Invalid persisted ID");
            }
        }
        System.out.println("Go Before Launch SDK serialization and clone checks PASS");
    }
}

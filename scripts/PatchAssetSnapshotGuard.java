import java.nio.file.Files;
import java.nio.file.Path;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/** Replace only the tested snapshot guard method in the deployed class. */
public class PatchAssetSnapshotGuard {
    public static void main(String[] args) throws Exception {
        ClassNode live = new ClassNode();
        ClassNode fixed = new ClassNode();
        new ClassReader(Files.readAllBytes(Path.of(args[0]))).accept(live, 0);
        new ClassReader(Files.readAllBytes(Path.of(args[1]))).accept(fixed, 0);
        String descriptor = "(Lcom/antshorttv/workflowagent/run/WorkflowAgentExecutionPlan;Lcom/antshorttv/workflowagent/run/WorkflowAgentRunInput;)Lcom/antshorttv/workflowagent/run/WorkflowAgentRunResult;";
        MethodNode replacement = fixed.methods.stream()
            .filter(m -> m.name.equals("runFormal") && m.desc.equals(descriptor)).findFirst().orElseThrow();
        int index = -1;
        for (int i = 0; i < live.methods.size(); i++) {
            MethodNode method = live.methods.get(i);
            if (method.name.equals("runFormal") && method.desc.equals(descriptor)) index = i;
        }
        if (index < 0 || !live.name.equals(fixed.name)) throw new IllegalStateException("Unexpected class");
        live.methods.set(index, replacement);
        ClassWriter writer = new ClassWriter(0);
        live.accept(writer);
        Files.write(Path.of(args[2]), writer.toByteArray());
    }
}

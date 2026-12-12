import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Compare method bodies independently of constant-pool order and debug lines. */
public class ReferenceClassDiff {
    static Map<String, String> methods(Path path) throws Exception {
        var result = new LinkedHashMap<String, String>();
        if (!Files.exists(path)) return result;
        var node = new ClassNode();
        new ClassReader(Files.readAllBytes(path)).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        var names = new LinkedHashMap<String, String>();
        var counters = new LinkedHashMap<String, Integer>();
        node.methods.stream().filter(m -> m.name.startsWith("lambda$")).sorted(java.util.Comparator.comparingInt(
            m -> Integer.parseInt(m.name.substring(m.name.lastIndexOf('$') + 1)))).forEach(m -> {
                String prefix = m.name.substring(0, m.name.lastIndexOf('$'));
                names.put(m.name, prefix + "$" + counters.merge(prefix, 1, Integer::sum));
            });
        var normalized = new ClassNode();
        node.accept(new ClassRemapper(normalized, new Remapper() {
            @Override public String mapMethodName(String owner, String name, String descriptor) {
                return owner.equals(node.name) ? names.getOrDefault(name, name) : name;
            }
        }));
        for (var method : normalized.methods) {
            var writer = new ClassWriter(0);
            writer.visit(61, 1, node.name, null, "java/lang/Object", null);
            method.accept(writer);
            writer.visitEnd();
            result.put(method.name + method.desc,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(writer.toByteArray())));
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        Path before = Path.of(args[0]);
        Path after = Path.of(args[1]);
        var report = new java.util.ArrayList<String>();
        try (var files = Files.walk(after)) {
            for (var file : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                var name = after.relativize(file);
                var old = methods(before.resolve(name));
                var current = methods(file);
                for (var entry : current.entrySet()) {
                    if (!entry.getValue().equals(old.get(entry.getKey())))
                        report.add(name + " " + (old.containsKey(entry.getKey()) ? "CHANGED " : "ADDED ") + entry.getKey());
                }
                for (var key : old.keySet()) if (!current.containsKey(key))
                    report.add(name + " REMOVED " + key);
            }
        }
        Files.write(Path.of(args[2]), report);
        report.stream().filter(line -> !line.contains("lambda$")).forEach(System.out::println);
    }
}

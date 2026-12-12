import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class ArkCleanupSnapshotCheck {
    public static void main(String[] args) throws Exception {
        var assets = Set.of("asset-a", "asset-b");
        var groups = Set.of("group-a");
        ArkCleanupSnapshot.validateInventory(assets, assets, groups, groups, true);
        ArkCleanupSnapshot.validateInventory(assets, Set.of("asset-b"), groups, groups, false);
        ArkCleanupSnapshot.validateInventory(assets, Set.of(), groups, groups, false);
        reject(() -> ArkCleanupSnapshot.validateInventory(assets, Set.of("asset-a"), groups, groups, true));
        reject(() -> ArkCleanupSnapshot.validateInventory(assets, Set.of("asset-new"), groups, groups, false));
        reject(() -> ArkCleanupSnapshot.validateInventory(assets, assets, groups, Set.of(), false));
        reject(() -> ArkCleanupSnapshot.validateInventory(Set.of(), Set.of(), groups, groups, true));
        var reads = new AtomicInteger();
        var remaining = ArkCleanupSnapshot.awaitDeletion("asset-a", () ->
                reads.incrementAndGet() < 3 ? assets : Set.of("asset-b"), 3, 0);
        if (!remaining.equals(Set.of("asset-b")) || reads.get() != 3) {
            throw new AssertionError("Delayed deletion was not confirmed by polling");
        }
        try {
            ArkCleanupSnapshot.awaitDeletion("asset-a", () -> assets, 2, 0);
            throw new AssertionError("Unconfirmed deletion was accepted");
        } catch (IllegalStateException expected) { }
        System.out.println("PASS: approved set, partial progress, no extra assets, unchanged groups, nonempty scope");
        System.out.println("PASS: delayed deletion confirmation and bounded failure");
    }

    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("Unsafe inventory was accepted");
    }
}

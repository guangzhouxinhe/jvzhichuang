import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** One-time maintenance only; never package in the application. */
public final class ArkCleanupSnapshot {
    private static final Path SNAPSHOT = Path.of("/opt/antv/backups/ark-inventory-20261202-n9Oujm/inventory.log");
    private static final String HASH = "b2750651eac1493c40582379f9d28f14966f7b4c06b12ad814452bc30250eb10";

    static void validateInventory(Set<String> approved, Set<String> current, Set<String> groups,
            Set<String> currentGroups, boolean initial) {
        if (approved.isEmpty() || !approved.containsAll(current)
                || initial && !approved.equals(current) || !groups.equals(currentGroups)) {
            throw new IllegalStateException("Inventory changed outside the approved snapshot");
        }
    }

    @FunctionalInterface
    interface InventoryRead { Set<String> get() throws Exception; }

    static Set<String> awaitDeletion(String id, InventoryRead read, int attempts, long delayMillis) throws Exception {
        for (int attempt = 0; attempt < attempts; attempt++) {
            Set<String> remaining = read.get();
            if (!remaining.contains(id)) return remaining;
            if (attempt + 1 < attempts) Thread.sleep(delayMillis);
        }
        throw new IllegalStateException("Deletion not confirmed for " + id);
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !Set.of("check", "delete-approved-42", "check-resume", "resume-approved-42").contains(args[0])) {
            throw new IllegalArgumentException("Explicit check or approved deletion mode required");
        }
        boolean deleting = args[0].endsWith("approved-42");
        boolean resume = args[0].contains("resume");
        byte[] bytes = Files.readAllBytes(SNAPSHOT);
        if (!HASH.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))) {
            throw new IllegalStateException("Approved snapshot hash mismatch");
        }
        Class<?> mapperType = Class.forName("com.fasterxml.jackson.databind.ObjectMapper");
        Object mapper = mapperType.getConstructor().newInstance();
        String line = new String(bytes, StandardCharsets.UTF_8).lines().filter(s -> s.startsWith("[")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) mapperType
                .getMethod("readValue", String.class, Class.class).invoke(mapper, line, List.class);
        var approved = new LinkedHashSet<String>();
        var groups = new LinkedHashSet<String>();
        for (var row : rows) {
            if (!"default".equals(row.get("project"))) throw new IllegalStateException("Unexpected project");
            String id = String.valueOf(row.get("Id"));
            if (!id.matches("(?:asset|group)-[a-zA-Z0-9-]+")) throw new IllegalStateException("Invalid ID");
            if ("Assets".equals(row.get("kind"))) approved.add(id);
            else if ("Groups".equals(row.get("kind"))) groups.add(id);
            else throw new IllegalStateException("Unexpected resource kind");
        }
        if (approved.size() != 42 || groups.size() != 8) throw new IllegalStateException("Snapshot size mismatch");
        Object client = ArkInventoryProbe.client();
        Set<String> current = inventory(client, "Assets");
        validateInventory(approved, current, groups, inventory(client, "Groups"), !resume);
        guard(deleting);
        System.out.println("PREFLIGHT_OK assets=" + current.size() + " groups=8 mode=" + args[0]);
        if (!deleting) return;
        for (String id : approved) {
            guard(true);
            String where = "scope_key='default' and provider_project='default' and resource_type='ASSET' and provider_id='" + id + "'";
            if (!current.contains(id)) {
                reconcile(where, id);
                System.out.println("ALREADY_ABSENT " + id);
                continue;
            }
            sql("update ark_managed_resource set deletion_previous_status=status,status='DELETING',updated_at=now() where "
                    + where + " and status in ('ACTIVE','PROCESSING','FAILED');");
            System.out.println("DELETE_REQUEST " + id);
            try {
                client.getClass().getMethod("deleteAsset", String.class, String.class).invoke(client, "default", id);
            } catch (ReflectiveOperationException error) {
                // A failed response is not evidence that deletion did not execute.
                System.out.println("DELETE_RESPONSE_UNCERTAIN " + id);
            }
            Set<String> remaining = awaitDeletion(id, () -> {
                Set<String> observed = inventory(client, "Assets");
                validateInventory(approved, observed, groups, inventory(client, "Groups"), false);
                return observed;
            }, 12, 2000);
            reconcile(where, id);
            current = remaining;
            System.out.println("DELETE_CONFIRMED " + id + " remaining=" + remaining.size());
            Thread.sleep(1000);
        }
        Set<String> remaining = inventory(client, "Assets");
        validateInventory(approved, remaining, groups, inventory(client, "Groups"), false);
        if (!remaining.isEmpty()) throw new IllegalStateException("Remote inventory is not empty");
        sql("update ark_asset_scope set asset_count=0,group_count=8,last_inventory_at=now(),updated_at=now() where scope_key='default';");
        System.out.println("CLEANUP_COMPLETE deleted=42 remaining=0 groups=8");
    }

    private static void reconcile(String where, String id) throws Exception {
        sql("start transaction; update ark_managed_resource set status='EVICTED',deletion_previous_status=null,error_message=null,updated_at=now() where "
                + where + " and status in ('ACTIVE','PROCESSING','FAILED','DELETING'); update asset_visual_variant set virtual_avatar_asset_id=null,updated_at=now() where virtual_avatar_asset_id='"
                + id + "'; commit;");
    }

    private static Set<String> inventory(Object client, String kind) throws Exception {
        var result = new LinkedHashSet<String>();
        Class<?> node = Class.forName("com.fasterxml.jackson.databind.JsonNode");
        for (Object item : (Iterable<?>) client.getClass().getMethod("list" + kind, String.class).invoke(client, "default")) {
            Object value = node.getMethod("path", String.class).invoke(item, "Id");
            String id = (String) node.getMethod("asText").invoke(value);
            if (id.isBlank() || !result.add(id)) throw new IllegalStateException("Invalid inventory IDs");
        }
        return result;
    }

    private static void guard(boolean stopped) throws Exception {
        if (stopped) {
            var service = new ProcessBuilder("systemctl", "is-active", "antv").start();
            String state = new String(service.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            service.waitFor();
            if (!state.equals("inactive")) throw new IllegalStateException("antv must be stopped before deletion");
        }
        String counts = sql("select (select count(*) from ai_execution_task where status in ('PENDING','RUNNING'))"
                + "+(select count(*) from ai_video_task where (deleted_at is null and status in ('PENDING','SUBMITTING','GENERATING')) or external_status in ('SUBMIT_UNKNOWN','QUERY_UNKNOWN'))"
                + "+(select count(*) from virtual_avatar_task where status in ('QUEUED','RUNNING') or error_code='SUBMISSION_UNKNOWN')"
                + "+(select count(*) from seedance_avatar_recovery where status in ('PENDING','RUNNING'))"
                + "+(select count(*) from video_continuation_run)"
                + "+(select count(*) from continuation_tail_reservation where expires_at>now() and failure is null)"
                + "+(select count(*) from ark_managed_resource where status in ('UNKNOWN','SUBMITTING'))"
                + "+(select count(*) from ark_asset_scope where lease_until>now())"
                + "+(select count(*) from free_creation f join ai_execution_task e on e.id=f.execution_id where (e.status in ('PENDING','RUNNING') or (f.provider_started_at is not null and f.provider_result_json is null)) and (exists(select 1 from ark_asset_consumer c where c.free_creation_id=f.id) or json_search(f.video_request_snapshot_json,'one','asset-%',null,'$.references[*].providerAssetId') is not null));");
        if (!counts.trim().equals("0")) throw new IllegalStateException("Protected work exists: " + counts.trim());
    }

    private static String sql(String query) throws Exception {
        var process = new ProcessBuilder("mysql", "--defaults-extra-file=/root/.my.cnf",
                "--batch", "--skip-column-names", "ant_short_tv").start();
        try (var input = process.getOutputStream()) { input.write(query.getBytes(StandardCharsets.UTF_8)); }
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("Database command deadline exceeded");
        }
        if (process.exitValue() != 0) throw new IllegalStateException("Database command failed");
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.flywaydb.core.Flyway;

/** Offline migration check: JDBC/Flyway only, no application or supplier workers. */
public final class ReferenceMigrationSmoke {
    private static final String SCHEMA = "antv_reference_restore_20261202_fc85f8";
    private static final String USER = "reference_check_fc85f8";

    static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    static List<Map<String, String>> rows(Connection connection, String sql) throws SQLException {
        var rows = new ArrayList<Map<String, String>>();
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            while (result.next()) {
                var row = new LinkedHashMap<String, String>();
                for (int i = 1; i <= result.getMetaData().getColumnCount(); i++) {
                    row.put(result.getMetaData().getColumnLabel(i), result.getString(i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    static Map<String, String> checksums(Connection connection) throws SQLException {
        var checksums = new LinkedHashMap<String, String>();
        for (var table : rows(connection, "select table_name from information_schema.tables "
                + "where table_schema=database() order by table_name")) {
            String name = table.values().iterator().next();
            if (Set.of("ai_workflow_agent", "ai_workflow_agent_tool", "flyway_schema_history",
                    "storyboard_run_member").contains(name)) continue;
            require(name.matches("[a-z0-9_]+"), "Unexpected table identifier");
            var result = rows(connection, "checksum table `" + name + "` extended").get(0);
            require(result.get("Checksum") != null, "Missing checksum: " + name);
            checksums.put(name, result.get("Checksum"));
        }
        return checksums;
    }

    public static void main(String[] args) throws Exception {
        var settings = new Properties();
        try (var input = Files.newInputStream(Path.of(
                "/opt/antv/reference-preflight-20261202-fc85f8/database.properties"))) {
            settings.load(input);
        }
        String url = settings.getProperty("url");
        require(("jdbc:mysql://127.0.0.1:3306/" + SCHEMA).equals(url), "Unexpected database");
        require(USER.equals(settings.getProperty("user")), "Unexpected account");
        String password = settings.getProperty("password");
        try (var connection = DriverManager.getConnection(url, USER, password)) {
            require(rows(connection, "select current_user() as identity").get(0).get("identity")
                    .equals(USER + "@127.0.0.1"), "Account mismatch");
            try (var forbidden = DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/ant_short_tv", USER, password)) {
                throw new IllegalStateException("Production access must be denied");
            } catch (SQLException expected) {
                require(expected.getErrorCode() == 1044, "Unexpected access failure");
            }
            require(rows(connection, "select max(cast(version as unsigned)) as version "
                    + "from flyway_schema_history where success=1").get(0).get("version").equals("187"),
                    "Expected restored V187");
            var before = checksums(connection);
            var agents = rows(connection, "select * from ai_workflow_agent order by id");
            var tools = rows(connection, "select * from ai_workflow_agent_tool order by agent_id,tool_code");
            var flyway = Flyway.configure().dataSource(url, USER, password)
                    .locations("classpath:db/migration")
                    .target("190").load();
            var pending = List.of(flyway.info().pending()).stream()
                    .map(migration -> migration.getVersion().toString()).toList();
            require(pending.equals(List.of("188", "189", "190")), "Unexpected pending migration set: " + pending);
            require(flyway.migrate().migrationsExecuted == 3, "Expected three migrations");
            flyway.validate();
            require(flyway.migrate().migrationsExecuted == 0, "Repeated migration must do nothing");
            require(checksums(connection).equals(before), "Unrelated business data changed");
            var afterAgents = rows(connection, "select * from ai_workflow_agent order by id");
            require(afterAgents.size() == agents.size(), "Agent row count changed");
            int changed = 0;
            for (int i = 0; i < agents.size(); i++) {
                var old = agents.get(i);
                var current = afterAgents.get(i);
                if (!"short-drama-storyboard".equals(old.get("code"))) {
                    require(old.equals(current), "Unrelated agent changed");
                    continue;
                }
                changed++;
                String original = old.get("system_prompt") == null ? "" : old.get("system_prompt");
                String prompt = current.get("system_prompt");
                require(prompt.startsWith(original), "Custom prompt changed");
                for (String marker : List.of("[storyboard-reference-tools:v1]", "[storyboard-voice-reference:v1]")) {
                    require(!original.contains(marker), "Restored Agent already has new protocol");
                    require(prompt.indexOf(marker) >= 0 && prompt.indexOf(marker) == prompt.lastIndexOf(marker),
                            "Protocol missing or duplicated");
                }
                require(Long.parseLong(current.get("revision")) == Long.parseLong(old.get("revision")) + 2,
                        "Revision mismatch");
                require(Integer.parseInt(current.get("max_steps")) == Math.max(14, Integer.parseInt(old.get("max_steps"))),
                        "Step budget changed incorrectly");
                for (String column : old.keySet()) {
                    if (Set.of("system_prompt", "revision", "max_steps", "updated_at").contains(column)) continue;
                    require(java.util.Objects.equals(old.get(column), current.get(column)), "Unexpected Agent field change");
                }
            }
            var afterTools = rows(connection, "select * from ai_workflow_agent_tool order by agent_id,tool_code");
            require(afterTools.containsAll(tools), "Existing tool binding changed");
            require(afterTools.size() == tools.size() + 2 * changed, "Unexpected new tool count");
            require(rows(connection, "select count(*) as count from storyboard_run_member").get(0).get("count").equals("0"),
                    "Migration unexpectedly inserted run members");
            System.out.printf("REFERENCE_PRODUCTION_COPY_MIGRATION_OK version=190 applied=3 repeat=0 "
                    + "agents=%d unchangedTables=%d productionAccess=denied%n", changed, before.size());
        }
    }
}

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;

/** Isolated migration acceptance; never starts application workers. */
public final class TailMigrationSmoke {
    public static void main(String[] args) throws Exception {
        String url = System.getenv("TAIL_SMOKE_DB_URL");
        if (!"jdbc:mysql://127.0.0.1:3306/antv_tail_flyway_20261130".equals(url)) {
            throw new IllegalArgumentException("Only the isolated acceptance database is permitted.");
        }
        String user = System.getenv("TAIL_SMOKE_DB_USER");
        String password = System.getenv("TAIL_SMOKE_DB_PASSWORD");
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                 "select max(cast(version as unsigned)) from flyway_schema_history where success=1")) {
            if (!result.next() || result.getInt(1) != 181) {
                throw new IllegalStateException("Expected a clean V181 restore.");
            }
        }
        var flyway = Flyway.configure().dataSource(url, user, password)
            .locations("classpath:db/migration").outOfOrder(true).load();
        var result = flyway.migrate();
        if (result.migrationsExecuted != 4 || !"186".equals(flyway.info().current().getVersion().toString())) {
            throw new IllegalStateException("Unexpected migration result.");
        }
        flyway.validate();
        if (flyway.migrate().migrationsExecuted != 0) {
            throw new IllegalStateException("Repeated migration was not idempotent.");
        }
        System.out.println("TAIL_MIGRATION_OK applied=4 version=186 repeat=0");
    }
}

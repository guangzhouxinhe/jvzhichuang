package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.HashMap;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

public class V248__unified_style_catalog extends BaseJavaMigration {
    private record Seed(String code, String name, String category, String description,
                        String common, String character, String scene, String prop) {}
    private record Rules(String common, String character, String scene, String prop) {}

    @Override public void migrate(Context context) throws Exception {
        seed(context.getConnection());
    }

    static void seed(Connection connection) throws Exception {
        var db = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        var json = new ObjectMapper();
        var additions = new HashMap<String, String[]>();
        for (String line : new ClassPathResource("art-styles/legacy-art.tsv")
                .getContentAsString(StandardCharsets.UTF_8).lines().toList()) {
            var fields = line.split("\t");
            if (fields.length != 5 || additions.put(fields[0], fields) != null)
                throw new IllegalStateException("Invalid legacy style: " + line);
        }
        for (var row : db.queryForList("select external_id,name,description from style_library where is_public=true")) {
            var name = (String) row.get("name");
            var parts = additions.remove(name);
            if (parts == null) throw new IllegalStateException("未匹配旧画风：" + name);
            var rules = new Rules(row.get("description") + " " + parts[1], parts[2], parts[3], parts[4]);
            db.update("update style_library set family_code=external_id,active_name=name,art_rules=? where external_id=?",
                json.writeValueAsString(rules), row.get("external_id"));
        }
        if (!additions.isEmpty()) throw new IllegalStateException("缺少旧画风：" + additions.keySet());
        int order = 139;
        try (var stream = new ClassPathResource("art-styles/toonflow-adapted-1.json").getInputStream()) {
            for (var item : json.readValue(stream, Seed[].class)) {
                var category = switch (item.category) {
                    case "二维动画" -> "2D风格";
                    case "三维风格" -> "3D风格";
                    case "真人写实" -> "真人风格";
                    default -> item.category;
                };
                var url = "/api/style-library/v2/images/" + item.code;
                db.update("""
                    insert into style_library(external_id,family_code,name,active_name,category,description,art_rules,
                        source_image_url,storage_path,image_url,is_public,sort_order,created_at,updated_at)
                    values(?,?,?,?,?,?,?,?,'',?,true,?,now(),now())
                    """, item.code, item.code, item.name, item.name, category, item.description,
                    json.writeValueAsString(new Rules(item.common, item.character, item.scene, item.prop)), url, url, ++order);
            }
        }
    }
}

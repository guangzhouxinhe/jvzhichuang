import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Properties;

/** Read-only probe using deployed libraries; does not start Spring or any workers. */
public final class ArkInventoryProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].equals("inventory")) {
            throw new IllegalArgumentException("Only inventory is supported");
        }
        Object client = client();
        Class<?> clientType = client.getClass();
        Class<?> mapperType = Class.forName("com.fasterxml.jackson.databind.ObjectMapper");
        Object mapper = mapperType.getConstructor().newInstance();
        var properties = properties();
        String project = value(properties, "ARK_ASSET_PROJECT_NAME", "default");
        var projects = new LinkedHashSet<String>();
        projects.add(project);
        for (String name : value(properties, "ARK_ASSET_PROJECT_NAMES", "").split(",")) {
            if (!name.isBlank()) projects.add(name.trim());
        }
        var output = new ArrayList<Map<String, Object>>();
        try {
            for (String name : projects) {
                for (String kind : new String[]{"Assets", "Groups"}) {
                    var items = (Iterable<?>) clientType.getMethod("list" + kind, String.class)
                            .invoke(client, name);
                    int count = 0;
                    for (Object item : items) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> full = (Map<String, Object>) mapperType
                                .getMethod("convertValue", Object.class, Class.class)
                                .invoke(mapper, item, Map.class);
                        var row = new LinkedHashMap<String, Object>();
                        row.put("project", name);
                        row.put("kind", kind);
                        // Never output source URLs, provider credentials or arbitrary response fields.
                        for (String field : new String[]{"Id", "Name", "Status", "GroupId",
                                "GroupType", "AssetType", "CreateTime", "LastInferenceTime"}) {
                            if (full.containsKey(field)) row.put(field, full.get(field));
                        }
                        output.add(row);
                        count++;
                    }
                    System.out.println("INVENTORY_COUNT " + name + " " + kind + " " + count);
                }
            }
            System.out.println(mapperType.getMethod("writeValueAsString", Object.class).invoke(mapper, output));
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            System.err.println("INVENTORY_FAILED " + cause.getClass().getSimpleName());
            System.exit(2);
        }
    }

    private static Properties properties() throws Exception {
        var properties = new Properties();
        try (var input = Files.newInputStream(Path.of("/opt/antv/current/backend/application.properties"))) {
            properties.load(input);
        }
        return properties;
    }

    static Object client() throws Exception {
        var properties = properties();
        Class<?> mapperType = Class.forName("com.fasterxml.jackson.databind.ObjectMapper");
        Object mapper = mapperType.getConstructor().newInstance();
        Class<?> clientType = Class.forName("com.antshorttv.avatar.ArkAssetClient");
        String project = value(properties, "ARK_ASSET_PROJECT_NAME", "default");
        return clientType.getConstructor(mapperType, String.class, String.class,
                String.class, String.class, String.class).newInstance(mapper,
                value(properties, "ARK_ASSET_ACCESS_KEY", ""),
                value(properties, "ARK_ASSET_SECRET_KEY", ""),
                value(properties, "ARK_ASSET_REGION", "cn-beijing"), project,
                value(properties, "ARK_ASSET_ENDPOINT", "https://ark.cn-beijing.volcengineapi.com"));
    }

    private static String value(Properties properties, String key, String fallback) {
        String value = System.getenv(key);
        return value != null ? value : properties.getProperty(key, fallback);
    }
}

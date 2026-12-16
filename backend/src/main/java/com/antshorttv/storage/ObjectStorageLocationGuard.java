package com.antshorttv.storage;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
class ObjectStorageLocationGuard {
    private final JdbcTemplate jdbc;
    private final ObjectStorageProperties properties;
    private final String confirmedProfile;

    ObjectStorageLocationGuard(JdbcTemplate jdbc, ObjectStorageProperties properties,
        @Value("${object-storage.confirmed-profile:}") String confirmedProfile) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.confirmedProfile = confirmedProfile;
    }

    @PostConstruct
    void verify() {
        String current = properties.profileIdentity();
        var saved = jdbc.queryForList("select profile from object_storage_location_pin where id=1", String.class);
        if (saved.isEmpty()) {
            if (!current.equals(confirmedProfile)) {
                throw new IllegalStateException("COS startup requires a confirmed baseline for the original bucket and region (OBJECT_STORAGE_CONFIRMED_PROFILE).");
            }
            try {
                jdbc.update("insert into object_storage_location_pin (id,profile) values (1,?)", current);
                return;
            } catch (DuplicateKeyException ignored) {
                saved = jdbc.queryForList("select profile from object_storage_location_pin where id=1", String.class);
            }
        }
        if (saved.size() != 1 || !current.equals(saved.get(0))) {
            throw new IllegalStateException("COS bucket/region does not match the database baseline. Restore the original configuration before starting.");
        }
    }
}

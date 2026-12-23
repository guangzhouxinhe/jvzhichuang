package com.antshorttv.style;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class StyleRevisions {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final StyleLibraryImageStorage images;
    private final StyleLibraryService library;

    public StyleRevisions(JdbcTemplate db, ObjectMapper json, StyleLibraryImageStorage images, StyleLibraryService library) {
        this.db = db;
        this.json = json;
        this.images = images;
        this.library = library;
    }

    record Rules(String common, String character, String scene, String prop) {}
    record Revision(long id, String family, int sort, AssetArtStyleService.Style style) {}
    record Detail(String common, String character, String scene, String prop, long projectCount) {}

    Revision find(String code, boolean historical) {
        return db.query("""
            select id, family_code, sort_order, external_id, name, category, description, art_rules
            from style_library where external_id=? and art_rules is not null
            """ + (historical ? "" : " and is_public=true"), (rs, i) -> {
            try {
                var r = json.readValue(rs.getString("art_rules"), Rules.class);
                var style = new AssetArtStyleService.Style(rs.getString("external_id"), rs.getString("name"),
                    rs.getString("category"), rs.getString("description"), r.common, r.character, r.scene, r.prop);
                return new Revision(rs.getLong("id"), rs.getString("family_code"), rs.getInt("sort_order"), style);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("画风规则损坏", e);
            }
        }, code).stream().findFirst().orElseThrow(StyleRevisions::stale);
    }

    Detail detail(String code) {
        var current = find(code, false);
        var style = current.style;
        long count = db.queryForObject("""
            select count(*) from project p where p.deleted_at is null and exists (
              select 1 from style_library s where s.family_code=? and
                ((p.visual_style_version='V2' and p.visual_style_code=s.external_id)
                 or (p.visual_style_version='V1' and p.visual_style=s.name and s.external_id=s.family_code
                     and s.image_url like '/style-library/public/%')))
            """, Long.class, current.family);
        return new Detail(style.common(), style.character(), style.scene(), style.prop(), count);
    }

    @Transactional
    public void retire(String code) {
        if (db.update("""
            update style_library set is_public=false,active_name=null,updated_at=now()
            where external_id=? and is_public=true and art_rules is not null
            """, code) != 1) throw stale();
    }

    @Transactional
    public StyleLibraryResponse save(String previous, String name, String category, String description,
                                     Rules input, MultipartFile poster) {
        name = required(name, 120);
        category = required(category, 64);
        if ("全部".equals(category) || description.length() > 2000) throw invalid("分类或简介不合法。");
        var rules = new Rules(required(input.common, 3000), required(input.character, 3000),
            required(input.scene, 3000), required(input.prop, 3000));
        String encoded;
        try {
            encoded = json.writeValueAsString(rules);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        String code = UUID.randomUUID().toString();
        var existing = previous == null ? null : find(previous, false);
        var old = existing == null ? null : library.detail(existing.id);
        if (old == null && poster == null) throw invalid("请上传风格海报。");
        if (db.queryForObject("select count(*) from style_library where active_name=? and id<>?",
                Long.class, name, existing == null ? 0L : existing.id) > 0)
            throw invalid("风格名称已存在。");
        var image = poster == null
            ? new StyleLibraryImageStorage.Poster(old.imageUrl(), old.storagePath(), old.imageWidth(), old.imageHeight())
            : images.poster(code, poster);
        if (existing != null) retire(previous);
        try {
            db.update("""
                insert into style_library(external_id,family_code,name,active_name,category,description,art_rules,
                  source_image_url,storage_path,image_url,image_width,image_height,is_public,sort_order,created_at,updated_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,true,?,now(),now())
                """, code, existing == null ? code : existing.family, name, name, category, description.strip(), encoded,
                image.url(), image.path(), image.url(), image.width(), image.height(), existing == null ? 0 : existing.sort);
        } catch (DuplicateKeyException e) {
            throw invalid("风格名称已存在。");
        }
        return library.detail(find(code, false).id);
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw invalid("请检查风格名称、分类和四段提示词。");
        return value.strip();
    }

    private static BusinessException stale() {
        return invalid("画风不存在或已被其他管理员修改，请刷新后重新选择。");
    }
    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }
}

package com.antshorttv.aiimage;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.script.AssetVisualVariantService;
import com.antshorttv.security.TenantContext;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetImageBatchService {
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.AssetGenerationSpecService generationSpecs;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.PropProductionService propProduction;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.AssetNormalizationGuard normalizationGuard;
    private static final Set<String> ASSET_TYPES = Set.of("CHARACTER", "SCENE", "PROP");
    private static final Set<String> MODES = Set.of("PRIMARY", "ALL");
    private static final Set<String> ASPECT_RATIOS = Set.of("1:1", "3:4", "4:3", "9:16", "16:9");

    private final ProjectPermissionGuard permissionGuard;
    private final JdbcTemplate jdbc;
    private final AssetVisualVariantService variantService;
    private final AiImageTaskService imageTaskService;

    AssetImageBatchService(
        ProjectPermissionGuard permissionGuard,
        JdbcTemplate jdbc,
        AssetVisualVariantService variantService,
        AiImageTaskService imageTaskService
    ) {
        this.permissionGuard = permissionGuard;
        this.jdbc = jdbc;
        this.variantService = variantService;
        this.imageTaskService = imageTaskService;
    }

    AssetImageBatchPreflightResponse preflight(
        Long tenantId, Long projectId, AssetImageBatchRequest request
    ) {
        permissionGuard.require(tenantId, projectId, "ELEMENT:VIEW");
        BatchPlan plan = plan(tenantId, projectId, request, false);
        return preflightResponse(request, plan);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    AssetImageBatchResponse create(
        Long tenantId, Long projectId, AssetImageBatchRequest request, String requestedIdempotencyKey
    ) {
        return create(tenantId, projectId, request, requestedIdempotencyKey, null);
    }

    @Transactional
    AssetImageBatchResponse retryFailed(
        Long tenantId, Long projectId, Long batchId, String requestedIdempotencyKey
    ) {
        permissionGuard.require(tenantId, projectId, "AI_IMAGE_TASK:CREATE");
        AssetImageBatchResponse source = getInternal(tenantId, projectId, batchId);
        if ("STORYBOARD".equals(source.mode())) throw invalid("请回到当前分镜，重新选择缺图资产后生成。");
        if (!Set.of("FAILED", "COMPLETED_WITH_FAILURES").contains(source.status())) {
            throw invalid("批次尚未结束或没有失败项。");
        }
        List<Long> variantIds = failedVariantIds(source.items());
        if (variantIds.isEmpty()) throw invalid("批次没有可重试的失败形态。");
        List<Long> assetIds = source.items().stream()
            .filter(item -> variantIds.contains(item.variantId()))
            .map(AssetImageBatchItemResponse::assetId).distinct().toList();
        AssetImageBatchRequest request = new AssetImageBatchRequest(
            source.assetType(), assetIds, source.mode(), source.modelId(),
            source.aspectRatio(), source.imageCount(), null, null, null, source.gptOptions());
        return create(tenantId, projectId, request, requestedIdempotencyKey, Set.copyOf(variantIds));
    }

    static List<Long> failedVariantIds(List<AssetImageBatchItemResponse> items) {
        return items.stream().filter(item -> "FAILED".equals(item.status())
                || "SKIPPED".equals(item.status()) && "DEPENDENT".equals(item.stage())
                    && "主形象生成失败".equals(item.errorMessage()))
            .map(AssetImageBatchItemResponse::variantId).filter(java.util.Objects::nonNull)
            .distinct().toList();
    }

    private AssetImageBatchResponse create(
        Long tenantId, Long projectId, AssetImageBatchRequest request,
        String requestedIdempotencyKey, Set<Long> retryVariantIds
    ) {
        TenantContext context = permissionGuard.require(tenantId, projectId, "AI_IMAGE_TASK:CREATE");
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        String idempotencyKey = valueOrUuid(requestedIdempotencyKey);
        List<Long> existing = jdbc.queryForList("""
            select id from asset_image_batch
             where tenant_id = ? and project_id = ? and idempotency_key = ?
             limit 1
            """, Long.class, tenantId, projectId, idempotencyKey);
        if (!existing.isEmpty()) return getInternal(tenantId, projectId, existing.get(0));

        if (request.storyboardId() != null && request.confirmedChoices() == null) {
            throw invalid("请先确认本次要生成的分镜资产图。");
        }
        BatchPlan plan = plan(tenantId, projectId, request, true);
        if (retryVariantIds != null) {
            plan = new BatchPlan(plan.selectedAssets(), plan.candidates().stream()
                .filter(item -> retryVariantIds.contains(item.variantId())).toList());
        }
        if (plan.plannedTasks() == 0 && (request.storyboardId() == null
            || plan.candidates().stream().noneMatch(candidate -> !candidate.createDefault()))) {
            throw invalid("所选资产没有可生成的视觉形象。");
        }
        LocalDateTime now = LocalDateTime.now();
        String creationToken = UUID.randomUUID().toString();
        BatchInsert batchInsert = insertBatch(
            tenantId, projectId, request, idempotencyKey, creationToken, context.userId(), now);
        Long batchId = batchInsert.batchId();
        if (!batchInsert.owner()) return getInternal(tenantId, projectId, batchId);

        List<PersistedCandidate> persisted = new ArrayList<>();
        for (Candidate candidate : plan.candidates()) {
            Candidate actual = candidate;
            if (candidate.createDefault()) {
                if (request.storyboardId() != null && !"PENDING".equals(candidate.classification())) continue;
                AssetVisualVariantService.VariantResponse created = variantService.create(
                    tenantId, projectId, request.assetType(), candidate.assetId(), context.userId(),
                    new AssetVisualVariantService.VariantCommand(
                        "默认形象", null, candidate.prompt(), "BATCH_DEFAULT", "NOT_STARTED",
                        null, null, true));
                actual = candidate.withVariant(created.id(), created.name());
            }
            Long itemId = insertItem(batchId, tenantId, projectId, actual, now);
            persisted.add(new PersistedCandidate(itemId, actual));
            if (request.storyboardId() != null && actual.primary() && "PENDING".equals(actual.classification())) {
                for (var choice : plan.choices()) {
                    if (!actual.assetId().equals(choice.assetId())
                        || choice.variantId() != null && !actual.variantId().equals(choice.variantId())) continue;
                    if (!"PENDING".equals(choice.status())) continue;
                    jdbc.update("""
                        update storyboard_asset_reference set variant_id = ?, resolution_status = 'ASSET_PENDING', updated_at = now()
                         where id = ? and tenant_id = ? and project_id = ? and storyboard_id = ?
                           and asset_type = ? and asset_id = ? and variant_id is null and retired_at is null
                        """, actual.variantId(), choice.referenceId(), tenantId, projectId, request.storyboardId(),
                        request.assetType(), actual.assetId());
                }
            }
        }

        Map<Long, Long> primaryItems = new HashMap<>();
        for (PersistedCandidate item : persisted) {
            if (item.candidate().primary()) primaryItems.put(item.candidate().assetId(), item.itemId());
        }
        for (PersistedCandidate item : persisted) {
            if ("WAITING_DEPENDENCY".equals(persistedStatus(item.candidate().classification()))) {
                Long dependencyId = primaryItems.get(item.candidate().assetId());
                if (dependencyId == null) {
                    jdbc.update("""
                        update asset_image_batch_item
                           set status = 'SKIPPED', error_message = '主形象不在本次批次中', updated_at = now()
                         where id = ?
                        """, item.itemId());
                } else {
                    jdbc.update("""
                        update asset_image_batch_item
                           set dependency_item_id = ?, updated_at = now()
                         where id = ?
                        """, dependencyId, item.itemId());
                }
            }
        }
        return getInternal(tenantId, projectId, batchId);
    }

    AssetImageBatchResponse get(Long tenantId, Long projectId, Long batchId) {
        permissionGuard.require(tenantId, projectId, "AI_IMAGE_TASK:VIEW");
        return getInternal(tenantId, projectId, batchId);
    }

    AssetImageBatchResponse getCreated(Long tenantId, Long projectId, Long batchId) {
        return getInternal(tenantId, projectId, batchId);
    }

    public List<com.antshorttv.points.AiPointEstimatePlan> pointEstimateRequest(
        Long tenantId, Long projectId, com.fasterxml.jackson.databind.JsonNode input
    ) {
        return pointEstimates(tenantId, projectId, new com.fasterxml.jackson.databind.ObjectMapper()
            .convertValue(input, AssetImageBatchRequest.class));
    }

    public List<com.antshorttv.points.AiPointEstimatePlan> pointEstimates(
        Long tenantId, Long projectId, AssetImageBatchRequest request
    ) {
        permissionGuard.require(tenantId, projectId, "AI_IMAGE_TASK:CREATE");
        return estimatePlan(tenantId, projectId, request, null);
    }

    public List<com.antshorttv.points.AiPointEstimatePlan> pointEstimatesRetry(Long tenantId, Long projectId, Long batchId) {
        permissionGuard.require(tenantId, projectId, "AI_IMAGE_TASK:CREATE");
        var source = getInternal(tenantId, projectId, batchId);
        if ("STORYBOARD".equals(source.mode())) throw invalid("请回到当前分镜，重新选择缺图资产后生成。");
        var variants = failedVariantIds(source.items());
        var assets = source.items().stream().filter(item -> variants.contains(item.variantId()))
            .map(AssetImageBatchItemResponse::assetId).distinct().toList();
        if (assets.isEmpty()) return List.of();
        return estimatePlan(tenantId, projectId, new AssetImageBatchRequest(source.assetType(), assets,
            source.mode(), source.modelId(), source.aspectRatio(), source.imageCount(), null, null, null, source.gptOptions()), variants);
    }

    private List<com.antshorttv.points.AiPointEstimatePlan> estimatePlan(
        Long tenantId, Long projectId, AssetImageBatchRequest request, List<Long> onlyVariants
    ) {
        var planned = plan(tenantId, projectId, request, false);
        return planned.candidates().stream()
            .filter(item -> Set.of("PENDING", "WAITING_DEPENDENCY").contains(item.classification()))
            .filter(item -> onlyVariants == null || onlyVariants.contains(item.variantId()))
            .map(item -> imageTaskService.pointEstimateBatch(tenantId, projectId, request.modelId(),
                (generationSpecs == null ? new com.antshorttv.script.AssetGenerationSpecService.Spec(null,null,null) :
                    generationSpecs.read(tenantId, projectId, item.variantId() == null ? request.assetType() : "VISUAL_VARIANT",
                        item.variantId() == null ? item.assetId() : item.variantId())).ratio(request.aspectRatio()), request.imageCount(), item.variantName(), request.gptOptions())).toList();
    }

    private BatchPlan plan(Long tenantId, Long projectId, AssetImageBatchRequest request, boolean lockReferences) {
        validate(request);
        imageTaskService.validateBatchModel(tenantId, projectId, request.modelId()).options(request.gptOptions());
        boolean storyboardScoped = request.storyboardId() != null;
        List<StoryboardTarget> targets = storyboardScoped ? storyboardTargets(tenantId, projectId, request, lockReferences) : List.of();
        List<Long> requestedIds = storyboardScoped
            ? targets.stream().filter(target -> target.blocked() == null).map(StoryboardTarget::assetId).distinct().toList()
            : request.assetIds();
        if (!storyboardScoped && "PROP".equals(request.assetType()) && propProduction != null) {
            // Validate original IDs before translating, including scene items which are skipped.
            Long valid = jdbc.queryForObject("select count(*) from prop_asset where tenant_id=? and project_id=? and deleted_at is null and id in ("
                + placeholders(requestedIds.size()) + ")",Long.class,queryArguments(tenantId,projectId,requestedIds));
            if (valid == null || valid != requestedIds.size()) throw invalid("只能选择当前项目中的有效资产。");
            requestedIds = propProduction.productionIds(tenantId,projectId,requestedIds);
            if (requestedIds.isEmpty()) return new BatchPlan(0,List.of());
        }
        if (requestedIds.isEmpty()) return storyboardPlan(request, targets, List.of());
        String table = assetTable(request.assetType());
        List<AssetRef> assets = jdbc.query("""
            select id, name, prompt from %s
             where tenant_id = ? and project_id = ? and deleted_at is null
               and id in (%s)
             order by id
            """.formatted(table, placeholders(requestedIds.size())),
            (rs, rowNum) -> new AssetRef(rs.getLong("id"), rs.getString("name"), rs.getString("prompt")),
            queryArguments(tenantId, projectId, requestedIds));
        if (!storyboardScoped && assets.size() != requestedIds.size()) {
            throw invalid("只能选择当前项目中的有效资产。");
        }

        List<VariantRef> variants = jdbc.query("""
            select id, asset_id, name, prompt, generation_status, is_primary,
                   current_image_result_id, current_image_url
              from asset_visual_variant
             where tenant_id = ? and project_id = ? and asset_type = ? and deleted_at is null
               and asset_id in (%s)
             order by asset_id, is_primary desc, id
            """.formatted(placeholders(requestedIds.size())),
            (rs, rowNum) -> new VariantRef(
                rs.getLong("id"), rs.getLong("asset_id"), rs.getString("name"),
                rs.getString("prompt"), rs.getString("generation_status"),
                rs.getBoolean("is_primary"), rs.getObject("current_image_result_id", Long.class),
                rs.getString("current_image_url")),
            queryArguments(tenantId, projectId, request.assetType(), requestedIds));
        Set<Long> queued = storyboardScoped && !variants.isEmpty() ? new HashSet<>(jdbc.queryForList("""
            select variant_id from asset_image_batch_item
             where tenant_id=? and project_id=? and status in ('PENDING','WAITING_DEPENDENCY','DISPATCHING','RUNNING')
               and variant_id in (%s)
            """.formatted(placeholders(variants.size())), Long.class,
            queryArguments(tenantId, projectId, variants.stream().map(VariantRef::id).toList()))) : Set.of();

        Map<Long, List<VariantRef>> byAsset = new LinkedHashMap<>();
        variants.forEach(variant -> byAsset.computeIfAbsent(variant.assetId(), ignored -> new ArrayList<>()).add(variant));
        List<Candidate> candidates = new ArrayList<>();
        for (AssetRef asset : assets) {
            List<VariantRef> assetVariants = new ArrayList<>(byAsset.getOrDefault(asset.id(), List.of()));
            boolean hasPrimary = assetVariants.stream().anyMatch(VariantRef::primary);
            if (!hasPrimary) {
                assetVariants.add(0, new VariantRef(
                    null, asset.id(), "默认形象", null, "NOT_STARTED", true, null, null));
            }
            boolean primaryUsable = assetVariants.stream().anyMatch(variant ->
                variant.primary() && "COMPLETED".equals(variant.status())
                    && notBlank(variant.imageUrl()));
            List<Candidate> assetCandidates = new ArrayList<>();
            for (VariantRef variant : assetVariants) {
                if ("PRIMARY".equals(request.mode()) && !variant.primary()) continue;
                String prompt = variant.primary() ? asset.prompt() : variant.prompt();
                String classification = storyboardScoped && (variant.resultId() != null || notBlank(variant.imageUrl()))
                    ? "SKIPPED_COMPLETED" : storyboardScoped && variant.id() != null && queued.contains(variant.id())
                    ? "SKIPPED_GENERATING" : classify(
                    variant.status(), prompt, variant.primary(), request.assetType(), primaryUsable);
                assetCandidates.add(new Candidate(
                    request.assetType(), asset.id(), variant.id(), variant.name(), prompt, variant.primary(),
                    variant.id() == null, classification));
            }
            String primaryClassification = assetCandidates.stream()
                .filter(Candidate::primary)
                .map(Candidate::classification)
                .findFirst()
                .orElse("SKIPPED_PRIMARY_UNAVAILABLE");
            for (Candidate candidate : assetCandidates) {
                candidates.add(candidate.withClassification(
                    resolveDependencyClassification(
                        candidate.classification(), primaryClassification)));
            }
        }
        return storyboardScoped ? storyboardPlan(request, targets, candidates) : new BatchPlan(assets.size(), List.copyOf(candidates));
    }

    private List<StoryboardTarget> storyboardTargets(Long tenantId, Long projectId, AssetImageBatchRequest request, boolean lockReferences) {
        permissionGuard.require(tenantId, projectId, "STORYBOARD:VIEW");
        List<StoryboardTarget> targets = jdbc.query("""
            select r.id, r.asset_id, r.variant_id, r.resolution_status, s.episode_id
              from storyboard_asset_reference r join storyboard s
                on s.id=r.storyboard_id and s.tenant_id=r.tenant_id and s.project_id=r.project_id
             where r.tenant_id=? and r.project_id=? and r.storyboard_id=? and r.asset_type=?
               and r.retired_at is null and s.deleted_at is null and r.id in (%s)
             order by r.sort_order, r.id
            %s
            """.formatted(placeholders(request.referenceIds().size()), lockReferences ? "for update" : ""), (rs, row) -> {
                Long assetId = rs.getObject("asset_id", Long.class);
                Long variantId = rs.getObject("variant_id", Long.class);
                String status = rs.getString("resolution_status");
                String blocked = assetId == null || "UNRESOLVED".equals(status) ? "UNBOUND"
                    : "SCENE_INCLUDED".equals(status) ? "SCENE_INCLUDED" : null;
                return new StoryboardTarget(rs.getLong("id"), assetId, variantId,
                    rs.getObject("episode_id", Long.class), blocked);
            }, queryArguments(tenantId, projectId, request.storyboardId(), request.assetType(), request.referenceIds()));
        if (targets.size() != request.referenceIds().size()) throw invalid("当前分镜的素材绑定已变化，请刷新后重试。");
        if (!"PROP".equals(request.assetType()) || propProduction == null) return targets;
        return targets.stream().map(target -> {
            if (target.blocked() != null) return target;
            var resolved = propProduction.target(tenantId, projectId, target.assetId(), target.variantId(), target.episodeId());
            return new StoryboardTarget(target.referenceId(), resolved.assetId(), resolved.variantId(), target.episodeId(),
                resolved.scene() ? "SCENE_INCLUDED" : resolved.unresolved() ? "UNBOUND" : null);
        }).toList();
    }

    private BatchPlan storyboardPlan(AssetImageBatchRequest request, List<StoryboardTarget> targets, List<Candidate> candidates) {
        Set<Candidate> selected = new java.util.LinkedHashSet<>();
        List<StoryboardImageBatchChoice> choices = new ArrayList<>();
        for (StoryboardTarget target : targets) {
            Candidate candidate = target.blocked() == null ? candidates.stream()
                .filter(item -> item.assetId().equals(target.assetId()))
                .filter(item -> target.variantId() == null ? item.primary() : target.variantId().equals(item.variantId()))
                .findFirst().orElse(null) : null;
            if (candidate != null) selected.add(candidate);
            Candidate primary = candidate != null && "WAITING_DEPENDENCY".equals(candidate.classification())
                ? candidates.stream().filter(item -> item.primary() && item.assetId().equals(target.assetId())).findFirst().orElseThrow()
                : null;
            choices.add(new StoryboardImageBatchChoice(target.referenceId(), target.assetId(),
                candidate == null ? target.variantId() : candidate.variantId(), candidate == null ? null : candidate.variantName(),
                candidate == null ? target.blocked() == null ? "UNAVAILABLE" : target.blocked() : candidate.classification(),
                primary == null ? null : primary.variantId(), primary == null ? null : primary.variantName()));
        }
        if (request.confirmedChoices() != null) {
            Map<Long, StoryboardImageBatchChoice> current = new HashMap<>();
            choices.forEach(choice -> current.put(choice.referenceId(), choice));
            if (request.confirmedChoices().size() != choices.size() || request.confirmedChoices().stream().anyMatch(choice -> {
                var actual = choice == null ? null : current.remove(choice.referenceId());
                return actual == null || !("PENDING".equals(choice.status()) || "WAITING_DEPENDENCY".equals(choice.status()))
                    || !("PENDING".equals(actual.status()) || "WAITING_DEPENDENCY".equals(actual.status()) || actual.status().startsWith("SKIPPED_"))
                    || !java.util.Objects.equals(choice.assetId(), actual.assetId())
                    || !java.util.Objects.equals(choice.variantId(), actual.variantId())
                    || "WAITING_DEPENDENCY".equals(actual.status()) && (!"WAITING_DEPENDENCY".equals(choice.status())
                        || !java.util.Objects.equals(choice.primaryVariantId(), actual.primaryVariantId()));
            })) throw invalid("所选形态或主形象已变化，请重新勾选确认。");
        }
        Set<Long> prerequisites = new HashSet<>();
        selected.stream().filter(item -> "WAITING_DEPENDENCY".equals(item.classification()))
            .forEach(item -> prerequisites.add(item.assetId()));
        candidates.stream().filter(item -> item.primary() && prerequisites.contains(item.assetId()))
            .forEach(selected::add);
        return new BatchPlan((int) selected.stream().map(Candidate::assetId).distinct().count(), List.copyOf(selected), choices);
    }

    static String classify(
        String generationStatus, String prompt, boolean primary, String assetType, boolean primaryUsable
    ) {
        if (!notBlank(prompt)) return "SKIPPED_MISSING_PROMPT";
        if ("COMPLETED".equals(generationStatus)) return "SKIPPED_COMPLETED";
        if ("GENERATING".equals(generationStatus)) return "SKIPPED_GENERATING";
        if (!Set.of("NOT_STARTED", "NOT_GENERATED", "FAILED").contains(generationStatus)) {
            return "SKIPPED_OTHER";
        }
        if ("CHARACTER".equals(assetType) && !primary && !primaryUsable) {
            return "WAITING_DEPENDENCY";
        }
        return "PENDING";
    }

    static String batchStatus(int pending, int running, int succeeded, int failed, int skipped) {
        if (running > 0) return "RUNNING";
        if (pending > 0) return "PENDING";
        if (failed > 0 && succeeded == 0) return "FAILED";
        if (failed > 0) return "COMPLETED_WITH_FAILURES";
        return "SUCCEEDED";
    }

    static String resolveDependencyClassification(
        String classification, String primaryClassification
    ) {
        return "WAITING_DEPENDENCY".equals(classification)
            && !"PENDING".equals(primaryClassification)
            ? "SKIPPED_PRIMARY_UNAVAILABLE"
            : classification;
    }

    private AssetImageBatchPreflightResponse preflightResponse(
        AssetImageBatchRequest request, BatchPlan plan
    ) {
        int planned = plan.plannedTasks();
        return new AssetImageBatchPreflightResponse(
            request.assetType(), request.mode(), plan.selectedAssets(), planned,
            plan.count("WAITING_DEPENDENCY"), plan.count("SKIPPED_COMPLETED"),
            plan.count("SKIPPED_GENERATING"), plan.count("SKIPPED_MISSING_PROMPT"),
            plan.count("SKIPPED_PRIMARY_UNAVAILABLE") + plan.count("SKIPPED_OTHER"),
            planned * request.imageCount(), plan.choices());
    }

    private BatchInsert insertBatch(
        Long tenantId, Long projectId, AssetImageBatchRequest request,
        String idempotencyKey, String creationToken, Long userId, LocalDateTime now
    ) {
        var model = imageTaskService.validateBatchModel(tenantId, projectId, request.modelId());
        var options = model.options(request.gptOptions());
        jdbc.update("""
            insert into asset_image_batch
              (tenant_id, project_id, asset_type, generation_mode, model_id, aspect_ratio,
               image_count, gpt_resolution, gpt_quality, status, idempotency_key, creation_token, created_by, created_at, updated_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?, ?)
            on duplicate key update id = id
        """, tenantId, projectId, request.assetType(), request.storyboardId() == null ? request.mode() : "STORYBOARD",
            options == null ? request.modelId() : model.modelId(), request.aspectRatio(), request.imageCount(),
            options == null ? null : options.resolution(), options == null ? null : options.quality(),
            idempotencyKey, creationToken, userId, now, now);
        Map<String, Object> row = jdbc.queryForMap("""
            select id, creation_token from asset_image_batch
             where tenant_id = ? and project_id = ? and idempotency_key = ?
            """, tenantId, projectId, idempotencyKey);
        return new BatchInsert(
            number(row.get("id")), creationToken.equals(text(row.get("creation_token"))));
    }

    private Long insertItem(
        Long batchId, Long tenantId, Long projectId, Candidate candidate, LocalDateTime now
    ) {
        String status = persistedStatus(candidate.classification());
        String error = skippedMessage(candidate.classification());
        String stage = candidate.primary() ? "PRIMARY"
            : "WAITING_DEPENDENCY".equals(status) ? "DEPENDENT" : "DIRECT";
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                insert into asset_image_batch_item
                  (batch_id, tenant_id, project_id, asset_type, asset_id, variant_id,
                   variant_name, stage, status, error_message, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setObject(1, batchId);
            statement.setObject(2, tenantId);
            statement.setObject(3, projectId);
            statement.setString(4, candidate.assetType());
            statement.setObject(5, candidate.assetId());
            statement.setObject(6, candidate.variantId());
            statement.setString(7, candidate.variantName());
            statement.setString(8, stage);
            statement.setString(9, status);
            statement.setString(10, error);
            statement.setObject(11, now);
            statement.setObject(12, now);
            return statement;
        }, key);
        return key.getKey().longValue();
    }

    private AssetImageBatchResponse getInternal(Long tenantId, Long projectId, Long batchId) {
        List<Map<String, Object>> batches = jdbc.queryForList("""
            select * from asset_image_batch
             where id = ? and tenant_id = ? and project_id = ?
            """, batchId, tenantId, projectId);
        if (batches.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "资产图批次不存在。");
        Map<String, Object> batch = batches.get(0);
        List<AssetImageBatchItemResponse> items = jdbc.query("""
            select id, asset_id, variant_id, variant_name, stage, status,
                   dependency_item_id, task_id, error_message
              from asset_image_batch_item
             where batch_id = ? and tenant_id = ? and project_id = ? order by id
            """, (rs, rowNum) -> new AssetImageBatchItemResponse(
                rs.getLong("id"), rs.getLong("asset_id"), rs.getLong("variant_id"),
                rs.getString("variant_name"), rs.getString("stage"), rs.getString("status"),
                rs.getObject("dependency_item_id", Long.class), rs.getObject("task_id", Long.class),
                rs.getString("error_message")), batchId, tenantId, projectId);
        int pending = count(items, "PENDING") + count(items, "WAITING_DEPENDENCY");
        int running = count(items, "RUNNING") + count(items, "DISPATCHING");
        int succeeded = count(items, "SUCCEEDED");
        int failed = count(items, "FAILED");
        int skipped = count(items, "SKIPPED");
        String status = batchStatus(pending, running, succeeded, failed, skipped);
        return new AssetImageBatchResponse(
            batchId, projectId, text(batch.get("asset_type")), text(batch.get("generation_mode")),
            status, items.size(), pending, running, succeeded, failed, skipped,
            number(batch.get("model_id")), text(batch.get("aspect_ratio")),
            ((Number) batch.get("image_count")).intValue(), GptImageOptions.fromBatch(batch), items,
            localDateTime(batch.get("created_at")));
    }

    private void validate(AssetImageBatchRequest request) {
        if (request == null || request.assetType() == null || !ASSET_TYPES.contains(request.assetType())) throw invalid("请选择资产类型。");
        if (request.mode() == null || !MODES.contains(request.mode())) throw invalid("请选择资产图生成范围。");
        if (request.storyboardId() != null && (request.storyboardId() <= 0 || !"ALL".equals(request.mode()) || request.assetIds() != null)) {
            throw invalid("分镜资产图只能按当前分镜的素材绑定选择。");
        }
        if (request.storyboardId() == null && (request.referenceIds() != null || request.confirmedChoices() != null)) throw invalid("请选择当前分镜。");
        if (request.storyboardId() != null && (!"ASSET".equals(request.aspectRatio()) || !Integer.valueOf(1).equals(request.imageCount()))) {
            throw invalid("分镜补图按资产比例生成，每个形态 1 张。");
        }
        List<Long> ids = request.storyboardId() == null ? request.assetIds() : request.referenceIds();
        if (ids == null || ids.isEmpty() || ids.size() > 500 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw invalid("请选择有效的资产或分镜素材绑定。");
        }
        if (new HashSet<>(ids).size() != ids.size()) throw invalid("资产或素材绑定不能重复选择。");
        if (request.aspectRatio() == null || !("ASSET".equals(request.aspectRatio()) || ASPECT_RATIOS.contains(request.aspectRatio()))) throw invalid("请选择图片比例。");
        if (request.imageCount() == null || !Set.of(1, 2, 4).contains(request.imageCount())) {
            throw invalid("每个形象只能生成 1、2 或 4 张图片。");
        }
    }

    private static String assetTable(String assetType) {
        return switch (assetType) {
            case "CHARACTER" -> "character_asset";
            case "SCENE" -> "scene_asset";
            case "PROP" -> "prop_asset";
            default -> throw invalid("请选择资产类型。");
        };
    }

    private static String persistedStatus(String classification) {
        return classification.startsWith("SKIPPED_") ? "SKIPPED" : classification;
    }

    private static String skippedMessage(String classification) {
        return switch (classification) {
            case "SKIPPED_COMPLETED" -> "已生成完成";
            case "SKIPPED_GENERATING" -> "正在生成";
            case "SKIPPED_MISSING_PROMPT" -> "缺少生成提示词";
            case "SKIPPED_PRIMARY_UNAVAILABLE" -> "主形象无法生成";
            case "SKIPPED_OTHER" -> "当前状态不可生成";
            default -> null;
        };
    }

    private static int count(List<AssetImageBatchItemResponse> items, String status) {
        return (int) items.stream().filter(item -> status.equals(item.status())).count();
    }

    private static Object[] queryArguments(Long tenantId, Long projectId, List<Long> ids) {
        List<Object> values = new ArrayList<>(List.of(tenantId, projectId));
        values.addAll(ids);
        return values.toArray();
    }

    private static Object[] queryArguments(Long tenantId, Long projectId, String type, List<Long> ids) {
        List<Object> values = new ArrayList<>(List.of(tenantId, projectId, type));
        values.addAll(ids);
        return values.toArray();
    }

    private static Object[] queryArguments(Long tenantId, Long projectId, Long scopeId, String type, List<Long> ids) {
        List<Object> values = new ArrayList<>(List.of(tenantId, projectId, scopeId, type));
        values.addAll(ids);
        return values.toArray();
    }

    private static String placeholders(int size) {
        return String.join(",", java.util.Collections.nCopies(size, "?"));
    }

    private static String valueOrUuid(String value) {
        return value == null || value.isBlank() ? UUID.randomUUID().toString() : value.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static Long number(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static LocalDateTime localDateTime(Object value) {
        if (value instanceof LocalDateTime dateTime) return dateTime;
        if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime();
        return null;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    private record AssetRef(Long id, String name, String prompt) {
    }

    private record StoryboardTarget(Long referenceId, Long assetId, Long variantId, Long episodeId, String blocked) {
    }

    private record VariantRef(
        Long id, Long assetId, String name, String prompt, String status,
        boolean primary, Long resultId, String imageUrl
    ) {
    }

    private record Candidate(
        String assetType, Long assetId, Long variantId, String variantName, String prompt,
        boolean primary, boolean createDefault, String classification
    ) {
        Candidate withVariant(Long value, String name) {
            return new Candidate(assetType, assetId, value, name, prompt, primary, false, classification);
        }

        Candidate withClassification(String value) {
            return new Candidate(assetType, assetId, variantId, variantName, prompt, primary, createDefault, value);
        }
    }

    private record PersistedCandidate(Long itemId, Candidate candidate) {
    }

    private record BatchInsert(Long batchId, boolean owner) {
    }

    private record BatchPlan(int selectedAssets, List<Candidate> candidates, List<StoryboardImageBatchChoice> choices) {
        BatchPlan(int selectedAssets, List<Candidate> candidates) {
            this(selectedAssets, candidates, List.of());
        }
        int count(String classification) {
            return (int) candidates.stream().filter(item -> classification.equals(item.classification())).count();
        }

        int plannedTasks() {
            return count("PENDING") + count("WAITING_DEPENDENCY");
        }
    }
}

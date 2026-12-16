package com.antshorttv.avatar;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Ark control-plane Assets API, signed with AK/SK (separate from inference API keys). */
@Component
public class ArkAssetClient {
    private final ObjectMapper json;
    private final String ak, sk, region, project;
    private final URI endpoint;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private final ThreadLocal<MaintenanceBudget> maintenanceBudget=new ThreadLocal<>();
    private MeterRegistry meters;

    @Autowired(required = false)
    void configureMeters(MeterRegistry meters) { this.meters=meters; }

    final class MaintenanceBudget implements AutoCloseable {
        private int remaining;
        private final Runnable checkLease;
        private MaintenanceBudget(int remaining,Runnable checkLease) {this.remaining=remaining;this.checkLease=checkLease;}
        boolean canFit(int requests) {return remaining>=requests;}
        void beforeRequest() {requireMaintenanceCapacity();checkLease.run();remaining--;}
        @Override public void close() {maintenanceBudget.remove();}
    }
    static final class MaintenanceBudgetExhausted extends RuntimeException {}

    final MaintenanceBudget limitMaintenanceRequests(int max,Runnable checkLease) {
        if(maintenanceBudget.get()!=null)throw new IllegalStateException("Nested Ark maintenance budget");
        var budget=new MaintenanceBudget(max,checkLease);
        maintenanceBudget.set(budget);
        return budget;
    }
    final void requireMaintenanceCapacity() {
        var budget=maintenanceBudget.get();
        if(budget!=null && budget.remaining==0)throw new MaintenanceBudgetExhausted();
    }
    public ArkAssetClient(ObjectMapper json,
        @Value("${ARK_ASSET_ACCESS_KEY:}") String ak, @Value("${ARK_ASSET_SECRET_KEY:}") String sk,
        @Value("${ARK_ASSET_REGION:cn-beijing}") String region,
        @Value("${ARK_ASSET_PROJECT_NAME:default}") String project,
        @Value("${ARK_ASSET_ENDPOINT:https://ark.cn-beijing.volcengineapi.com}") String endpoint) {
        this.json=json; this.ak=ak; this.sk=sk; this.region=region; this.project=project;
        this.endpoint=URI.create(endpoint.replaceAll("/+$", "")+"/");
    }
    public void requireConfigured() {
        if(ak.isBlank() || sk.isBlank()) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
            "请配置素材库 ARK_ASSET_ACCESS_KEY 和 ARK_ASSET_SECRET_KEY（AK/SK），推理 API Key 不能用于素材入库。");
    }
    public String project() { return project; }
    public boolean configured() { return !ak.isBlank() && !sk.isBlank(); }
    public String configurationIdentity() {
        if(!configured())return null;
        try {return hash((ak+"\n"+region+"\n"+endpoint).getBytes(StandardCharsets.UTF_8));}
        catch(Exception e) {throw new IllegalStateException("Cannot identify asset account configuration",e);}
    }
    public List<JsonNode> listAssets(String projectName) throws Exception { return assetInventory(projectName).finish(); }
    boolean groupHasAssets(String projectName,String groupId) throws Exception {
        var scan=new InventoryScan("ListAssets",projectName,groupId);
        while(scan.filter<2 && scan.result.isEmpty())scan.readPage();
        if(scan.result.values().stream().anyMatch(asset -> !groupId.equals(asset.path("GroupId").textValue())))
            throw new ProviderException("INCOMPLETE_GROUP_MEMBERSHIP",false);
        return !scan.result.isEmpty();
    }
    public List<JsonNode> listGroups(String projectName) throws Exception { return new InventoryScan("ListAssetGroups",projectName).finish(); }
    InventoryScan assetInventory(String projectName) {return new InventoryScan("ListAssets",projectName);}

    record InventoryCheckpoint(String account,String action,String project,int filter,int page,int expected,
        Set<String> seen,List<JsonNode> items) {}
    record InventoryCandidates(List<JsonNode> observed) {}

    InventoryScan resumeInventory(String expectedProject,InventoryCheckpoint saved) {
        if(!configured() || !Objects.equals(configurationIdentity(),saved.account())
            || !"ListAssets".equals(saved.action()) || !Objects.equals(expectedProject,saved.project()))
            throw new IllegalArgumentException("Inventory checkpoint does not match the Ark scope");
        if(saved.filter()<0 || saved.filter()>1 || saved.page()<1 || saved.page()>100
            || saved.seen()==null || saved.items()==null
            || (saved.page()==1 ? saved.expected()!=-1 || !saved.seen().isEmpty()
                : saved.expected()<=saved.seen().size() || saved.seen().size()<saved.page()-1))
            throw new IllegalArgumentException("Invalid inventory checkpoint position");
        var scan=new InventoryScan(saved.action(),saved.project());
        scan.resumed=true;
        scan.filter=saved.filter();
        scan.page=saved.page();
        scan.expected=saved.expected();
        scan.seen.addAll(saved.seen());
        for(var item:saved.items()) {
            var id=item==null?null:item.path("Id");
            if(id==null || !id.isTextual() || id.textValue().isBlank()
                || scan.result.putIfAbsent(id.textValue(),item.deepCopy())!=null)
                throw new IllegalArgumentException("Invalid inventory checkpoint items");
        }
        if(!scan.result.keySet().containsAll(scan.seen) || (saved.filter()==0 && scan.result.size()!=scan.seen.size()))
            throw new IllegalArgumentException("Invalid inventory checkpoint IDs");
        return scan;
    }

    final class InventoryScan {
        private final String action,projectName,groupId;
        private final Map<String,JsonNode> result=new LinkedHashMap<>();
        private final Set<String> seen=new HashSet<>();
        private int filter,page=1,expected=-1;
        private boolean invalid,resumed;

        private InventoryScan(String action,String projectName) {this(action,projectName,null);}

        private InventoryScan(String action,String projectName,String groupId) {
            this.action=action;this.projectName=projectName;this.groupId=groupId;
        }

        InventoryCheckpoint checkpoint() {
            if(invalid || filter>=2)throw new IllegalStateException("Inventory is not resumable");
            // Persist only candidate IDs, not provider payloads that may contain signed URLs.
            return new InventoryCheckpoint(configurationIdentity(),action,projectName,filter,page,expected,
                Set.copyOf(seen),result.keySet().stream().<JsonNode>map(id -> json.createObjectNode().put("Id",id)).toList());
        }

        List<JsonNode> finish() throws Exception {
            if(resumed)throw new IllegalStateException("Resumed inventory cannot prove absence");
            return finishScan();
        }

        InventoryCandidates finishCandidates() throws Exception {
            return new InventoryCandidates(List.copyOf(finishScan()));
        }

        private List<JsonNode> finishScan() throws Exception {
            if(invalid)throw new ProviderException("INVALID_INVENTORY_SCAN",false);
            try {
                while(filter<2)readPage();
            } catch(MaintenanceBudgetExhausted pause) {
                resumed=true;
                throw pause;
            } catch(Exception failure) {
                invalid=true;
                throw failure;
            }
            return new ArrayList<>(result.values());
        }

        private void readPage() throws Exception {
                if(page>100)throw new ProviderException("INVENTORY_PAGE_LIMIT",false);
                String groupType=filter==0?"AIGC":"LivenessFace";
                var filters=groupId==null?Map.of("GroupType",groupType):Map.of("GroupType",groupType,"GroupIds",List.of(groupId));
                JsonNode body = call(action, Map.of("ProjectName", projectName, "PageNumber", page, "PageSize", 100,
                    "Filter", filters));
                JsonNode items = body.path("Items");
                if (!items.isArray() || !body.path("TotalCount").isIntegralNumber() || !body.path("TotalCount").canConvertToInt())
                    throw new ProviderException("INVALID_INVENTORY", false);
                int total=body.path("TotalCount").intValue();
                if(total<0)throw new ProviderException("INVALID_INVENTORY_COUNT",false);
                if(expected<0)expected=total;
                if(expected!=total)throw new ProviderException("INCONSISTENT_INVENTORY",false);
                for(JsonNode item:items) {
                    var id=item.path("Id");
                    if(!id.isTextual() || id.textValue().isBlank())throw new ProviderException("INVALID_INVENTORY_ID",false);
                    if(!seen.add(id.textValue()))throw new ProviderException("INCONSISTENT_INVENTORY",false);
                    var previous=result.get(id.textValue());
                    // Across rounds only IDs are persisted, and the result cannot prove group membership.
                    if(!resumed && "ListAssets".equals(action) && previous!=null
                        && !previous.path("GroupId").equals(item.path("GroupId")))
                        throw new ProviderException("INCONSISTENT_GROUP_MEMBERSHIP",false);
                    result.put(id.textValue(),item);
                }
                if(seen.size()>expected)throw new ProviderException("INCONSISTENT_INVENTORY",false);
                if(seen.size()==expected) {
                    filter++;
                    page=1;
                    expected=-1;
                    seen.clear();
                } else {
                    if(items.isEmpty())throw new ProviderException("INCOMPLETE_INVENTORY",false);
                    page++;
                }
        }
    }
    public void deleteAsset(String projectName, String id) throws Exception {
        call("DeleteAsset", Map.of("ProjectName", projectName, "Id", id));
    }
    public void deleteGroup(String projectName, String id) throws Exception {
        call("DeleteAssetGroup", Map.of("ProjectName", projectName, "Id", id));
    }
    public Asset getAsset(String projectName, String id) throws Exception {
        return asset(call("GetAsset", Map.of("ProjectName", projectName, "Id", id)));
    }
    public String createGroup(String name) throws Exception {
        return id(call("CreateAssetGroup",Map.of("Name",limit(name,64),"GroupType","AIGC")));
    }
    public String createAsset(String group,String name,String url) throws Exception {
        return id(call("CreateAsset",Map.of("Name",limit(name,64),"GroupId",group,"AssetType","Image","URL",url)));
    }
    String createTailVideo(String group,String name,String url) throws Exception {
        return id(call("CreateAsset",Map.of("Name",limit(name,64),"GroupId",group,"AssetType","Video","URL",url)));
    }
    public Asset getAsset(String id) throws Exception { return asset(call("GetAsset",Map.of("Id",id))); }
    static Asset asset(JsonNode value) {
        String status=value.path("Status").asText();
        if(!Set.of("Active","Processing","Failed").contains(status)) throw new IllegalStateException("素材库返回了未知状态。");
        return new Asset(status,value.path("URL").asText(),value.path("Error").path("Code").asText(),
            value.path("Error").path("Message").asText());
    }
    public record Asset(String status,String url,String errorCode,String errorMessage) {}
    public static class ProviderException extends Exception {
        private final String code;
        private final boolean definitive;
        public ProviderException(String code,boolean definitive) {this(code,definitive,"");}
        private ProviderException(String code,boolean definitive,String detail) {
            super("素材库请求失败（"+code+"）。"+detail);this.code=code;this.definitive=definitive;
        }
        public boolean definitive() {return definitive;}
        public String code() {return code;}
    }
    private JsonNode call(String action,Map<String,Object> fields) throws Exception {
        requireConfigured();
        var payload=new LinkedHashMap<>(fields);payload.putIfAbsent("ProjectName",project);
        byte[] body=json.writeValueAsBytes(payload);
        String query="Action="+action+"&Version=2024-01-01";
        String date=DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(Instant.now());
        String sha=hash(body), headers="content-type;host;x-content-sha256;x-date";
        String canonical="POST\n/\n"+query+"\ncontent-type:application/json\nhost:"+endpoint.getAuthority()
            +"\nx-content-sha256:"+sha+"\nx-date:"+date+"\n\n"+headers+"\n"+sha;
        String scope=date.substring(0,8)+"/"+region+"/ark/request";
        byte[] key=hmac(hmac(hmac(hmac(sk.getBytes(StandardCharsets.UTF_8),date.substring(0,8)),region),"ark"),"request");
        String signature=HexFormat.of().formatHex(hmac(key,"HMAC-SHA256\n"+date+"\n"+scope+"\n"+hash(canonical.getBytes(StandardCharsets.UTF_8))));
        var request=HttpRequest.newBuilder(URI.create(endpoint+"?"+query)).timeout(Duration.ofSeconds(45))
            .header("Content-Type","application/json").header("X-Date",date).header("X-Content-Sha256",sha)
            .header("Authorization","HMAC-SHA256 Credential="+ak+"/"+scope+", SignedHeaders="+headers+", Signature="+signature)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        var budget=maintenanceBudget.get();
        if(budget!=null)budget.beforeRequest();
        if(meters==null)return send(request);
        var sample=Timer.start(meters);
        boolean returned=false;
        try {
            var result=send(request);
            returned=true;
            return result;
        } finally {
            sample.stop(meters.timer("antv.ark.asset.request.duration","action",action,"outcome",returned?"returned":"threw"));
        }
    }

    private JsonNode send(HttpRequest request) throws Exception {
        var response=http.send(request,HttpResponse.BodyHandlers.ofString());
        JsonNode root;
        try { root=json.readTree(response.body()); } catch(Exception e) {throw new ProviderException("INVALID_RESPONSE_"+response.statusCode(),false);}
        if(root==null || !root.isObject()) throw new ProviderException("INVALID_RESPONSE",false);
        var error=root.path("ResponseMetadata").path("Error");
        if(response.statusCode()!=200 || !error.isMissingNode() && !error.isNull())
            throw new ProviderException(safeCode(error.path("Code").asText("HTTP_"+response.statusCode())),
                response.statusCode()<500 && !error.path("Code").asText().isBlank(),providerDiagnostic(root,error));
        return root.has("Result")?root.get("Result"):root;
    }
    private String providerDiagnostic(JsonNode root,JsonNode error) {
        String message=error.path("Message").asText("");
        if(!ak.isBlank())message=message.replace(ak,"[已隐藏]");
        if(!sk.isBlank())message=message.replace(sk,"[已隐藏]");
        message=message.replaceAll("(?i)https?://[^\\s<>\"']+","[地址已隐藏]")
            .replaceAll("(?i)(authorization\\s*[:=]\\s*)(?:Bearer\\s+)?[^\\s,;]+","$1[已隐藏]")
            .replaceAll("(?i)((?:q-signature|x-cos-security-token|q-ak|api[_-]?key|access[_-]?key|secret[_-]?key|token|signature)\\s*[:=]\\s*)[^\\s,;]+","$1[已隐藏]")
            .replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]+"," ").strip();
        String requestId=root.path("ResponseMetadata").path("RequestId").asText("")
            .replaceAll("[^a-zA-Z0-9_.-]","_");
        return (message.isBlank()?"":" 服务商信息："+limit(message,500))
            +(requestId.isBlank()?"":" 请求编号："+limit(requestId,128));
    }
    static String safeCode(String code) {
        String safe=code.replaceAll("[^a-zA-Z0-9_.-]", "_");
        return safe.isBlank()?"PROVIDER_FAILED":safe.substring(0,Math.min(safe.length(),120));
    }
    private static String id(JsonNode value) {
        String id=value.path("Id").asText();
        if(id.isBlank()) throw new IllegalStateException("素材库未返回资产 ID。");
        return id;
    }
    private static String limit(String s,int n) {return s.substring(0,Math.min(s.length(),n));}
    private static String hash(byte[] bytes) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static byte[] hmac(byte[] key,String text) throws Exception {
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
    }
}

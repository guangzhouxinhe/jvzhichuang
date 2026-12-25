package com.antshorttv.freecreation;

import com.antshorttv.common.BusinessException;
import com.antshorttv.security.TenantContext;
import com.antshorttv.storage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreeCanvasServiceTest {
    @Test
    @EnabledIfEnvironmentVariable(named="CANVAS_TEST_URL",matches="jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/canvas_accept_\\w+")
    void privateCloudLifecycle() {
        var source=new DriverManagerDataSource(System.getenv("CANVAS_TEST_URL"),"root","");
        var jdbc=new JdbcTemplate(source);
        var uploads=mock(MediaUploadSessionService.class);
        var json=new ObjectMapper();
        var service=new FreeCanvasService(jdbc,uploads,mock(MediaDeliveryGrantService.class),json);
        var owner=new TenantContext(11L,22L,33L,"OWNER");
        var other=new TenantContext(12L,22L,34L,"OWNER");
        var tenant=new TenantContext(11L,23L,35L,"OWNER");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status->{
            status.setRollbackOnly();
            long id=service.create(owner,"私有画布");
            assertThat(service.open(owner,id)).containsEntry("name","私有画布");
            assertThatThrownBy(()->service.open(other,id)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(()->service.open(tenant,id)).isInstanceOf(BusinessException.class);
            String token=UUID.randomUUID().toString();
            when(uploads.requireCompleted(11L,22L,null,token)).thenReturn(new VerifiedMediaUpload(token,"test","image/png",3500000L,"tag"));
            long asset=service.bind(owner,id,new FreeCanvasService.Upload(token,"test.png","IMAGE"));
            var data=json.createObjectNode();
            data.putArray("assets").addObject().putObject("data").putObject("reference").put("resourceType","FREE_CANVAS").put("id",asset).put("kind","IMAGE");
            service.favorite(owner,asset,true);
            assertThatThrownBy(()->service.favorite(other,asset,false)).isInstanceOf(BusinessException.class);
            assertThat(service.assets(owner).get(0)).containsEntry("favorite",true);
            long alien=service.create(other,"其他画布");
            assertThatThrownBy(()->service.save(other,alien,new FreeCanvasService.Save(0,data))).isInstanceOf(BusinessException.class);
            assertThat(service.save(owner,id,new FreeCanvasService.Save(0,data))).isEqualTo(1);
            assertThatThrownBy(()->service.save(owner,id,new FreeCanvasService.Save(0,data))).isInstanceOf(BusinessException.class);
            long version=((Number)service.versions(owner,id).get(0).get("id")).longValue();
            service.save(owner,id,new FreeCanvasService.Save(1,json.createObjectNode()));
            service.restore(owner,id,version,2);
            assertThat(service.open(owner,id).get("data").toString()).contains("FREE_CANVAS");
            long copy=service.copy(owner,id,null);
            service.trash(owner,id,true,3);
            assertThatThrownBy(()->service.open(owner,id)).isInstanceOf(BusinessException.class);
            assertThat(service.open(owner,copy).get("data").toString()).contains("FREE_CANVAS");
            service.trash(owner,id,false,4);
            assertThat(service.open(owner,id)).containsEntry("revision",5L);
            var layout=json.createObjectNode();
            layout.putArray("drafts").addObject().put("id","node").putObject("data").put("kind","generate-image");
            service.save(owner,id,new FreeCanvasService.Save(5,layout));
            service.snapshot(owner,id,"生成前");
            long before=((Number)service.versions(owner,id).get(0).get("id")).longValue();
            jdbc.update("insert into free_canvas_generation(canvas_id,node_id,creation_id) values(?,?,?)",id,"node",800001);
            long duplicate=service.copy(owner,id,null);
            assertThat(json.valueToTree(service.open(owner,duplicate)).at("/data/drafts/0/data/runs/0").asLong()).isEqualTo(800001);
            service.restore(owner,id,before,6);
            var restored=json.valueToTree(service.open(owner,id));
            assertThat(restored.path("runs").size()).isZero();
            assertThat(restored.at("/data/drafts/0/data/runs").isMissingNode()).isTrue();
            long backup=((Number)service.versions(owner,id).get(0).get("id")).longValue();
            service.restore(owner,id,backup,7);
            assertThat(json.valueToTree(service.open(owner,id)).at("/data/drafts/0/data/runs/0").asLong()).isEqualTo(800001);
            jdbc.update("insert into free_canvas_generation(canvas_id,node_id,creation_id) values(?,?,?)",id,"node",800002);
            assertThat(json.valueToTree(service.open(owner,id)).at("/runs/0/creationId").asLong()).isEqualTo(800002);
        });
    }
}

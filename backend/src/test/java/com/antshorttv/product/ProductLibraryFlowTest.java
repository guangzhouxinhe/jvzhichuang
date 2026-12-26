package com.antshorttv.product;

import com.antshorttv.security.*;
import com.antshorttv.storage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductLibraryFlowTest {
    @Test void freezesEachCompleteSetAndRejectsForeignOrStaleSelections() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:catalog;MODE=MySQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V257__product_library.sql")).execute(db);
        var tenants = mock(TenantContextResolver.class);
        when(tenants.requireActiveMember(1L)).thenReturn(new TenantContext(7L,1L,2L,"MEMBER"));
        when(tenants.requireActiveMember(2L)).thenReturn(new TenantContext(7L,2L,3L,"MEMBER"));
        var uploads = mock(MediaUploadSessionService.class);
        var storage = mock(ObjectStorageService.class);
        var service = new ProductLibraryService(new JdbcTemplate(db),tenants,uploads,storage,new ObjectMapper());
        var main = service.create(1L,new ProductLibraryRequests.CreateProduct("A","test"));
        assertThat(main.get("id")).isEqualTo(1L);
        for(String code : new String[]{"RED","BLUE"})
            service.createSku(1L,1L,new ProductLibraryRequests.CreateSku(code,code,null));
        assertThatThrownBy(() -> service.snapshot(1L,1L,1L,1)).hasMessageContaining("缺少");
        assertThatThrownBy(() -> service.snapshot(2L,1L,1L,1)).hasMessageContaining("不存在");
        verifyNoInteractions(uploads);
        when(storage.deliveryUrl(anyString(),any())).thenReturn(new DeliveryGrant("signed",null));
        for(long sku=1;sku<=3;sku++) {
            for(String side : new String[]{"FRONT","SIDE","BACK"}) {
                String token=sku+side;
                var upload=new VerifiedMediaUpload(token,"source","image/png",10,"old");
                when(uploads.requireCompleted(7L,1L,null,token)).thenReturn(upload);
                when(storage.copyProductView(1L,1L,sku,side,upload))
                    .thenReturn(new StoredObject("products/1/1/"+sku+"/"+side,10,"image/png","new","STANDARD"));
                service.saveView(1L,1L,sku,new ProductLibraryRequests.SaveView(side,token));
            }
            assertThat(service.snapshot(1L,1L,sku,4)).contains("products/1/1/"+sku+"/FRONT","SIDE","BACK").doesNotContain("signed");
        }
        service.saveView(1L,1L,2L,new ProductLibraryRequests.SaveView("SIDE","2SIDE"));
        assertThatThrownBy(() -> service.snapshot(1L,1L,2L,4)).hasMessageContaining("版本");
        assertThat(service.snapshot(1L,1L,2L,5)).contains("\"version\":2");
        assertThat(service.snapshot(1L,1L,1L,4)).doesNotContain("products/1/1/2/");
        assertThat(service.list(2L)).isEmpty();
    }
}

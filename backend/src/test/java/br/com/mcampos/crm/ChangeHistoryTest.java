package br.com.mcampos.crm;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:workbook;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.jwt-secret=desktop-test-secret-with-at-least-32-bytes","app.admin-email=admin@example.com","app.admin-password=long-test-password","app.import-directory=","app.frontend-directory=.."})
@ActiveProfiles("desktop") @AutoConfigureMockMvc
class ChangeHistoryTest {
    @Autowired DesktopService desktop; @Autowired RecordRepository records; @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc; @Autowired PlatformTransactionManager transactions;
    @BeforeEach void clean() {
        for(String module:CrmService.MODULES)if(!module.equals("estoque"))records.deleteAll(records.findByModuleOrderByIdAsc(module));records.flush();records.deleteAll(records.findByModuleOrderByIdAsc("estoque"));records.flush();
        jdbc.update("delete from crm_change_history");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("loja@test.local","unused",List.of()));
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    long car(){return ((Number)desktop.save("estoque",null,Map.of("model","Teste","status","disponivel","buyPrice",100)).get("id")).longValue();}
    int count(){return jdbc.queryForObject("select count(*) from crm_change_history",Integer.class);}
    @Test void changesHaveServerActorBeforeAfterAndNoopReadsDoNotCreateEvents() throws Exception {
        long id=car();assertEquals(1,count());
        desktop.save("estoque",id,Map.of("model","Novo","actor","forged","password","secret","fileUrl","data:secret"));
        assertEquals(2,count());String changes=jdbc.queryForObject("select changes::text from crm_change_history order by id desc limit 1",String.class);
        assertTrue(changes.contains("Teste"));assertTrue(changes.contains("Novo"));assertFalse(changes.contains("secret"));assertFalse(changes.contains("password"));
        assertEquals("loja@test.local",jdbc.queryForObject("select actor from crm_change_history order by id desc limit 1",String.class));
        desktop.save("estoque",id,Map.of("model","Novo"));desktop.snapshot();assertEquals(2,count());
        mvc.perform(get("/api/desktop/crm/history").param("vehicleId",""+id)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].changes.model.before").value("Teste"));
        assertEquals(2,count());
    }
    @Test void saleSideEffectsTrashRestoreAndHardDeletedChildrenRemainVisible() throws Exception {
        long id=car();long sale=((Number)desktop.save("vendas",null,Map.of("client","Comprador","carId",id,"sellPrice",200,"date","2026-12-13")).get("id")).longValue();
        assertEquals(2,jdbc.queryForObject("select count(*) from crm_change_history where transaction_id=(select transaction_id from crm_change_history order by id desc limit 1)",Integer.class));
        desktop.delete("vendas",sale);desktop.delete("estoque",id);desktop.restoreVehicle(id);
        mvc.perform(get("/api/desktop/crm/history").param("vehicleId",""+id)).andExpect(status().isOk())
          .andExpect(jsonPath("$.items[?(@.action == 'delete' && @.module == 'vendas')]").isNotEmpty())
          .andExpect(jsonPath("$.items[?(@.action == 'trash')]").isNotEmpty()).andExpect(jsonPath("$.items[?(@.action == 'restore')]").isNotEmpty());
    }
    @Test void rollbackRemovesBothBusinessWriteAndAuditEvent() {
        int before=count();var tx=new TransactionTemplate(transactions);
        assertThrows(IllegalStateException.class,()->tx.execute(status->{car();throw new IllegalStateException("forced rollback");}));
        assertEquals(before,count());assertTrue(records.findByModuleOrderByIdAsc("estoque").isEmpty());
    }
    @Test void photoChangesKeepOnlyFingerprintAndNeverFileContents() {
        long id=car();desktop.save("estoque",id,Map.of("image_url","data:image/jpeg;base64,PRIVATE_BYTES"));
        String changes=jdbc.queryForObject("select changes::text from crm_change_history order by id desc limit 1",String.class);
        assertTrue(changes.contains("photoFingerprint"));assertFalse(changes.contains("PRIVATE_BYTES"));assertFalse(changes.contains("data:image"));
    }
    @Test void reassignedExpenseAppearsForBothVehiclesAndActorDoesNotLeak() throws Exception {
        long first=car(),second=car();long expense=((Number)desktop.save("despesas",null,Map.of("carId",first,"desc","Custo","val",10,"date","2026-12-13")).get("id")).longValue();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("admin@test.local","unused",List.of()));
        desktop.save("despesas",expense,Map.of("carId",second));
        for(long id:List.of(first,second))mvc.perform(get("/api/desktop/crm/history").param("vehicleId",""+id).param("module","despesas"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].actor").value("admin@test.local")).andExpect(jsonPath("$.items[0].changes.vehicleLink").exists());
        SecurityContextHolder.clearContext();desktop.save("estoque",first,Map.of("model","Local"));
        assertEquals("Operador local / sistema",jdbc.queryForObject("select actor from crm_change_history order by id desc limit 1",String.class));
    }
    @Test void boundedPaginationAndDateValidation() throws Exception {
        long id=car();for(int i=0;i<53;i++)desktop.save("estoque",id,Map.of("model","Carro "+i));
        var result=mvc.perform(get("/api/desktop/crm/history")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(50)).andExpect(jsonPath("$.next").isNotEmpty()).andReturn();
        var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString());
        mvc.perform(get("/api/desktop/crm/history").param("before",json.get("next").asText())).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(4));
        mvc.perform(get("/api/desktop/crm/history").param("start","2026-12-14").param("end","2026-12-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/desktop/crm/history").param("start","nonsense")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/desktop/crm/history").param("start","2099-01-01")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }
}

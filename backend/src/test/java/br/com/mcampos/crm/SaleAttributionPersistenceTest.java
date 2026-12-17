package br.com.mcampos.crm;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL}","spring.datasource.username=${TEST_DB_USER}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.admin-email=admin@example.com","app.admin-password=long-test-password","app.import-directory=","app.frontend-directory=..","app.web-origin=http://localhost","app.storage-mode=local","server.servlet.session.cookie.secure=false","app.capture-enabled=true"})
@ActiveProfiles("web") @Transactional
class SaleAttributionPersistenceTest {
 @Autowired SaleAttributionService attribution;@Autowired RecordRepository records;@Autowired CrmService crm;@Autowired CaptureService capture;
 @SuppressWarnings("unchecked") Map<String,Object> inspect(String id){return (Map<String,Object>)attribution.inspect(id);}
 CrmRecord create(String module,Map<String,Object> p){var saved=crm.save(module,null,p);return records.findById(saved.get("id").toString()).orElseThrow();}
 @Test void explicitReviewKeepsFinancialsAndDetectsChangedBuyerAndDeletedSale(){
   var car=create("estoque",Map.of("model","Teste atribuição","status","disponivel","buyPrice",50000));
   var sale=create("vendas",Map.of("carId",car.id,"client","Ana Teste","clientPhone","51999991234","sellPrice",60000,"date","2026-12-17"));
   var lead=create("leads",Map.of("name","Ana Teste","phone","51999991234","origin","instagram","status","novo"));
   var original=new LinkedHashMap<>(sale.payload);long saleVersion=sale.version;var before=inspect(sale.id);assertEquals("pendente",before.get("state"));
   var decision=new HashMap<String,Object>(Map.of("decision","confirmado","saleFingerprint",before.get("saleFingerprint"),"reviewId",before.get("reviewId"),"leadId",lead.id,"leadVersion",lead.version,"commissionExpected","200.00"));
   var result=(Map<?,?>)attribution.decide(sale.id,decision,"operator@example.com");assertEquals("confirmado",result.get("state"));assertEquals(original,sale.payload);assertEquals(saleVersion,sale.version);assertEquals("vendido",car.payload.get("status"));assertEquals(sale.id,lead.payload.get("saleId"));assertThrows(RuntimeException.class,()->attribution.decide(sale.id,decision,"other"));
   crm.save("vendas",sale.id,Map.of("client","Outro Comprador"));assertEquals("pendente",inspect(sale.id).get("state"));
   crm.delete("vendas",sale.id);var queue=(Map<?,?>)attribution.queue();assertTrue(((List<?>)queue.get("orphaned")).stream().anyMatch(o->((Map<?,?>)o).get("id").equals(lead.id)));
 }
 @Test void noOriginIsAppendOnlyAndOldReviewCannotOverwriteNewOne(){var car=create("estoque",Map.of("model","Teste sem origem","status","disponivel"));var s=create("vendas",Map.of("carId",car.id,"client","Outra Pessoa","sellPrice",100,"date","2026-12-17"));var dto=inspect(s.id);var input=Map.<String,Object>of("decision","sem_origem","saleFingerprint",dto.get("saleFingerprint"),"reviewId",dto.get("reviewId"),"reason","Cliente da loja, sem indicação");attribution.decide(s.id,input,"operator");assertEquals("sem_origem",inspect(s.id).get("state"));assertThrows(RuntimeException.class,()->attribution.decide(s.id,input,"other"));assertThrows(RuntimeException.class,()->crm.list(SaleAttributionService.REVIEWS));}
}

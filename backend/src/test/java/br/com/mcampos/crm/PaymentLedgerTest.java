package br.com.mcampos.crm;
import java.math.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:workbook;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}","spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.jwt-secret=desktop-test-secret-with-at-least-32-bytes","app.admin-email=admin@example.com","app.admin-password=long-test-password","app.import-directory=","app.frontend-directory=.."})
@ActiveProfiles("desktop") @AutoConfigureMockMvc @Transactional
class PaymentLedgerTest {
 @Autowired PaymentLedger ledger;@Autowired JdbcTemplate jdbc;@Autowired DesktopService desktop;@Autowired MockMvc mvc;
 final String day=PaymentLedger.today().toString();
 void setup(){ledger.configure(PaymentLedger.today().withDayOfMonth(1).toString());}
 String account(){return ledger.account(new PaymentLedger.AccountRequest("Banco teste "+UUID.randomUUID(),new BigDecimal("50")));}
 PaymentLedger.TitleRequest req(String direction,String amount,List<String> dates){return new PaymentLedger.TitleRequest(direction,"Teste","Pessoa teste",new BigDecimal(amount),dates,null,null,null,UUID.randomUUID().toString());}
 String title(String direction,String amount){return ledger.create(req(direction,amount,List.of(day))).getFirst();}
 PaymentLedger.SettlementRequest payment(String account,String amount){return new PaymentLedger.SettlementRequest(account,new BigDecimal(amount),day,"Pix","",UUID.randomUUID().toString());}
 BigDecimal balance(String id){return jdbc.queryForObject("select a.opening_balance+coalesce((select sum(case when t.direction='receivable' then s.amount else -s.amount end) from finance_settlements s join finance_titles t on t.id=s.title_id where s.account_id=a.id and reversed_at is null),0) from finance_accounts a where id=?",BigDecimal.class,UUID.fromString(id));}
 @Test void startsEmptyWithoutAssumingHistoricalPayments() throws Exception{
  assertNull(ledger.read(null,null,null,null,null).get("startDate"));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->account());
  setup();assertTrue(((List<?>)ledger.read(null,null,null,null,null).get("titles")).isEmpty());
  mvc.perform(post("/api/desktop/crm/payments/settings").contentType("application/json").content("{}" )).andExpect(status().isForbidden());
  mvc.perform(get("/api/desktop/crm/payments")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
 }
 @Test void installmentsPreserveCentsAndDoubleSubmitCannotDuplicate(){setup();var request=req("receivable","100",List.of(day,day,day));var ids=ledger.create(request);assertEquals(3,ids.size());
  assertEquals(List.of(new BigDecimal("33.33"),new BigDecimal("33.33"),new BigDecimal("33.34")),jdbc.queryForList("select amount from finance_titles where group_id=? order by installment_number",BigDecimal.class,UUID.fromString(request.requestKey())));
  assertEquals(ids,ledger.create(request));assertEquals(3,jdbc.queryForObject("select count(*) from finance_titles",Integer.class));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.create(new PaymentLedger.TitleRequest("receivable","Outro título","Pessoa teste",new BigDecimal("100"),List.of(day,day,day),null,null,null,request.requestKey())));
 }
 @Test void partialPaymentsOverpaymentIdempotenceAndReversalUseActualCash(){setup();String account=account(),title=title("receivable","100");var request=payment(account,"40");String first=ledger.settle(title,request);assertEquals(first,ledger.settle(title,request));assertEquals(new BigDecimal("90.00"),balance(account));assertEquals(new BigDecimal("40.00"),ledger.paid(UUID.fromString(title)));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.settle(title,payment(account,"61")));
  ledger.settle(title,payment(account,"60"));assertEquals(new BigDecimal("150.00"),balance(account));
  ledger.reverse(first,new PaymentLedger.ReverseRequest(day,"Baixa duplicada"));assertEquals(new BigDecimal("110.00"),balance(account));assertEquals(new BigDecimal("60.00"),ledger.paid(UUID.fromString(title)));
  assertEquals(first,ledger.settle(title,request));assertEquals(new BigDecimal("60.00"),ledger.paid(UUID.fromString(title)));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.reverse(first,new PaymentLedger.ReverseRequest(day,"Outra vez")));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.cancel(title,"Cancelar"));
 }
 @Test void payableDecreasesBalanceAndCancelledTitlesCannotBePaid(){setup();String account=account(),title=title("payable","100");String paid=ledger.settle(title,payment(account,"20"));assertEquals(new BigDecimal("30.00"),balance(account));
  ledger.reverse(paid,new PaymentLedger.ReverseRequest(day,"Correção"));ledger.cancel(title,"Compra cancelada");assertEquals(new BigDecimal("50.00"),balance(account));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.settle(title,payment(account,"20")));
 }
 @Test void sourceLinksPreventDuplicateSchedulesAndSilentFinancialChanges(){setup();long car=((Number)desktop.save("estoque",null,Map.of("model","Carro teste","status","disponivel","buyPrice",100)).get("id")).longValue();
  var request=new PaymentLedger.TitleRequest("payable","Compra","Fornecedor",new BigDecimal("100"),List.of(day),"estoque",car,null,UUID.randomUUID().toString());String title=ledger.create(request).getFirst();
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.create(new PaymentLedger.TitleRequest("payable","Compra","Fornecedor",new BigDecimal("100"),List.of(day),"estoque",car,null,UUID.randomUUID().toString())));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->desktop.save("estoque",car,Map.of("buyPrice",101)));
  desktop.save("estoque",car,Map.of("buyPrice",100,"model","Modelo corrigido"));
  ledger.cancel(title,"Condição de pagamento incorreta");desktop.save("estoque",car,Map.of("buyPrice",101));
 }
 @Test void rejectsBadDatesZeroAmountsInactiveAccountsAndMissingReasons(){setup();String account=account(),title=title("payable","100");ledger.accountActive(account,false);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.settle(title,payment(account,"10")));ledger.accountActive(account,true);
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.settle(title,payment(account,"0")));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.settle(title,new PaymentLedger.SettlementRequest(account,BigDecimal.ONE,PaymentLedger.today().plusDays(1).toString(),"Pix","",UUID.randomUUID().toString())));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.cancel(title," "));
  String paid=ledger.settle(title,payment(account,"10"));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.reverse(paid,new PaymentLedger.ReverseRequest(day,"")));
  assertThrows(org.springframework.web.server.ResponseStatusException.class,()->ledger.configure(day));
 }
 @Test void historyCapturesLedgerAndPaginationIsBounded() throws Exception{setup();String account=account(),title=title("receivable","100");String paid=ledger.settle(title,payment(account,"30"));ledger.reverse(paid,new PaymentLedger.ReverseRequest(day,"Correção teste"));
  mvc.perform(get("/api/desktop/crm/payments").param("status","all")).andExpect(status().isOk()).andExpect(jsonPath("$.titles[0].due_date").value(day));
  mvc.perform(get("/api/desktop/crm/history").param("module","finance_settlements")).andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.action == 'reverse')]").isNotEmpty());
  for(int i=0;i<51;i++)title("payable","1");var page=ledger.read(null,"all",null,null,null);assertEquals(50,((List<?>)page.get("titles")).size());assertNotNull(page.get("next"));assertEquals(2,((List<?>)ledger.read(null,"all",null,null,page.get("next").toString()).get("titles")).size());
 }
 @Test void databasePreventsOverwritingPaymentEvidence(){setup();String account=account(),title=title("payable","100");String payment=ledger.settle(title,payment(account,"10"));assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("update finance_settlements set amount=1 where id=?",UUID.fromString(payment)));}
 @Test void databasePreventsDeletingObligations(){setup();String title=title("payable","100");assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("delete from finance_titles where id=?",UUID.fromString(title)));}
 @Test @Transactional(propagation=Propagation.NOT_SUPPORTED) void simultaneousPaymentsCannotExceedOutstandingBalance() throws Exception{
  setup();String account=account(),title=title("receivable","100");var pool=Executors.newFixedThreadPool(2);var gate=new CountDownLatch(1);
  try{var futures=new ArrayList<Future<Boolean>>();for(int i=0;i<2;i++)futures.add(pool.submit(()->{gate.await();try{ledger.settle(title,payment(account,"80"));return true;}catch(org.springframework.web.server.ResponseStatusException e){return false;}}));gate.countDown();int success=0;for(var f:futures)if(f.get(20,TimeUnit.SECONDS))success++;assertEquals(1,success);assertEquals(new BigDecimal("80.00"),ledger.paid(UUID.fromString(title)));}
  finally{pool.shutdownNow();jdbc.execute("truncate finance_settlements,finance_titles,finance_accounts,finance_settings cascade");}
 }
}

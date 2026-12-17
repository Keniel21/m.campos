package br.com.mcampos.crm;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SaleAttributionServiceTest {
    CrmRecord sale(Map<String,Object> p){return new CrmRecord("vendas",p);}
    CrmRecord lead(Map<String,Object> p){return new CrmRecord("leads",p);}
    @Test void matchesIdentityButNeverVehicleAlone(){
        var car=new CrmRecord("estoque",Map.of());var s=sale(Map.of("client","Pessoa Diferente"));s.vehicle=car;var l=lead(Map.of("name","Outra Pessoa"));l.vehicle=car;
        assertTrue(SaleAttributionService.reasons(s,l).isEmpty());
        s.payload=new HashMap<>(Map.of("client","Ána da Silva","clientPhone","+55 (51) 99999-1234"));l.payload=Map.of("name","Ana da Silva","phone","51999991234");
        assertEquals(2,SaleAttributionService.reasons(s,l).size());
    }
    @Test void conflictingDocumentsAreNotSuggested(){var s=sale(Map.of("client","Ana Silva","clientDocument","12345678901","clientPhone","51999991234"));var l=lead(Map.of("name","Ana Silva","clientDocument","98765432109","phone","51999991234"));assertTrue(SaleAttributionService.reasons(s,l).isEmpty());}
    @Test void placeholderPhonesDoNotMatch(){var s=sale(Map.of("clientPhone","00000000000"));var l=lead(Map.of("phone","00000000000"));assertTrue(SaleAttributionService.reasons(s,l).isEmpty());}
    @Test void priceFormattingAndExpensesDoNotInvalidateButBuyerChangesDo(){var s=sale(new HashMap<>(Map.of("client","Ana Silva","sellPrice","50000.00")));String before=SaleAttributionService.saleFingerprint(s);s.payload.put("sellPrice",50000);s.payload.put("profit",1234);assertEquals(before,SaleAttributionService.saleFingerprint(s));s.payload.put("client","Maria Souza");assertNotEquals(before,SaleAttributionService.saleFingerprint(s));}
    @Test void aLaterRegistrationIsFlagged(){var s=sale(Map.of("date","2026-11-01"));var l=lead(Map.of("createdAt","2026-12-17T12:00:00Z"));assertTrue(SaleAttributionService.registeredLater(s,l));}
    @Test void confirmationDoesNotWriteSaleOrMoney(){var repo=mock(RecordRepository.class);var s=sale(Map.of("client","Ana Silva","sellPrice",60000));var l=lead(Map.of("name","Ana Silva","phone","51999991234","origin","instagram"));when(repo.findOneById(s.id)).thenReturn(Optional.of(s));when(repo.findById(s.id)).thenReturn(Optional.of(s));when(repo.findOneById(l.id)).thenReturn(Optional.of(l));var svc=new SaleAttributionService(repo,mock(ChangeActor.class));svc.decide(s.id,Map.of("decision","confirmado","saleFingerprint",SaleAttributionService.saleFingerprint(s),"leadId",l.id,"leadVersion",0,"commissionExpected","250.00"),"reviewer");assertEquals(s.id,l.payload.get("saleId"));assertEquals("ganho",l.payload.get("status"));assertEquals(Map.of("client","Ana Silva","sellPrice",60000),s.payload);var saved=org.mockito.ArgumentCaptor.forClass(CrmRecord.class);verify(repo,times(2)).saveAndFlush(saved.capture());assertTrue(saved.getAllValues().stream().noneMatch(r->r.module.equals("vendas")));var review=saved.getAllValues().stream().filter(r->r.module.equals(SaleAttributionService.REVIEWS)).findFirst().orElseThrow();assertEquals("reviewer",review.payload.get("actor"));assertEquals("instagram",review.payload.get("origin"));assertEquals("prevista",review.payload.get("commissionState"));}
    @Test void staleSaleCannotBeConfirmed(){var repo=mock(RecordRepository.class);var s=sale(Map.of("client","Ana Silva"));when(repo.findById(s.id)).thenReturn(Optional.of(s));when(repo.findOneById(s.id)).thenReturn(Optional.of(s));var svc=new SaleAttributionService(repo,mock(ChangeActor.class));assertThrows(RuntimeException.class,()->svc.decide(s.id,Map.of("decision","sem_origem","saleFingerprint","stale","reason","Outro canal"),"reviewer"));verify(repo,never()).saveAndFlush(any());}
    @Test void noOriginNeedsReason(){var repo=mock(RecordRepository.class);var s=sale(Map.of("client","Ana Silva"));when(repo.findById(s.id)).thenReturn(Optional.of(s));when(repo.findOneById(s.id)).thenReturn(Optional.of(s));var svc=new SaleAttributionService(repo,mock(ChangeActor.class));assertThrows(RuntimeException.class,()->svc.decide(s.id,Map.of("decision","sem_origem","saleFingerprint",SaleAttributionService.saleFingerprint(s)),"reviewer"));verify(repo,never()).saveAndFlush(any());}
}

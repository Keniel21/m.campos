package br.com.mcampos.crm;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
@SpringBootTest(properties={"spring.datasource.url=${TEST_DB_URL}","spring.datasource.username=${TEST_DB_USER}","spring.datasource.password=${TEST_DB_PASSWORD:}","app.admin-email=admin@example.com","app.admin-password=long-test-password","app.import-directory=","app.frontend-directory=..","app.web-origin=http://localhost","app.storage-mode=local","server.servlet.session.cookie.secure=false","app.capture-enabled=true"})
@ActiveProfiles("web") @AutoConfigureMockMvc @Transactional
class CapturePersistenceTest {
 @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired RecordRepository records;
 @Test void formPersistsOnceAndAppearsInPrivateBoardWithServerHistory()throws Exception{
 var form=mvc.perform(get("/api/public/capture")).andExpect(status().isOk()).andReturn();var session=(MockHttpSession)form.getRequest().getSession();String nonce=json.readTree(form.getResponse().getContentAsString()).get("nonce").asText();var body=json.writeValueAsString(Map.of("nonce",nonce,"name","Teste de captação","phone","51999990000","origin","instagram","consent",true,"status","ganho"));
 for(int i=0;i<2;i++)mvc.perform(post("/api/public/capture").session(session).with(csrf()).header("Origin","http://localhost").contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.accepted").value(true)).andExpect(jsonPath("$.id").doesNotExist());
 var record=records.findById(nonce).orElseThrow();assertEquals("novo",record.payload.get("status"));assertEquals("leads",record.module);assertEquals(1,((List<?>)record.payload.get("captureEvents")).size());assertEquals(true,record.payload.get("contactConsent"));mvc.perform(get("/api/desktop/capture")).andExpect(status().isUnauthorized());mvc.perform(get("/api/desktop/capture").with(user("operator"))).andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
 }
 @Test void manualOpportunityCanBeEditedAndNotedWithoutFinancialWrites()throws Exception{
 long sales=records.findByModuleOrderByIdAsc("vendas").size(),cars=records.findByModuleOrderByIdAsc("estoque").size();var create=mvc.perform(post("/api/desktop/capture").with(user("operator")).with(csrf()).contentType("application/json").content("{\"name\":\"Teste manual\",\"phone\":\"51988880000\",\"status\":\"novo\"}")).andExpect(status().isOk()).andReturn();var row=json.readTree(create.getResponse().getContentAsString());String id=row.get("id").asText();long version=row.get("version").asLong();
 var edit=Map.of("version",version,"name","Teste manual","phone","51988880000","status","qualificado","nextAction","Agendar visita","nextContactAt","2026-12-20");mvc.perform(put("/api/desktop/capture/"+id).with(user("operator")).with(csrf()).contentType("application/json").content(json.writeValueAsString(edit))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("qualificado"));
 mvc.perform(put("/api/desktop/capture/"+id).with(user("operator")).with(csrf()).contentType("application/json").content(json.writeValueAsString(edit))).andExpect(status().isConflict());mvc.perform(post("/api/desktop/capture/"+id+"/notes").with(user("operator")).with(csrf()).contentType("application/json").content("{\"text\":\"Contato realizado\",\"actor\":\"forged\"}")).andExpect(status().isOk());var events=(List<?>)records.findById(id).orElseThrow().payload.get("captureEvents");assertEquals("operator",((Map<?,?>)events.get(events.size()-1)).get("actor"));assertEquals(sales,records.findByModuleOrderByIdAsc("vendas").size());assertEquals(cars,records.findByModuleOrderByIdAsc("estoque").size());
 }
}

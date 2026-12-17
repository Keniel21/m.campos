package br.com.mcampos.crm;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.mockito.Mockito.*;
import java.util.Map;
@WebMvcTest(controllers=CaptureController.class,properties={"app.capture-enabled=true","app.web-origin=http://localhost","app.storage-mode=local","server.servlet.session.cookie.secure=false"})
@ActiveProfiles("web") @Import({WebSecurity.class,PasswordConfig.class})
class CaptureSecurityTest {
 @Autowired MockMvc mvc;@MockitoBean SaleAttributionService attribution;@MockitoBean CaptureService service;@MockitoBean UserRepository users;
 @Test void publicFormCannotReadPrivateBoard()throws Exception{mvc.perform(get("/api/desktop/capture")).andExpect(status().isUnauthorized());mvc.perform(get("/api/public/capture")).andExpect(status().isOk()).andExpect(jsonPath("$.nonce").isString()).andExpect(jsonPath("$.items").doesNotExist());}
 @Test void publicSubmissionRequiresCsrfAndSessionNonce()throws Exception{mvc.perform(post("/api/public/capture").contentType("application/json").content("{}")).andExpect(status().isForbidden());mvc.perform(post("/api/public/capture").with(csrf()).contentType("application/json").content("{}")).andExpect(status().isBadRequest());verifyNoInteractions(service);}
 @Test void rejectsForeignOriginEvenWithCsrf()throws Exception{mvc.perform(post("/api/public/capture").with(csrf()).header("Origin","https://foreign.example").contentType("application/json").content("{}")).andExpect(status().isForbidden());verifyNoInteractions(service);}
 @Test void authenticatedBoardStillRequiresCsrfForWrites()throws Exception{when(service.board()).thenReturn(Map.of("items",java.util.List.of()));mvc.perform(get("/api/desktop/capture").with(user("operator"))).andExpect(status().isOk());mvc.perform(post("/api/desktop/capture").with(user("operator")).contentType("application/json").content("{}")).andExpect(status().isForbidden());}
 @Test void attributionEndpointsRequireLoginAndCsrf()throws Exception{mvc.perform(get("/api/desktop/capture/sales-review")).andExpect(status().isUnauthorized());mvc.perform(post("/api/desktop/capture/sales-review/sale").with(csrf()).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());mvc.perform(post("/api/desktop/capture/sales-review/sale").with(user("operator")).contentType("application/json").content("{}")).andExpect(status().isForbidden());verifyNoInteractions(attribution);}
 @Test void attributionReviewerComesFromSession()throws Exception{when(attribution.decide(eq("sale"),anyMap(),eq("operator"))).thenReturn(Map.of("state","confirmado"));mvc.perform(post("/api/desktop/capture/sales-review/sale").with(user("operator")).with(csrf()).contentType("application/json").content("{\"actor\":\"forged\"}")).andExpect(status().isOk());verify(attribution).decide(eq("sale"),anyMap(),eq("operator"));}
}

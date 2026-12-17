package br.com.mcampos.crm;
import java.util.*;
import java.security.Principal;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
@RestController @Profile("web")
class CaptureController {
 private final CaptureService service;private final SaleAttributionService attribution;private final boolean enabled;private final String whatsapp;private final boolean testMode;
 CaptureController(CaptureService service,SaleAttributionService attribution,@Value("${app.capture-enabled:false}")boolean enabled,@Value("${app.capture-whatsapp:}")String whatsapp,@Value("${app.capture-test-mode:true}")boolean testMode){this.attribution=attribution;this.testMode=testMode;this.service=service;this.enabled=enabled;if(!whatsapp.isBlank()&&!whatsapp.matches("[0-9]{10,15}"))throw new IllegalArgumentException("Capture WhatsApp must contain country code and digits only");this.whatsapp=whatsapp;}
 void check(){if(!enabled)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Captação indisponível neste ambiente.");}
 @GetMapping("/api/desktop/capture") Object board(){check();return service.board();}
 @PostMapping("/api/desktop/capture") Object create(@RequestBody Map<String,Object>b,Principal p){check();return service.save(null,b,p.getName());}
 @PutMapping("/api/desktop/capture/{id}") Object update(@PathVariable String id,@RequestBody Map<String,Object>b,Principal p){check();return service.save(id,b,p.getName());}
 @PostMapping("/api/desktop/capture/{id}/notes") Object note(@PathVariable String id,@RequestBody Map<String,Object>b,Principal p){check();service.note(id,b,p.getName());return Map.of("success",true);}
 @GetMapping("/api/desktop/capture/sales-review") Object salesReview(){check();return attribution.queue();}
 @GetMapping("/api/desktop/capture/sales-review/{id}") Object saleReview(@PathVariable String id){check();return attribution.inspect(id);}
 @PostMapping("/api/desktop/capture/sales-review/{id}") Object reviewSale(@PathVariable String id,@RequestBody Map<String,Object>b,Principal p){check();return attribution.decide(id,b,p.getName());}
 @SuppressWarnings("unchecked")
 private LinkedHashSet<String> nonces(HttpSession session){Object prior=session.getAttribute("captureNonces");if(prior instanceof LinkedHashSet<?>)return (LinkedHashSet<String>)prior;var result=new LinkedHashSet<String>();session.setAttribute("captureNonces",result);return result;}
 @GetMapping("/api/public/capture") Object form(HttpSession session){check();synchronized(session){var allowed=nonces(session);String nonce=UUID.randomUUID().toString();if(allowed.size()>=20)allowed.remove(allowed.iterator().next());allowed.add(nonce);return Map.of("nonce",nonce,"whatsapp",whatsapp,"testMode",testMode);}}
 @PostMapping("/api/public/capture") Object receive(@RequestBody Map<String,Object>b,HttpSession session){check();synchronized(session){String nonce=Objects.toString(b.get("nonce"),"");if(nonce.isBlank()||!nonces(session).contains(nonce))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Reabra o formulário e tente novamente.");service.receive(nonce,b);return Map.of("accepted",true);}}
}

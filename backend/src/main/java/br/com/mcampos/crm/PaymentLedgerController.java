package br.com.mcampos.crm;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController @Profile({"desktop","web"}) @RequestMapping("/api/desktop/crm/payments")
class PaymentLedgerController {
 private final PaymentLedger ledger;
 PaymentLedgerController(PaymentLedger ledger){this.ledger=ledger;}
 @GetMapping Object read(@RequestParam(required=false)String direction,@RequestParam(required=false)String status,@RequestParam(required=false)String start,@RequestParam(required=false)String end,@RequestParam(required=false)String before){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ledger.read(direction,status,start,end,before));}
 @PostMapping("/settings") Object configure(@RequestBody Map<String,String> input){ledger.configure(input.get("startDate"));return Map.of("success",true);}
 @PostMapping("/accounts") Object account(@RequestBody PaymentLedger.AccountRequest input){return Map.of("id",ledger.account(input));}
 @PostMapping("/accounts/{id}/active") Object active(@PathVariable String id,@RequestBody Map<String,Boolean> input){if(input.get("active")==null)throw CrmService.bad("Informe a situação da conta.");ledger.accountActive(id,input.get("active"));return Map.of("success",true);}
 @PostMapping("/titles") Object create(@RequestBody PaymentLedger.TitleRequest input){return Map.of("ids",ledger.create(input));}
 @PostMapping("/titles/{id}/settlements") Object settle(@PathVariable String id,@RequestBody PaymentLedger.SettlementRequest input){return Map.of("id",ledger.settle(id,input));}
 @GetMapping("/titles/{id}/settlements") Object settlements(@PathVariable String id){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ledger.settlements(id));}
 @PostMapping("/titles/{id}/cancel") Object cancel(@PathVariable String id,@RequestBody Map<String,String> input){ledger.cancel(id,input.get("reason"));return Map.of("success",true);}
 @PostMapping("/settlements/{id}/reverse") Object reverse(@PathVariable String id,@RequestBody PaymentLedger.ReverseRequest input){ledger.reverse(id,input);return Map.of("success",true);}
}

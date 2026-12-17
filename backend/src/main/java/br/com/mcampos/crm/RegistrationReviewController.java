package br.com.mcampos.crm;

import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile({"desktop","web"})
@RequestMapping("/api/desktop/crm/review")
class RegistrationReviewController {
    private final RegistrationReview review;
    RegistrationReviewController(RegistrationReview review) { this.review=review; }
    @GetMapping
    ResponseEntity<RegistrationReview.Report> read() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(review.read());
    }
}

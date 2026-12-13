package br.com.mcampos.crm;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Transaction-local, server-derived identity; never accepted from request JSON. */
@Component
class ChangeActor {
    private final JdbcTemplate jdbc;
    ChangeActor(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    void bind() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Audit requires a transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();
        String actor=auth!=null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken) ? auth.getName() : "Operador local / sistema";
        jdbc.queryForObject("select set_config('mcampos.actor',?,true)",String.class,actor);
    }
}

package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.Api;
import com.joao.vitrify.qa.QaConfig;
import com.joao.vitrify.qa.Session;
import io.restassured.response.Response;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * HANDOFF fase 1: "6ª tentativa errada em 1 min bloqueada". Roda por último (@Order) porque
 * gasta as tentativas do minuto de 127.0.0.1 — e, no fim, espera o Retry-After para devolver
 * o ambiente pronto para a suíte E2E.
 */
@Order(99)
@DisplayName("AUTH · rate limit do login")
class LoginRateLimitTest extends ApiTest {

    @Test
    @DisplayName("AUTH-05 passou de 5 tentativas no minuto: 429 com Retry-After, até a senha certa; depois volta")
    void rateLimit() {
        Response response = null;
        for (int attempt = 1; attempt <= 6; attempt++) {
            response = Api.attemptLogin(new Session(), QaConfig.adminEmail(), "senha-errada-" + attempt);
            if (response.statusCode() == 429) {
                break;
            }
            expectStatus(response, 401);
        }

        expectStatus(response, 429);
        long retryAfter = Api.retryAfterSeconds(response);
        assertThat(retryAfter).isBetween(1L, 60L);
        assertThat(response.jsonPath().getString("detail")).isNotBlank();
        // Bloqueado antes de conferir a senha: nem a certa passa.
        expectStatus(Api.attemptLogin(new Session(), QaConfig.adminEmail(), QaConfig.adminPassword()), 429);

        Api.sleep(Duration.ofSeconds(retryAfter + 1));

        expectStatus(Api.attemptLogin(new Session(), QaConfig.adminEmail(), QaConfig.adminPassword()), 200);
    }
}

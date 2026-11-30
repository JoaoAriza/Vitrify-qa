package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.Api;
import com.joao.vitrify.qa.QaConfig;
import com.joao.vitrify.qa.Session;
import com.joao.vitrify.qa.TestData;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/** HANDOFF §4.1 e §7: sessão com cookie HttpOnly + SameSite=Strict, CSRF por cookie, erro genérico. */
@Order(1)
@DisplayName("AUTH · login, sessão e CSRF")
class AuthTest extends ApiTest {

    @Test
    @DisplayName("AUTH-01 login abre a sessão (cookie HttpOnly e SameSite=Strict) e o logout fecha")
    void loginELogout() {
        Session session = new Session();

        Response login = Api.attemptLogin(session, QaConfig.adminEmail(), QaConfig.adminPassword());

        expectStatus(login, 200);
        assertThat(login.jsonPath().getString("email")).isEqualTo(QaConfig.adminEmail());
        List<String> setCookies = login.getHeaders().getValues("Set-Cookie");
        assertThat(setCookies).filteredOn(c -> c.startsWith("VITRIFY_SESSION="))
                .singleElement().asString()
                .contains("HttpOnly")
                .containsIgnoringCase("SameSite=Strict");
        expectStatus(session.request().get("/api/auth/me"), 200);

        Response logout = session.request().post("/api/auth/logout");
        assertThat(logout.statusCode()).as(logout.asString()).isIn(200, 204);
        expectStatus(session.request().get("/api/auth/me"), 401);
    }

    @Test
    @DisplayName("AUTH-02 senha errada e e-mail desconhecido dão o mesmo 401 (não revela se o e-mail existe)")
    void erroGenerico() {
        Response wrongPassword = Api.attemptLogin(new Session(), QaConfig.adminEmail(), "senha-errada");
        Response unknownEmail = Api.attemptLogin(new Session(), "ninguem@vitrify.test", "senha-errada");

        expectStatus(wrongPassword, 401);
        expectStatus(unknownEmail, 401);
        assertThat(wrongPassword.jsonPath().getString("detail"))
                .isNotBlank()
                .isEqualTo(unknownEmail.jsonPath().getString("detail"))
                .doesNotContain(QaConfig.adminEmail());
    }

    @Test
    @DisplayName("AUTH-03 sem sessão: 401 nas rotas da API e na prévia da vitrine")
    void semSessao() {
        Session anonymous = new Session();

        expectStatus(anonymous.request().get("/api/clients"), 401);
        expectStatus(anonymous.request().get("/api/reports/summary"), 401);
        expectStatus(anonymous.request().get("/preview/qualquer-slug"), 401);
    }

    @Test
    @DisplayName("AUTH-04 POST sem o header do CSRF: 403, mesmo logado")
    void csrf() {
        Response withoutToken = admin.json(TestData.clientJson(TestData.unique("Sem CSRF"), "Maringá", TestData.mobileBr()))
                .header(Session.SKIP_CSRF, "1")
                .post("/api/clients");

        expectStatus(withoutToken, 403);
        // A mesma sessão, com o token, passa: o 403 era só o CSRF.
        expectStatus(admin.json(TestData.clientJson(TestData.unique("Com CSRF"), "Maringá", TestData.mobileBr()))
                .post("/api/clients"), 201);
    }
}

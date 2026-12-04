package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.Api;
import com.joao.vitrify.qa.QaSettings;
import com.joao.vitrify.qa.Session;
import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeAll;

/**
 * Base dos testes de API: a sessão do admin (uma por JVM, por causa do rate limit de login)
 * e os passos que vários testes repetem — cadastrar, gerar vitrine, primeiro contato pela
 * Fila do dia, esperar a busca terminar.
 */
abstract class ApiTest {

    private static boolean prepared;

    protected static Session admin;

    @BeforeAll
    static void loginAndPrepare() {
        admin = Api.admin();
        synchronized (ApiTest.class) {
            if (!prepared) {
                QaSettings.openAllDay(admin);
                prepared = true;
            }
        }
    }

    /** Status + corpo na mensagem de erro: quando falha, já se vê o ProblemDetail. */
    protected static void expectStatus(Response response, int status) {
        assertThat(response.statusCode()).as(response.asString()).isEqualTo(status);
    }

    // ── Passos ───────────────────────────────────────────────────────────────

    protected static String createClient(String businessName, String city, String phone) {
        Response created = admin.json(TestData.clientJson(businessName, city, phone)).post("/api/clients");
        expectStatus(created, 201);
        return created.jsonPath().getString("id");
    }

    /** Padaria nova com as 3 vitrines geradas: pronta para o primeiro contato. */
    protected static String readyClient(String city) {
        String id = createClient(TestData.unique("Padaria"), city, TestData.mobileBr());
        generateShowcases(id);
        return id;
    }

    protected static JsonPath generateShowcases(String clientId) {
        Response generated = admin.request().post("/api/clients/" + clientId + "/showcases");
        expectStatus(generated, 201);
        return generated.jsonPath();
    }

    /** "Enviar agora": fixa na Fila do dia e abre o item (a trava inteira é revalidada). */
    protected static JsonPath firstContact(String clientId) {
        Response pinned = admin.request().post("/api/queue/pin/" + clientId);
        expectStatus(pinned, 200);
        Response opened = admin.request().post("/api/queue/items/" + pinned.jsonPath().getString("id") + "/open");
        expectStatus(opened, 200);
        return opened.jsonPath();
    }

    protected static JsonPath queueToday() {
        Response today = admin.request().get("/api/queue/today");
        expectStatus(today, 200);
        return today.jsonPath();
    }

    /** A busca roda em segundo plano: espera sair de RUNNING (até 30 s). */
    protected static JsonPath waitSearch(String searchId) {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            JsonPath search = admin.request().get("/api/searches/" + searchId).jsonPath();
            if (!"RUNNING".equals(search.getString("status"))) {
                return search;
            }
            Api.sleep(Duration.ofMillis(200));
        }
        throw new AssertionError("A busca " + searchId + " não terminou em 30 s");
    }

    /** A verificação na web começa quando a busca termina: espera as duas (até 30 s). */
    protected static JsonPath waitWebCheck(String searchId) {
        Instant deadline = Instant.now().plusSeconds(30);
        while (Instant.now().isBefore(deadline)) {
            JsonPath search = waitSearch(searchId);
            if (!search.getBoolean("webCheck.running")) {
                return search;
            }
            Api.sleep(Duration.ofMillis(200));
        }
        throw new AssertionError("A verificação na web da busca " + searchId + " não terminou em 30 s");
    }
}

package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * HANDOFF §4.6/§4.7 (fases 6 e 7): resultado só depois do contato, vídeo só depois do aceite
 * (regra 10), e os relatórios — filtrados por uma cidade só deste teste, os números são exatos.
 */
@Order(6)
@DisplayName("RES/REL · resultado e relatórios")
class OutcomeReportTest extends ApiTest {

    private static Response outcome(String clientId, String result) {
        return admin.json("{\"result\":\"%s\"}".formatted(result)).put("/api/clients/" + clientId + "/outcome");
    }

    @Test
    @DisplayName("RES-01 resultado só depois do primeiro contato")
    void resultadoAntesDoContato() {
        String clientId = readyClient(TestData.city());

        Response early = outcome(clientId, "AMOSTRA_ACEITA");

        assertThat(early.statusCode()).as(early.asString()).isIn(400, 409);
        assertThat(early.jsonPath().getString("detail")).isNotBlank();
    }

    @Test
    @DisplayName("RES-02 vídeo só depois do aceite (regra 10); aceite registrado vai para a timeline")
    void videoSoDepoisDoAceite() {
        String clientId = readyClient(TestData.city());
        firstContact(clientId);

        Response beforeAccept = admin.request().post("/api/clients/" + clientId + "/send-video");
        expectStatus(beforeAccept, 409);
        assertThat(beforeAccept.jsonPath().getString("detail")).contains("aceitar a amostra");

        Response accepted = outcome(clientId, "AMOSTRA_ACEITA");
        expectStatus(accepted, 200);
        assertThat(admin.request().get("/api/clients/" + clientId).jsonPath().getString("status"))
                .isEqualTo("AMOSTRA_ACEITA");
        Response timeline = admin.request().get("/api/clients/" + clientId + "/timeline");
        expectStatus(timeline, 200);
        assertThat(timeline.asString()).contains("AMOSTRA_ACEITA");
        // Aceitou, mas o vídeo ainda não existe (o worker de vídeo fica desligado no ambiente de
        // teste): continua 409, agora pelo vídeo — não mais pela regra do aceite.
        Response noVideo = admin.request().post("/api/clients/" + clientId + "/send-video");
        expectStatus(noVideo, 409);
        assertThat(noVideo.jsonPath().getString("detail")).doesNotContain("aceitar a amostra");
    }

    @Test
    @DisplayName("REL-01 resumo e funil contam exatamente o que aconteceu na cidade do teste")
    void resumoEFunil() {
        String city = TestData.city();
        String accepted = readyClient(city);
        String noAnswer = readyClient(city);
        readyClient(city); // cadastrado com vitrine, sem contato
        firstContact(accepted);
        firstContact(noAnswer);
        expectStatus(outcome(accepted, "AMOSTRA_ACEITA"), 200);
        Response summary = admin.request().queryParam("city", city).get("/api/reports/summary");

        expectStatus(summary, 200);
        JsonPath s = summary.jsonPath();
        assertThat(s.getLong("registered")).isEqualTo(3);
        // Conta gerações (cliente × versão), não modelos: um "Gerar vitrines" por cadastro.
        assertThat(s.getLong("showcasesGenerated")).isEqualTo(3);
        assertThat(s.getLong("sent")).isEqualTo(2);
        assertThat(s.getLong("accepted")).isEqualTo(1);
        assertThat(s.getDouble("acceptRate")).isEqualTo(50.0); // em %
        assertThat(s.getLong("refused")).isZero();

        Response funnel = admin.request().queryParam("city", city).get("/api/reports/funnel");
        expectStatus(funnel, 200);
        List<Map<String, Object>> steps = funnel.jsonPath().getList("$");
        // encontrados (só leads de busca no Google: 0 aqui, cadastros manuais) → cadastrados →
        // com vitrine → primeiro contato → responderam (aceite conta como resposta) → aceitaram → fecharam
        assertThat(steps).extracting(step -> ((Number) step.get("count")).longValue())
                .containsExactly(0L, 3L, 3L, 2L, 1L, 1L, 0L);
    }

    @Test
    @DisplayName("REL-03 todos os quadros da página de Relatórios respondem, até num período sem envio nenhum")
    void todosOsQuadros() {
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo"));
        // O período padrão da tela (últimos 30 dias) e um sem dado nenhum: a média de "liberação →
        // envio" vinha nula do banco e o quadro da Fila do dia dava 500.
        for (String[] period : new String[][] {{today.minusDays(29).toString(), today.toString()},
                {"2020-01-01", "2020-01-31"}}) {
            for (String report : List.of("summary", "funnel", "by-dimension?dim=template", "refusal-reasons",
                    "timeseries?granularity=week", "send-timing", "queue", "maps-usage?months=12")) {
                String[] parts = report.split("\\?");
                var request = admin.request().queryParam("from", period[0]).queryParam("to", period[1]);
                if (parts.length > 1) {
                    String[] param = parts[1].split("=");
                    request = request.queryParam(param[0], param[1]);
                }
                Response response = request.get("/api/reports/" + parts[0]);
                assertThat(response.statusCode()).as(report + " " + period[0] + " → " + response.asString())
                        .isEqualTo(200);
            }
        }
    }

    @Test
    @DisplayName("REL-02 CSV dos meus dados: UTF-8 com BOM, ';' e telefone protegido contra fórmula")
    void csv() {
        String city = TestData.city();
        String name = TestData.unique("Padaria CSV");
        String phone = TestData.mobileBr();
        createClient(name, city, phone);

        Response csv = admin.request()
                .queryParam("type", "clientes")
                .queryParam("city", city)
                .get("/api/reports/export.csv");

        expectStatus(csv, 200);
        assertThat(csv.contentType()).startsWith("text/csv");
        byte[] bytes = csv.asByteArray();
        assertThat(bytes).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);
        String text = new String(bytes, StandardCharsets.UTF_8);
        assertThat(text.lines().findFirst().orElseThrow()).contains(";");
        assertThat(text.lines().filter(line -> line.contains(name)))
                .singleElement().asString()
                .contains("'+" + TestData.digits(phone).substring(0, 2));
    }
}

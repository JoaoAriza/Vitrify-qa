package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.QaSettings;
import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * HANDOFF §4.5 e §4.9 (fases 4 e 4b): o primeiro contato só sai pela Fila do dia, a trava é
 * do backend (limite, "não contatar"), o link do WhatsApp Web leva a mensagem no idioma do cliente e o
 * "desfazer" devolve a vaga.
 */
@Order(5)
@DisplayName("FIL · Fila do dia e contato pelo WhatsApp")
class QueueContactTest extends ApiTest {

    @Test
    @DisplayName("FIL-01 sem o primeiro contato, o link direto do WhatsApp é recusado: ele só sai pela Fila")
    void linkDiretoRecusado() {
        String clientId = readyClient(TestData.city());

        Response link = admin.request().get("/api/clients/" + clientId + "/whatsapp-link");

        expectStatus(link, 409);
        assertThat(link.jsonPath().getString("detail")).contains("Fila do dia");
    }

    @Test
    @DisplayName("FIL-02 \"Enviar agora\": a Fila revalida a trava e devolve o link do WhatsApp Web com a mensagem em pt-BR e o PNG")
    void enviarAgora() {
        String phone = TestData.mobileBr();
        String name = TestData.unique("Padaria Aurora");
        String clientId = createClient(name, TestData.city(), phone);
        generateShowcases(clientId);

        JsonPath opened = firstContact(clientId);

        String waUrl = opened.getString("waUrl");
        String prefix = "https://web.whatsapp.com/send?phone=" + TestData.digits(phone) + "&text=";
        assertThat(waUrl).startsWith(prefix);
        String text = URLDecoder.decode(waUrl.substring(prefix.length()), StandardCharsets.UTF_8);
        assertThat(text).isEqualTo(opened.getString("message")).contains(name);
        assertThat(opened.getString("locale")).isEqualTo("pt-BR");
        Response png = admin.request().get(opened.getString("pngUrl"));
        expectStatus(png, 200);
        assertThat(png.contentType()).isEqualTo("image/png");
        assertThat(admin.request().get("/api/clients/" + clientId).jsonPath().getString("status")).isEqualTo("ENVIADO");
        // Depois do primeiro contato, o link direto (follow-up) passa a valer.
        expectStatus(admin.request().get("/api/clients/" + clientId + "/whatsapp-link"), 200);
    }

    @Test
    @DisplayName("FIL-03 \"desfazer\" em até 10 s: o envio deixa de contar e a vaga volta")
    void desfazer() {
        String clientId = readyClient(TestData.city());
        long before = queueToday().getLong("sentToday");

        JsonPath opened = firstContact(clientId);
        assertThat(queueToday().getLong("sentToday")).isEqualTo(before + 1);

        Response undone = admin.request().post("/api/queue/items/" + opened.getString("itemId") + "/undo");

        expectStatus(undone, 200);
        assertThat(undone.jsonPath().getLong("sentToday")).isEqualTo(before);
        assertThat(undone.jsonPath().getString("items.find { it.id == '%s' }.status".formatted(opened.getString("itemId"))))
                .isIn("NA_FILA", "LIBERADO");
    }

    @Test
    @DisplayName("FIL-04 limite diário: com o limite igual ao que já saiu hoje, o próximo é recusado (409)")
    void limiteDiario() {
        firstContact(readyClient(TestData.city()));
        long sentToday = queueToday().getLong("sentToday");
        String next = readyClient(TestData.city());
        QaSettings.sendLimits(admin, (int) Math.min(sentToday, 50));
        try {
            Response refused = admin.request().post("/api/queue/pin/" + next);

            expectStatus(refused, 409);
            assertThat(refused.jsonPath().getString("detail")).contains("Limite de " + sentToday);
        } finally {
            QaSettings.sendLimits(admin, 50);
        }
    }

    @Test
    @DisplayName("FIL-05 \"não contatar\" (pedido de parada) bloqueia o envio na hora")
    void naoContatar() {
        String clientId = readyClient(TestData.city());
        Response added = admin.json("{\"reason\":\"Pediu para não receber mensagens (QA)\"}")
                .post("/api/clients/" + clientId + "/do-not-contact");
        expectStatus(added, 201);

        Response refused = admin.request().post("/api/queue/pin/" + clientId);

        expectStatus(refused, 409);
        assertThat(refused.jsonPath().getString("detail")).contains("não contatar");
    }

    @Test
    @DisplayName("FIL-06 primeiro contato só com texto: pede para mandar o vídeo, sem imagem e sem frase de benefícios")
    void primeiroContatoSoTexto() {
        QaSettings.firstContactMode(admin, "TEXTO");
        try {
            JsonPath opened = firstContact(readyClient(TestData.city()));

            assertThat(opened.getString("firstContactMode")).isEqualTo("TEXTO");
            assertThat(opened.getString("pngUrl")).isNull();
            assertThat(opened.getString("followUp")).isNull();
            assertThat(opened.getString("message")).contains(QaSettings.SENDER_NAME).contains("Posso mandar um vídeo curto");
        } finally {
            QaSettings.firstContactMode(admin, "IMAGEM");
        }
    }
}

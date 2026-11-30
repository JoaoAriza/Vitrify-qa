package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/** HANDOFF §4.3 e fase 2: cadastro manual, telefone/idioma deduzidos, validação, foto segura. */
@Order(2)
@DisplayName("CLI · cadastro do cliente")
class ClientTest extends ApiTest {

    @Test
    @DisplayName("CLI-01 cadastro normaliza o telefone (E.164, celular) e deduz idioma e fuso pelo país")
    void cadastro() {
        String phone = TestData.mobileBr();
        String national = phone.substring(4); // "44 99XXX-XXXX", como se digita no Brasil
        String name = TestData.unique("Padaria Pão Quente");

        Response created = admin.json(TestData.clientJson(name, "Maringá", national)).post("/api/clients");

        expectStatus(created, 201);
        JsonPath client = created.jsonPath();
        assertThat(client.getString("phoneE164")).isEqualTo("+" + TestData.digits(phone));
        assertThat(client.getString("phoneType")).isEqualTo("MOBILE");
        assertThat(client.getBoolean("whatsappEnabled")).isTrue();
        assertThat(client.getString("locale")).isEqualTo("pt-BR");
        assertThat(client.getString("timeZone")).isEqualTo("America/Sao_Paulo");
        assertThat(client.getString("source")).isEqualTo("MANUAL");
        assertThat(client.getString("status")).isEqualTo("NOVO");

        Response fetched = admin.request().get("/api/clients/" + client.getString("id"));
        expectStatus(fetched, 200);
        assertThat(fetched.jsonPath().getString("businessName")).isEqualTo(name);
    }

    @Test
    @DisplayName("CLI-02 campos obrigatórios: 400 em ProblemDetail com o erro de cada campo")
    void validacao() {
        Response response = admin.json("{}").post("/api/clients");

        expectStatus(response, 400);
        assertThat(response.contentType()).startsWith("application/problem+json");
        assertThat(response.jsonPath().getMap("errors"))
                .containsKeys("businessName", "category", "countryCode", "city", "phone", "theme");
    }

    @Test
    @DisplayName("CLI-03 editar e excluir o cadastro")
    void editarEExcluir() {
        String phone = TestData.mobileBr();
        String name = TestData.unique("Padaria Trigo");
        String id = createClient(name, "Maringá", phone);

        Response updated = admin.json(TestData.clientJson(name, "Sarandi", phone)).put("/api/clients/" + id);
        expectStatus(updated, 200);
        assertThat(updated.jsonPath().getString("city")).isEqualTo("Sarandi");

        Response deleted = admin.request().delete("/api/clients/" + id);
        assertThat(deleted.statusCode()).as(deleted.asString()).isIn(200, 204);
        expectStatus(admin.request().get("/api/clients/" + id), 404);
    }

    @Test
    @DisplayName("CLI-04 foto: arquivo com extensão falsa é recusado; imagem de verdade é aceita e re-codificada")
    void foto() throws IOException {
        String id = createClient(TestData.unique("Padaria Foto"), "Maringá", TestData.mobileBr());

        Response fake = admin.request()
                .multiPart("photo", "foto.jpg", "isto não é uma imagem".getBytes(StandardCharsets.UTF_8), "image/jpeg")
                .post("/api/clients/" + id + "/photo");
        assertThat(fake.statusCode()).as(fake.asString()).isBetween(400, 499);
        assertThat(admin.request().get("/api/clients/" + id).jsonPath().getBoolean("hasPhoto")).isFalse();

        byte[] png = samplePng();
        Response real = admin.request()
                .multiPart("photo", "fachada.png", png, "image/png")
                .post("/api/clients/" + id + "/photo");
        expectStatus(real, 200);
        assertThat(real.jsonPath().getBoolean("hasPhoto")).isTrue();

        Response stored = admin.request().get("/api/clients/" + id + "/photo");
        expectStatus(stored, 200);
        assertThat(stored.contentType()).startsWith("image/");
        // Re-codificada no servidor (remove metadados): não é o mesmo arquivo que subiu.
        assertThat(Arrays.equals(stored.asByteArray(), png)).isFalse();
    }

    private static byte[] samplePng() throws IOException {
        BufferedImage image = new BufferedImage(640, 480, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0x0f766e));
        g.fillRect(0, 0, 640, 480);
        g.setColor(Color.WHITE);
        g.fillOval(200, 120, 240, 240);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}

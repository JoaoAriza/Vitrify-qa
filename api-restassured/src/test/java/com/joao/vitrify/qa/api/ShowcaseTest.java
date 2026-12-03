package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.joao.vitrify.qa.Json;
import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/** HANDOFF §4.4 e fase 3: 3 modelos, PNG desktop/mobile, ZIP, nada de XSS, composição e privacidade. */
@Order(3)
@DisplayName("VIT · vitrines")
class ShowcaseTest extends ApiTest {

    @Test
    @DisplayName("VIT-01 gera os 3 modelos, com PNG desktop de 1440 px e mobile de 390 px em 2x")
    void tresModelos() {
        String id = createClient(TestData.unique("Barbearia Navalha"), "Maringá", TestData.mobileBr());

        JsonPath generated = generateShowcases(id);

        List<String> templates = generated.getList("showcases.templateCode");
        assertThat(templates).hasSize(3).doesNotHaveDuplicates();
        assertThat(generated.getList("problems")).isEmpty();
        String showcaseId = generated.getString("showcases[0].id");

        Response desktop = admin.request().get("/api/showcases/" + showcaseId + "/png?device=desktop");
        Response mobile = admin.request().get("/api/showcases/" + showcaseId + "/png?device=mobile");
        expectStatus(desktop, 200);
        expectStatus(mobile, 200);
        assertThat(desktop.contentType()).isEqualTo("image/png");
        assertThat(pngWidth(desktop.asByteArray())).isEqualTo(1440);
        assertThat(pngWidth(mobile.asByteArray())).isEqualTo(780);
    }

    @Test
    @DisplayName("VIT-02 nome do estabelecimento com <script> sai escapado na vitrine (regra 6)")
    void xss() {
        String name = "Padaria <script>alert('xss')</script> " + TestData.RUN;
        String id = createClient(name, "Maringá", TestData.mobileBr());
        JsonPath generated = generateShowcases(id);

        for (String previewUrl : generated.<String>getList("showcases.previewUrl")) {
            Response preview = admin.request().get(previewUrl);
            expectStatus(preview, 200);
            assertThat(preview.contentType()).startsWith("text/html");
            assertThat(preview.asString())
                    .doesNotContain("<script>alert('xss')")
                    .contains("&lt;script&gt;");
        }
    }

    @Test
    @DisplayName("VIT-03 ZIP do site pronto para publicar, com o index.html")
    void zip() throws IOException {
        String id = createClient(TestData.unique("Floricultura Ipê"), "Maringá", TestData.mobileBr());
        String zipUrl = generateShowcases(id).getString("showcases[0].zipUrl");

        Response zip = admin.request().get(zipUrl);

        expectStatus(zip, 200);
        assertThat(zip.contentType()).isEqualTo("application/zip");
        List<String> entries = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip.asByteArray()))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.add(entry.getName());
            }
        }
        assertThat(entries).anyMatch(name -> name.endsWith("index.html"));
    }

    @Test
    @DisplayName("VIT-04 composição do serviço em lista, um preço por variação e a categoria no idioma do cliente")
    void composicao() {
        for (String html : carWashPages()) {
            assertThat(html)
                    .contains("<span>Exterior wash</span>", "<span>Vacuum cleaning</span>")
                    .contains(">Small car £80<", ">SUV £110<")
                    .contains("Car wash").doesNotContain("Lava-rápido");
        }
    }

    @Test
    @DisplayName("VIT-05 aviso de privacidade no rodapé, com a lei e a autoridade do país; nada de script, formulário ou iframe")
    void privacidade() {
        for (String html : carWashPages()) {
            assertThat(html)
                    .contains("id=\"privacidade\"", "UK GDPR", ">ICO</a>", "Company No. 01234567")
                    // O que o aviso diz do site tem que ser verdade.
                    .doesNotContainIgnoringCase("<script").doesNotContainIgnoringCase("<form")
                    .doesNotContainIgnoringCase("<iframe");
        }
    }

    @Test
    @DisplayName("VIT-06 nenhum vídeo sozinho: o dono escolhe a vitrine, e escolher outra tira o vídeo da primeira")
    void videoSoDaEscolhida() {
        String id = createClient(TestData.unique("Studio Aurora"), "Maringá", TestData.mobileBr());
        JsonPath generated = generateShowcases(id);
        assertThat(generated.<String>getList("showcases.videoStatus")).containsOnlyNulls();
        String first = generated.getString("showcases[0].id");
        String second = generated.getString("showcases[1].id");

        // O worker de vídeo está desligado no ambiente de teste: o pedido fica na fila.
        Response chosen = admin.request().post("/api/showcases/" + first + "/video");
        expectStatus(chosen, 202);
        assertThat(chosen.jsonPath().getString("videoStatus")).isEqualTo("PENDENTE");
        assertThat(withVideo(id)).containsExactly(first);

        expectStatus(admin.request().post("/api/showcases/" + second + "/video"), 202);
        assertThat(withVideo(id)).containsExactly(second);

        // Versão nova: volta a esperar a escolha, e a antiga não gera mais vídeo.
        generateShowcases(id);
        assertThat(withVideo(id)).containsExactly(second);
        expectStatus(admin.request().post("/api/showcases/" + first + "/video"), 409);
    }

    /** As vitrines do cliente, de todas as versões, que têm vídeo pedido. */
    private static List<String> withVideo(String clientId) {
        Response list = admin.request().get("/api/clients/" + clientId + "/showcases");
        expectStatus(list, 200);
        return list.jsonPath().getList("findAll { it.videoStatus != null }.id");
    }

    /** As 3 vitrines de um lava-rápido britânico com composição, dois preços e dados legais. */
    private static List<String> carWashPages() {
        Response created = admin.json("""
                        {"businessName":%s,"category":"Lava-rápido","countryCode":"GB","city":"Birmingham","phone":%s,
                         "legalInfo":"Company No. 01234567",
                         "services":[{"name":"Gold","price":"Small car £80 | SUV £110",
                                      "includes":["Exterior wash","Vacuum cleaning"]}],
                         "theme":{"primary":"#0f766e","mode":"light","fontPair":"moderna"}}"""
                        .formatted(Json.str(TestData.unique("Gold Car Care")), Json.str(TestData.mobileUk())))
                .post("/api/clients");
        expectStatus(created, 201);
        List<String> pages = generateShowcases(created.jsonPath().getString("id"))
                .<String>getList("showcases.previewUrl").stream()
                .map(url -> admin.request().get(url).asString()).toList();
        assertThat(pages).hasSize(3);
        return pages;
    }

    /** Largura no cabeçalho IHDR do PNG (bytes 16–19). */
    private static int pngWidth(byte[] png) {
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        return ByteBuffer.wrap(png, 16, 4).getInt();
    }
}

package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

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

/** HANDOFF §4.4 e fase 3: 3 modelos, PNG desktop/mobile, ZIP, nada de XSS na vitrine. */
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

    /** Largura no cabeçalho IHDR do PNG (bytes 16–19). */
    private static int pngWidth(byte[] png) {
        assertThat(png).startsWith((byte) 0x89, (byte) 'P', (byte) 'N', (byte) 'G');
        return ByteBuffer.wrap(png, 16, 4).getInt();
    }
}

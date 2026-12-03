package com.joao.vitrify.qa.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.BDDAssertions.then;

import com.joao.vitrify.qa.Api;
import com.joao.vitrify.qa.QaConfig;
import com.joao.vitrify.qa.Session;
import com.joao.vitrify.qa.TestData;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A lista que o cliente manda no WhatsApp vira serviços com composição, pela tela do cadastro. */
@DisplayName("E2E · colar lista de serviços")
class ColarListaTest extends E2eTest {

    private static final String LIST = """
            GOLD
            Price: Small Car €120 | SUV €150

            Services Included:
            • Exterior cleaning
            • Vacuum cleaning

            PLATINUM – €200
            Includes:
            Everything in Gold
            Machine polish
            """;

    @Test
    @DisplayName("E2E-03 colar lista → prévia → salvar: nome, preços e composição ficam no cadastro")
    void colarLista() {
        Session admin = Api.admin();
        Response created = admin.json(TestData.clientJson(TestData.unique("Lava-rápido"), TestData.city(), TestData.mobileBr()))
                .post("/api/clients");
        then(created.statusCode()).as(created.asString()).isEqualTo(201);
        String clientId = created.jsonPath().getString("id");
        loginUi(QaConfig.adminEmail(), QaConfig.adminPassword());
        assertThat(page).hasURL(QaConfig.frontendUrl() + "/");

        page.navigate("/clientes/" + clientId);
        button("Colar lista (serviços ou cardápio)").click();
        page.getByLabel("Cole a lista (uma linha por item)").fill(LIST);
        Locator preview = page.getByRole(AriaRole.REGION, new Page.GetByRoleOptions().setName("Como vai ficar"));
        assertThat(preview.getByRole(AriaRole.LISTITEM)).hasText(new String[] {
            "GOLD — Small Car €120 | SUV €150 Inclui: Exterior cleaning, Vacuum cleaning",
            "PLATINUM — €200 Inclui: Everything in Gold, Machine polish"});
        button("Adicionar à lista").click();
        button("Salvar alterações").click();
        // O aviso de salvo só aparece com o formulário limpo, depois da resposta do backend.
        assertThat(page.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("salv"))).isVisible();

        JsonPath client = admin.request().get("/api/clients/" + clientId).jsonPath();
        then(client.getList("services.name")).containsExactly("GOLD", "PLATINUM");
        then(client.getList("services.price")).containsExactly("Small Car €120 | SUV €150", "€200");
        then(client.getList("services[0].includes")).containsExactly("Exterior cleaning", "Vacuum cleaning");
        then(client.getList("services[1].includes")).containsExactly("Everything in Gold", "Machine polish");
    }

    private Locator button(String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }
}

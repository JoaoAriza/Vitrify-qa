package com.joao.vitrify.qa.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.BDDAssertions.then;

import com.joao.vitrify.qa.Api;
import com.joao.vitrify.qa.FakeGoogle;
import com.joao.vitrify.qa.QaConfig;
import com.joao.vitrify.qa.QaSettings;
import com.joao.vitrify.qa.Session;
import com.joao.vitrify.qa.TestData;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.LocatorAssertions;
import com.microsoft.playwright.options.AriaRole;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * HANDOFF §8, fase 9: "login → busca mockada → importar → gerar vitrine → link WhatsApp →
 * resultado → relatório", tudo pela tela, no navegador de verdade.
 */
@DisplayName("E2E · jornada completa")
class JornadaCompletaTest extends E2eTest {

    private static Locator button(Page page, String name) {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    private static Locator link(Page page, String name) {
        return page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName(name).setExact(true));
    }

    @Test
    @DisplayName("E2E-01 login → busca (Google simulado, aba nova) → importar → vitrines → WhatsApp → resultado → relatório")
    void jornada() {
        Session admin = Api.admin();
        QaSettings.openAllDay(admin);
        FakeGoogle google = FakeGoogle.reset();
        String city = TestData.city();
        List<FakeGoogle.Place> places = List.of(
                FakeGoogle.place(TestData.unique("Padaria Jornada"), city),
                FakeGoogle.place(TestData.unique("Panificadora Estrela"), city, "https://www.estrela-paes.com.br/"),
                FakeGoogle.place(TestData.unique("Padaria Bom Dia"), city));
        google.searchReturns(List.of(places));
        FakeGoogle.Place lead = places.getFirst();
        google.detailsReturn(lead, "\"delivery\":true,\"takeout\":true,\"dineIn\":true,"
                + "\"accessibilityOptions\":{\"wheelchairAccessibleEntrance\":true}");

        // 1. Login pela tela
        loginUi(QaConfig.adminEmail(), QaConfig.adminPassword());
        assertThat(page).hasURL(QaConfig.frontendUrl() + "/");

        // 2. Busca: os resultados abrem numa aba nova (aberta no próprio clique)
        page.navigate("/buscas");
        page.getByLabel("Estado / região").fill("PR");
        page.getByLabel("Cidade", new Page.GetByLabelOptions().setExact(true)).fill(city);
        page.getByLabel("Tipo de estabelecimento").selectOption("bakery");
        Page results = context.waitForPage(() -> button(page, "Buscar").click());
        results.waitForURL(Pattern.compile("/buscas/[0-9a-f-]{36}$"));
        assertThat(results.getByRole(AriaRole.STATUS).filter(new Locator.FilterOptions().setHasText("resultado(s)")))
                .containsText("Concluída · 3 resultado(s)");
        then(google.searchRequests()).isEqualTo(1);
        // Coluna Website: o endereço como o Maps mostra, abrindo em aba nova.
        Locator withSite = results.getByRole(AriaRole.ROW).filter(new Locator.FilterOptions().setHasText(places.get(1).name()));
        assertThat(withSite.getByRole(AriaRole.LINK, new Locator.GetByRoleOptions().setName("estrela-paes.com.br")))
                .hasAttribute("target", "_blank");

        // 3. Importar o lead: vira cadastro e abre o formulário pré-preenchido
        Locator row = results.getByRole(AriaRole.ROW).filter(new Locator.FilterOptions().setHasText(lead.name()));
        button(results, "Importar").and(row.getByRole(AriaRole.BUTTON)).click();
        results.waitForURL(Pattern.compile("/clientes/[0-9a-f-]{36}$"));
        String clientId = results.url().substring(results.url().lastIndexOf('/') + 1);
        assertThat(results.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setLevel(1))).hasText(lead.name());

        // 4. Vitrines: os 3 modelos. Passo pesado no servidor (renderiza os 3 e tira os PNGs; com o
        // backend recém-iniciado, ainda sobe o Chromium dele): até 60 s.
        link(results, "Vitrines").click();
        button(results, "Gerar vitrines").click();
        assertThat(results.getByLabel(Pattern.compile("^Abrir a vitrine .+ em nova aba$")))
                .hasCount(3, new LocatorAssertions.HasCountOptions().setTimeout(60_000));
        // A vitrine vem completa: destaques, comodidades da aba "Sobre" e a nota do Google.
        String previewUrl = admin.request().get("/api/clients/" + clientId + "/showcases")
                .jsonPath().getString("[0].previewUrl");
        then(admin.request().get(previewUrl).asString())
                .contains("4,7 no Google", "Entrega · Para viagem · Refeição no local", "id=\"comodidades\"",
                        "Entrada acessível para cadeira de rodas", "Ver avaliações no Google");

        // Nenhum vídeo sozinho: só o modelo escolhido entra na fila (o worker está desligado no teste).
        then(results.getByText("Na fila para gerar.").count()).isZero();
        button(results, "Gerar vídeo do modelo Moderno").click();
        assertThat(results.getByText("Na fila para gerar.")).hasCount(1);
        assertThat(results.getByText("O vídeo está no Moderno.")).hasCount(2);

        // 5. Contato: "Enviar agora" passa pela Fila e abre o WhatsApp (simulado) com o texto em pt-BR
        link(results, "Contato").click();
        Locator send = button(results, "Enviar agora");
        assertThat(send).isEnabled();
        Page whatsapp = context.waitForPage(send::click);
        whatsapp.waitForURL("https://web.whatsapp.com/send?**");
        URI wa = URI.create(whatsapp.url());
        String query = "phone=" + TestData.digits(lead.phone()) + "&text=";
        then(wa.getRawQuery()).startsWith(query);
        String message = URLDecoder.decode(wa.getRawQuery().substring(query.length()), StandardCharsets.UTF_8);
        then(message).contains(lead.name());
        whatsapp.close();
        then(admin.request().get("/api/clients/" + clientId).jsonPath().getString("status")).isEqualTo("ENVIADO");

        // 6. Histórico: o cliente aceitou a amostra
        link(results, "Histórico").click();
        Locator form = results.getByRole(AriaRole.FORM, new Page.GetByRoleOptions().setName("Registrar resultado"));
        button(results, "Registrar resultado").and(form.getByRole(AriaRole.BUTTON)).click();
        assertThat(form.getByRole(AriaRole.STATUS)).hasText("Resultado registrado: amostra aceita.");
        then(admin.request().get("/api/clients/" + clientId).jsonPath().getString("status")).isEqualTo("AMOSTRA_ACEITA");

        // 7. Relatórios, filtrados pela cidade do lead: 1 primeiro contato, 1 aceite
        link(results, "Relatórios").click();
        Locator cityFilter = results.getByLabel("Cidade", new Page.GetByLabelOptions().setExact(true));
        cityFilter.fill(city);
        cityFilter.press("Enter"); // o filtro de texto vale no Enter ou ao sair do campo
        assertThat(tile(results, "Cadastrados")).hasText(Pattern.compile("^Cadastrados\\s*1$"));
        assertThat(tile(results, "Primeiros contatos")).hasText(Pattern.compile("^Primeiros contatos\\s*1$"));
        assertThat(tile(results, "Aceite da amostra")).hasText(Pattern.compile("^Aceite da amostra\\s*100\\D*1 de 1$"));
    }

    /**
     * O quadro de um KPI: o bloco cujo filho direto é o rótulo (o mesmo texto também aparece
     * no gráfico e na tabela do funil, que não são quadros).
     */
    private static Locator tile(Page page, String label) {
        return page.locator("div:has(> span:text-is(\"" + label + "\"))");
    }
}

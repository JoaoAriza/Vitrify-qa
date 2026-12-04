package com.joao.vitrify.qa.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.joao.vitrify.qa.FakeGoogle;
import com.joao.vitrify.qa.Json;
import com.joao.vitrify.qa.QaConfig;
import com.joao.vitrify.qa.TestData;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;

/**
 * HANDOFF §4.2, fases 5 e 8, contra o Google simulado: 60 resultados em 3 páginas, field mask
 * exato, chave só no header, importação, trava de cota no limite e a cidade inteira em grade.
 */
@Order(4)
@DisplayName("BUS · busca no Google (simulado)")
class SearchTest extends ApiTest {

    /** HANDOFF §4.2: o field mask fixo (SKU Text Search Enterprise; nada de reviews nem photos). */
    static final String FIELD_MASK = "places.id,places.displayName,places.formattedAddress,"
            + "places.addressComponents,places.primaryType,places.businessStatus,"
            + "places.internationalPhoneNumber,places.websiteUri,places.rating,places.userRatingCount,"
            + "places.regularOpeningHours,places.googleMapsUri,places.location,nextPageToken";

    private FakeGoogle google;

    @BeforeEach
    void fakeGoogle() {
        google = FakeGoogle.reset();
    }

    private static String searchJson(String city, String extra) {
        return """
                {"countryCode":"BR","region":"PR","city":%s,"categoryLabel":"padaria","placesType":"bakery",
                 "filters":{"semSite":false,"comTelefone":false,"notaMin":null,"minAvaliacoes":null}%s}"""
                .formatted(Json.str(city), extra);
    }

    private static String startSearch(String body) {
        Response created = admin.json(body).post("/api/searches");
        expectStatus(created, 201);
        return created.jsonPath().getString("id");
    }

    @Test
    @DisplayName("BUS-01 3 páginas viram 60 resultados, com o field mask exato e a chave só no header")
    void tresPaginas() {
        String city = TestData.city();
        List<FakeGoogle.Place> places = FakeGoogle.places(60, city);
        google.searchReturns(List.of(places.subList(0, 20), places.subList(20, 40), places.subList(40, 60)));

        JsonPath search = waitSearch(startSearch(searchJson(city, "")));

        assertThat(search.getString("status")).isEqualTo("DONE");
        assertThat(search.getString("error")).isNull();
        assertThat(search.getInt("resultsCount")).isEqualTo(60);
        assertThat(search.getInt("requestsUsed")).isEqualTo(3);
        assertThat(google.searchRequests()).isEqualTo(3);
        for (LoggedRequest request : google.searchRequestsLogged()) {
            assertThat(request.getHeader("X-Goog-FieldMask")).isEqualTo(FIELD_MASK);
            assertThat(request.getHeader("X-Goog-Api-Key")).isEqualTo(QaConfig.fakeGoogleApiKey());
            assertThat(request.getUrl()).doesNotContain("key=");
        }
        Response results = admin.request().get("/api/searches/" + search.getString("id") + "/results");
        expectStatus(results, 200);
        assertThat(results.jsonPath().getList("placeId")).hasSize(60).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("BUS-02 importar vira cliente MAPS pré-preenchido, com as comodidades e a nota do Google; de novo liga ao mesmo cadastro")
    void importar() {
        String city = TestData.city();
        FakeGoogle.Place place = FakeGoogle.place(TestData.unique("Padaria Estrela"), city);
        google.searchReturns(List.of(List.of(place)));
        google.detailsReturn(place, "\"delivery\":true,\"takeout\":true,\"paymentOptions\":{\"acceptsNfc\":true}");
        String searchId = waitSearch(startSearch(searchJson(city, ""))).getString("id");
        String resultId = admin.request().get("/api/searches/" + searchId + "/results").jsonPath().getString("[0].id");

        Response first = admin.request().post("/api/searches/" + searchId + "/results/" + resultId + "/import");
        Response second = admin.request().post("/api/searches/" + searchId + "/results/" + resultId + "/import");

        expectStatus(first, 200);
        expectStatus(second, 200);
        String clientId = first.jsonPath().getString("clientId");
        assertThat(first.jsonPath().getBoolean("alreadyImported")).isFalse();
        assertThat(second.jsonPath().getString("clientId")).isEqualTo(clientId);
        assertThat(second.jsonPath().getBoolean("alreadyImported")).isTrue();
        JsonPath client = admin.request().get("/api/clients/" + clientId).jsonPath();
        assertThat(client.getString("source")).isEqualTo("MAPS");
        assertThat(client.getString("placeId")).isEqualTo(place.id());
        assertThat(client.getString("businessName")).isEqualTo(place.name());
        assertThat(client.getString("city")).isEqualTo(city);
        assertThat(client.getString("phoneE164")).isEqualTo("+" + TestData.digits(place.phone()));
        // A aba "Sobre" do Google e a nota: 1 consulta de detalhes, só na primeira importação.
        assertThat(client.getList("amenities")).containsExactly("TAKEOUT", "DELIVERY", "NFC");
        assertThat(client.getDouble("googleRating")).isEqualTo(4.7);
        assertThat(client.getBoolean("showGoogleRating")).isTrue();
        assertThat(google.detailsRequests()).isEqualTo(1);
    }

    @Test
    @DisplayName("BUS-03 trava de cota: para exatamente no limite local e recusa a busca seguinte sem chamar o Google")
    void travaDeCota() {
        JsonPath usage = admin.request().get("/api/usage/maps").jsonPath();
        int used = usage.getInt("used");
        int hardLimit = usage.getInt("hardLimit");
        String city = TestData.city();
        List<FakeGoogle.Place> places = FakeGoogle.places(60, city);
        google.searchReturns(List.of(places.subList(0, 20), places.subList(20, 40), places.subList(40, 60)));
        setMapsLimit(used + 2);
        try {
            JsonPath stopped = waitSearch(startSearch(searchJson(city, "")));

            assertThat(stopped.getString("status")).isEqualTo("DONE");
            assertThat(stopped.getInt("requestsUsed")).isEqualTo(2);
            assertThat(stopped.getInt("resultsCount")).isEqualTo(40);
            assertThat(stopped.getString("error")).isNotBlank();
            assertThat(google.searchRequests()).isEqualTo(2);

            Response refused = admin.json(searchJson(city, "")).post("/api/searches");
            expectStatus(refused, 409);
            assertThat(refused.jsonPath().getString("detail")).contains("Limite local");
            assertThat(google.searchRequests()).isEqualTo(2);
        } finally {
            setMapsLimit(hardLimit);
        }
    }

    @Test
    @DisplayName("BUS-04 cidade inteira: estimativa antes (sem busca), Geocoding em cache e grade sem duplicatas")
    void cidadeInteira() {
        String city = TestData.city();
        google.geocodeReturns(-23.50, -52.00, -23.36, -51.85, city + " - PR, Brasil");
        String estimateBody = searchJson(city, ",\"mode\":\"GRADE\"");

        Response estimate = admin.json(estimateBody).post("/api/searches/estimate");

        expectStatus(estimate, 200);
        assertThat(estimate.jsonPath().getInt("initialCells")).isEqualTo(4);
        assertThat(estimate.jsonPath().getInt("minRequests")).isEqualTo(4);
        assertThat(estimate.jsonPath().getInt("maxWithoutSplit")).isEqualTo(12);
        assertThat(estimate.jsonPath().getBoolean("geocodingCached")).isFalse();
        assertThat(google.searchRequests()).isZero();
        assertThat(google.geocodeRequests()).isEqualTo(1);
        assertThat(google.geocodeRequestsLogged().getFirst().queryParameter("key").firstValue())
                .isEqualTo(QaConfig.fakeGoogleApiKey());

        Response again = admin.json(estimateBody).post("/api/searches/estimate");
        assertThat(again.jsonPath().getBoolean("geocodingCached")).isTrue();
        assertThat(google.geocodeRequests()).isEqualTo(1);

        // Toda célula devolve as mesmas 3 padarias: a grade tem que guardar só 3.
        google.searchReturns(List.of(FakeGoogle.places(3, city)));
        JsonPath grid = waitSearch(startSearch(searchJson(city, ",\"mode\":\"GRADE\",\"requestBudget\":10")));

        assertThat(grid.getString("status")).isEqualTo("DONE");
        assertThat(grid.getString("mode")).isEqualTo("GRADE");
        assertThat(grid.getInt("cellsPlanned")).isEqualTo(4);
        assertThat(grid.getInt("cellsDone")).isEqualTo(4);
        assertThat(grid.getInt("requestsUsed")).isEqualTo(4);
        assertThat(grid.getInt("resultsCount")).isEqualTo(3);
        assertThat(google.searchRequestsLogged())
                .hasSize(4)
                .allSatisfy(r -> assertThat(r.getBodyAsString()).contains("\"locationRestriction\"").contains("\"rectangle\""));
        assertThat(google.geocodeRequests()).isEqualTo(1);
    }

    @Test
    @DisplayName("BUS-05 resultado de outra cidade (nome da cidade na rua ou no nome) fica de fora e a busca conta quantos")
    void outraCidadeFicaDeFora() {
        String city = TestData.city();
        String elsewhere = TestData.city();
        FakeGoogle.Place here = FakeGoogle.place(TestData.unique("Padaria Daqui"), city);
        // Como o caso real: "Padaria mercearia Chapecó", na Rua Chapecó de Mandaguaçu (PR).
        FakeGoogle.Place there = FakeGoogle.place("Padaria mercearia " + city, elsewhere);
        google.searchReturns(List.of(List.of(here, there)));

        JsonPath search = waitSearch(startSearch(searchJson(city, "")));

        assertThat(search.getString("status")).isEqualTo("DONE");
        assertThat(search.getInt("resultsCount")).isEqualTo(1);
        assertThat(search.getInt("outsideCity")).isEqualTo(1);
        assertThat(admin.request().get("/api/searches/" + search.getString("id") + "/results").jsonPath()
                .getList("placeId")).containsExactly(here.id());
    }

    @Test
    @DisplayName("BUS-06 Reino Unido sem estado: a cidade vem em postal_town, a busca vai em inglês e diz as cidades que ficaram de fora")
    void reinoUnido() {
        // O caso real: "eletricista, Birmingham" lia o condado (West Midlands) e descartava tudo.
        String town = TestData.city();
        String elsewhere = TestData.city();
        FakeGoogle.Place here = FakeGoogle.placeUk(TestData.unique("Crown Bakery"), town);
        FakeGoogle.Place there = FakeGoogle.placeUk(TestData.unique("Mill Bakery"), elsewhere);
        google.searchReturns(List.of(List.of(here, there)));
        google.detailsReturn(here, "\"takeout\":true");

        JsonPath search = waitSearch(startSearch("""
                {"countryCode":"GB","region":null,"city":%s,"categoryLabel":"padaria","placesType":"bakery"}"""
                .formatted(Json.str(town))));

        assertThat(search.getString("status")).isEqualTo("DONE");
        assertThat(search.getInt("resultsCount")).isEqualTo(1);
        assertThat(search.getList("outsideCities.name")).containsExactly(elsewhere);
        assertThat(google.searchRequestsLogged()).singleElement().satisfies(r -> {
            JsonPath sent = new JsonPath(r.getBodyAsString());
            assertThat(sent.getString("textQuery")).isEqualTo("Bakery, " + town + ", United Kingdom");
            assertThat(sent.getString("languageCode")).isEqualTo("en");
            assertThat(sent.getString("regionCode")).isEqualTo("GB");
        });
        String searchUrl = "/api/searches/" + search.getString("id");
        String resultId = admin.request().get(searchUrl + "/results").jsonPath().getString("[0].id");
        Response imported = admin.request().post(searchUrl + "/results/" + resultId + "/import");
        expectStatus(imported, 200);
        JsonPath client = admin.request().get("/api/clients/" + imported.jsonPath().getString("clientId")).jsonPath();
        assertThat(client.getString("city")).isEqualTo(town);
        assertThat(client.getString("region")).isEqualTo("England");
        assertThat(client.getString("locale")).isEqualTo("en");
    }

    @Test
    @DisplayName("BUS-07 depois da busca, a verificação na web acha o site e o Instagram que não estão no Maps e ignora o guia")
    void verificacaoNaWeb() {
        String city = TestData.city();
        FakeGoogle.Place hidden = FakeGoogle.place("Confeitaria Zumbira", city);
        FakeGoogle.Place listed = FakeGoogle.place("Padaria Estrela", city, "https://www.estrela-paes.com.br/");
        google.searchReturns(List.of(List.of(hidden, listed)));
        google.detailsReturn(hidden, "\"delivery\":true");
        google.webFinds("Confeitaria Zumbira", List.of(
                new FakeGoogle.WebPage("Confeitaria Zumbira - Guia das Padarias",
                        "https://www.guiadaspadarias.com.br/confeitaria-zumbira", "Telefone " + hidden.phone() + ", " + city),
                new FakeGoogle.WebPage("Confeitaria Zumbira | Bolos e doces",
                        "https://www.confeitariazumbira.com.br/cardapio", "Encomendas: " + hidden.phone()),
                new FakeGoogle.WebPage("Confeitaria Zumbira (@confeitariazumbira) • Instagram",
                        "https://www.instagram.com/confeitariazumbira/", "Bolos e doces em " + city)));

        String searchUrl = "/api/searches/" + waitWebCheck(startSearch(searchJson(city, ""))).getString("id");

        JsonPath results = admin.request().get(searchUrl + "/results").jsonPath();
        String found = "find { it.placeId == '%s' }".formatted(hidden.id());
        assertThat(results.getString(found + ".websiteUri")).as("no Google continua sem site").isNull();
        assertThat(results.getString(found + ".websiteKind")).isEqualTo("SITE");
        assertThat(results.getString(found + ".web.website.url")).isEqualTo("https://www.confeitariazumbira.com.br");
        assertThat(results.getBoolean(found + ".web.website.sure")).isTrue();
        assertThat(results.getString(found + ".web.instagram.url")).startsWith("https://www.instagram.com/confeitariazumbira");
        // Quem já tem site no Maps não é pesquisado; e só o nome e a cidade saem daqui.
        assertThat(google.webRequestsLogged("Padaria Estrela")).isEmpty();
        assertThat(google.webRequestsLogged("Confeitaria Zumbira")).singleElement().satisfies(r -> {
            assertThat(r.getHeader("Authorization")).isEqualTo("Bearer " + QaConfig.fakeWebApiKey());
            assertThat(r.getBodyAsString()).contains("Confeitaria Zumbira").contains(city)
                    .doesNotContain(TestData.digits(hidden.phone())).doesNotContain(hidden.phone());
        });

        Response imported = admin.request()
                .post(searchUrl + "/results/" + results.getString(found + ".id") + "/import");
        expectStatus(imported, 200);
        JsonPath client = admin.request().get("/api/clients/" + imported.jsonPath().getString("clientId")).jsonPath();
        assertThat(client.getString("website")).isEqualTo("https://www.confeitariazumbira.com.br");
        assertThat(client.getString("instagram")).contains("confeitariazumbira");
    }

    private static void setMapsLimit(int limit) {
        expectStatus(admin.json("{\"mapsMonthlyLimitEnterprise\":%d,\"mapsMonthlyLimitEssentials\":null}".formatted(limit))
                .put("/api/settings/maps"), 200);
    }
}

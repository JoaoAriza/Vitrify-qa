package com.joao.vitrify.qa;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * O Google simulado (regra 4: nunca a API real). Um WireMock nesta JVM, na porta de
 * {@code fake-google.port}, para onde o backend de teste aponta o Places, o Geocoding e a busca
 * na web (Tavily). Cada teste chama {@link #reset()} e diz o que o "Google" responde; a web, sem
 * nada dito, não acha ninguém.
 */
public final class FakeGoogle {

    public static final String SEARCH_TEXT = "/v1/places:searchText";
    public static final String GEOCODE = "/maps/api/geocode/json";
    /** A busca na web (Tavily), que roda sozinha depois de cada busca no Google. */
    public static final String WEB_SEARCH = "/search";

    private static final AtomicInteger PLACE_SEQUENCE = new AtomicInteger();
    private static WireMockServer server;

    private FakeGoogle() {
    }

    /** Sobe (uma vez por JVM) e zera stubs e histórico. */
    public static synchronized FakeGoogle reset() {
        if (server == null) {
            server = new WireMockServer(options().bindAddress("127.0.0.1").port(QaConfig.fakeGooglePort()));
            server.start();
            Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        }
        server.resetAll();
        server.stubFor(post(urlEqualTo(WEB_SEARCH)).atPriority(9).willReturn(webResults(List.of())));
        return new FakeGoogle();
    }

    // ── Lugares ──────────────────────────────────────────────────────────────

    /**
     * Um estabelecimento em funcionamento, com celular único.
     *
     * @param address o endereço e os componentes dele, em JSON: cada país guarda a cidade num campo
     */
    public record Place(String id, String name, String phone, String address, String website) {

        String json() {
            return """
                    {"id":%s,"displayName":{"text":%s,"languageCode":"pt-BR"},
                     %s,
                     "primaryType":"bakery","businessStatus":"OPERATIONAL",
                     "internationalPhoneNumber":%s,%s
                     "rating":4.6,"userRatingCount":120,
                     "googleMapsUri":%s}"""
                    .formatted(Json.str(id), Json.str(name), address, Json.str(phone),
                            website == null ? "" : "\"websiteUri\":" + Json.str(website) + ",",
                            Json.str("https://maps.google.com/?cid=" + Math.abs(id.hashCode())));
        }
    }

    /** Padaria sem site, celular novo, place_id desta execução. */
    public static Place place(String name, String city) {
        return new Place(nextId(), name, TestData.mobileBr(), """
                "formattedAddress":%s,
                "addressComponents":[
                  {"longText":%s,"shortText":%s,"types":["administrative_area_level_2","political"]},
                  {"longText":"Paraná","shortText":"PR","types":["administrative_area_level_1","political"]},
                  {"longText":"Brasil","shortText":"BR","types":["country","political"]}]"""
                .formatted(Json.str("Av. Brasil, 100 - " + city + " - PR, Brasil"), Json.str(city), Json.str(city)), null);
    }

    /** Padaria no Reino Unido: a cidade vem em postal_town, e o condado onde no Brasil vem o município. */
    public static Place placeUk(String name, String town) {
        return new Place(nextId(), name, TestData.mobileUk(), """
                "formattedAddress":%s,
                "addressComponents":[
                  {"longText":%s,"shortText":%s,"types":["postal_town"]},
                  {"longText":"West Midlands","shortText":"West Midlands","types":["administrative_area_level_2","political"]},
                  {"longText":"England","shortText":"England","types":["administrative_area_level_1","political"]},
                  {"longText":"United Kingdom","shortText":"GB","types":["country","political"]}]"""
                .formatted(Json.str("100 High St, " + town + " B4 7SL, UK"), Json.str(town), Json.str(town)), null);
    }

    /** Padaria com site (websiteUri), celular novo, place_id desta execução. */
    public static Place place(String name, String city, String website) {
        Place base = place(name, city);
        return new Place(base.id(), base.name(), base.phone(), base.address(), website);
    }

    private static String nextId() {
        return "qa-" + TestData.RUN.toLowerCase(Locale.ROOT) + "-" + PLACE_SEQUENCE.incrementAndGet();
    }

    /** N padarias "Padaria QA n" na cidade. */
    public static List<Place> places(int count, String city) {
        List<Place> list = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            list.add(place("Padaria " + TestData.RUN + " nº " + i, city));
        }
        return list;
    }

    // ── Respostas ────────────────────────────────────────────────────────────

    /** O Text Search devolve estas páginas (a 1ª sem pageToken, as seguintes pelo token). */
    public void searchReturns(List<List<Place>> pages) {
        for (int i = 0; i < pages.size(); i++) {
            String next = i < pages.size() - 1 ? "qa-token-" + (i + 2) : null;
            MappingBuilder stub = post(urlEqualTo(SEARCH_TEXT));
            stub = i == 0 ? stub.atPriority(5)
                    : stub.atPriority(1).withRequestBody(matchingJsonPath("$.pageToken", equalTo("qa-token-" + (i + 1))));
            server.stubFor(stub.willReturn(okJson(page(pages.get(i), next))));
        }
    }

    /** O Geocoding acha a cidade neste retângulo (geometry.bounds). */
    public void geocodeReturns(double south, double west, double north, double east, String formattedAddress) {
        server.stubFor(get(urlPathEqualTo(GEOCODE)).willReturn(okJson("""
                {"status":"OK","results":[{"formatted_address":%s,
                  "geometry":{"location":{"lat":%s,"lng":%s},
                    "bounds":{"southwest":{"lat":%s,"lng":%s},"northeast":{"lat":%s,"lng":%s}}}}]}"""
                .formatted(Json.str(formattedAddress), (south + north) / 2, (west + east) / 2,
                        south, west, north, east))));
    }

    /**
     * Place Details do lugar (a importação consulta 1 vez): nota 4,7 com 443 avaliações, o link do
     * Maps e os atributos da aba "Sobre" passados em JSON (ex.: "\"delivery\":true").
     */
    public void detailsReturn(Place place, String attributesJson) {
        server.stubFor(get(urlPathEqualTo("/v1/places/" + place.id())).willReturn(okJson("""
                {"id":%s,"rating":4.7,"userRatingCount":443,"googleMapsUri":"https://maps.google.com/?cid=4242",%s}"""
                .formatted(Json.str(place.id()), attributesJson))));
    }

    /** Uma página que a busca na web devolve. */
    public record WebPage(String title, String url, String content) {
    }

    /** Pesquisar na web por este nome acha estas páginas, no meio das de outros. */
    public void webFinds(String name, List<WebPage> pages) {
        server.stubFor(post(urlEqualTo(WEB_SEARCH)).atPriority(1)
                .withRequestBody(matchingJsonPath("$.query", containing(name)))
                .willReturn(webResults(pages)));
    }

    /** Sempre com 5 páginas de outros: com menos, o app entende que a busca falhou e pergunta de novo. */
    private static ResponseDefinitionBuilder webResults(List<WebPage> pages) {
        Stream<WebPage> others = IntStream.rangeClosed(1, 5)
                .mapToObj(i -> new WebPage("Guia de padarias " + i, "https://guia" + i + ".example/padarias", "Padarias"));
        return okJson("{\"results\":[" + Stream.concat(pages.stream(), others)
                .map(p -> "{\"title\":%s,\"url\":%s,\"content\":%s}"
                        .formatted(Json.str(p.title()), Json.str(p.url()), Json.str(p.content())))
                .collect(Collectors.joining(",")) + "]}");
    }

    /** As perguntas sobre este nome: a verificação de uma busca anterior pode ainda estar rodando. */
    public List<LoggedRequest> webRequestsLogged(String name) {
        return server.findAll(postRequestedFor(urlEqualTo(WEB_SEARCH))
                .withRequestBody(matchingJsonPath("$.query", containing(name))));
    }

    public int detailsRequests() {
        return server.countRequestsMatching(getRequestedFor(urlPathMatching("/v1/places/[^:]+")).build()).getCount();
    }

    public int searchRequests() {
        return server.countRequestsMatching(postRequestedFor(urlEqualTo(SEARCH_TEXT)).build()).getCount();
    }

    public List<LoggedRequest> searchRequestsLogged() {
        return server.findAll(postRequestedFor(urlEqualTo(SEARCH_TEXT)));
    }

    public int geocodeRequests() {
        return server.countRequestsMatching(getRequestedFor(urlPathEqualTo(GEOCODE)).build()).getCount();
    }

    public List<LoggedRequest> geocodeRequestsLogged() {
        return server.findAll(getRequestedFor(urlPathEqualTo(GEOCODE)));
    }

    private static String page(List<Place> places, String nextToken) {
        StringBuilder json = new StringBuilder("{\"places\":[");
        for (int i = 0; i < places.size(); i++) {
            json.append(i == 0 ? "" : ",").append(places.get(i).json());
        }
        json.append(']');
        if (nextToken != null) {
            json.append(",\"nextPageToken\":").append(Json.str(nextToken));
        }
        return json.append('}').toString();
    }
}

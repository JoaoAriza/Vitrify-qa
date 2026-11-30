package com.joao.vitrify.qa;

import io.restassured.RestAssured;
import io.restassured.config.DecoderConfig;
import io.restassured.config.EncoderConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.filter.Filter;
import io.restassured.filter.FilterContext;
import io.restassured.http.ContentType;
import io.restassured.http.Cookie;
import io.restassured.response.Response;
import io.restassured.specification.FilterableRequestSpecification;
import io.restassured.specification.FilterableResponseSpecification;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Uma "aba de navegador" para o REST Assured: guarda os cookies que o backend manda
 * (VITRIFY_SESSION, XSRF-TOKEN) e, em POST/PUT/DELETE, devolve o XSRF-TOKEN no header
 * X-XSRF-TOKEN — exatamente o que o axios do frontend faz. Cada instância é uma sessão.
 */
public final class Session implements Filter {

    /** Header só de teste: a requisição sai SEM o X-XSRF-TOKEN (para provar que o CSRF barra). */
    public static final String SKIP_CSRF = "X-QA-Skip-CSRF";
    public static final String CSRF_COOKIE = "XSRF-TOKEN";
    public static final String CSRF_HEADER = "X-XSRF-TOKEN";

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    static {
        // UTF-8 nos dois sentidos: nomes como "Maringá" e "Pão" vão e voltam intactos.
        RestAssured.config = RestAssuredConfig.config()
                .encoderConfig(EncoderConfig.encoderConfig()
                        .defaultContentCharset(StandardCharsets.UTF_8)
                        .defaultCharsetForContentType(StandardCharsets.UTF_8, ContentType.JSON))
                .decoderConfig(DecoderConfig.decoderConfig().defaultContentCharset(StandardCharsets.UTF_8));
    }

    private final Map<String, String> cookies = new ConcurrentHashMap<>();

    /** Requisição desta sessão contra o backend de teste. */
    public RequestSpecification request() {
        return RestAssured.given().baseUri(QaConfig.backendUrl()).filter(this);
    }

    /** Requisição com corpo JSON. */
    public RequestSpecification json(String body) {
        return request().contentType(ContentType.JSON).body(body);
    }

    public Optional<String> cookie(String name) {
        return Optional.ofNullable(cookies.get(name));
    }

    @Override
    public Response filter(FilterableRequestSpecification request, FilterableResponseSpecification response,
                           FilterContext context) {
        cookies.forEach((name, value) -> {
            if (!request.getCookies().hasCookieWithName(name)) {
                request.cookie(name, value);
            }
        });
        boolean skipCsrf = request.getHeaders().hasHeaderWithName(SKIP_CSRF);
        if (skipCsrf) {
            request.removeHeader(SKIP_CSRF);
        }
        String token = cookies.get(CSRF_COOKIE);
        if (!skipCsrf && token != null && !SAFE_METHODS.contains(request.getMethod())
                && !request.getHeaders().hasHeaderWithName(CSRF_HEADER)) {
            request.header(CSRF_HEADER, token);
        }

        Response answer = context.next(request, response);

        for (Cookie cookie : answer.getDetailedCookies()) {
            if (cookie.getMaxAge() == 0 || cookie.getValue() == null || cookie.getValue().isEmpty()) {
                cookies.remove(cookie.getName());
            } else {
                cookies.put(cookie.getName(), cookie.getValue());
            }
        }
        return answer;
    }
}

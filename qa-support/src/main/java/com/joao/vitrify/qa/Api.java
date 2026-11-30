package com.joao.vitrify.qa;

import io.restassured.response.Response;
import java.net.ConnectException;
import java.time.Duration;

/**
 * Login e a sessão do admin compartilhada.
 *
 * <p>O backend aceita 5 tentativas de login por minuto por IP, certas ou erradas (HANDOFF
 * fase 1), e aqui tudo vem de 127.0.0.1. Por isso: UMA sessão de admin por JVM, reaproveitada
 * por todos os testes; e o login espera o Retry-After uma vez se tomar 429 (útil quando a
 * suíte roda de novo logo em seguida).
 */
public final class Api {

    private static Session admin;

    private Api() {
    }

    /** A sessão do admin do banco de teste, logada uma vez por JVM. */
    public static synchronized Session admin() {
        if (admin == null) {
            Session session = new Session();
            login(session, QaConfig.adminEmail(), QaConfig.adminPassword());
            admin = session;
        }
        return admin;
    }

    /** Uma tentativa de login, como a SPA: um GET qualquer traz o cookie XSRF-TOKEN, depois o POST. */
    public static Response attemptLogin(Session session, String email, String password) {
        try {
            session.request().get("/api/auth/me");
            return session.json("{\"email\":%s,\"password\":%s}".formatted(Json.str(email), Json.str(password)))
                    .post("/api/auth/login");
        } catch (Exception e) {
            if (causedBy(e, ConnectException.class)) {
                throw new IllegalStateException("O ambiente de teste não está no ar em " + QaConfig.backendUrl()
                        + ": rode env\\up.cmd antes de mvn test.", e);
            }
            throw e;
        }
    }

    /** Loga ou falha com o motivo; num 429, espera o Retry-After e tenta mais uma vez. */
    public static void login(Session session, String email, String password) {
        Response response = attemptLogin(session, email, password);
        if (response.statusCode() == 429) {
            sleep(Duration.ofSeconds(retryAfterSeconds(response) + 1));
            response = attemptLogin(session, email, password);
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Login no ambiente de teste falhou (HTTP " + response.statusCode() + "): "
                    + response.asString());
        }
    }

    public static long retryAfterSeconds(Response response) {
        String header = response.header("Retry-After");
        return header == null ? 60 : Long.parseLong(header.trim());
    }

    public static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static boolean causedBy(Throwable error, Class<? extends Throwable> type) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }
}

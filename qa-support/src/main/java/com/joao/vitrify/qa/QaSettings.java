package com.joao.vitrify.qa;

import java.util.List;

/**
 * Ajusta Configurações do banco de teste para a trava de envio não depender de quando a
 * suíte roda: janelas abertas o dia todo, todos os dias; limite no teto (50); sem intervalo
 * mínimo; freio e diversificação neutros. A trava em si continua valendo (os testes provam).
 */
public final class QaSettings {

    public static final String OWNER_ZONE = "America/Sao_Paulo";
    public static final String SENDER_NAME = "Joana (QA)";

    private static final String ALL_DAYS = Json.array(List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"));
    private static final String ALL_DAY = "[{\"start\":\"00:00\",\"end\":\"23:59\"}]";

    private QaSettings() {
    }

    public static void openAllDay(Session session) {
        sendLimits(session, 50);
        session.json("""
                        {"clientWindow":{"days":%s,"slots":%s},
                         "ownerAvailability":{"timeZone":%s,"days":%s,"slots":%s},
                         "queueGenerationTime":"07:00","diversityMaxPct":100,"brakeRefusalPct":100,"brakeBlockCount":20}"""
                        .formatted(ALL_DAYS, ALL_DAY, Json.str(OWNER_ZONE), ALL_DAYS, ALL_DAY))
                .put("/api/settings/queue")
                .then().statusCode(200);
    }

    /** Limite de primeiros contatos por dia (1 a 50), sem intervalo mínimo. */
    public static void sendLimits(Session session, int dailyCap) {
        sender(session, dailyCap, null);
    }

    /** Primeiro contato só com texto (true) ou texto + imagem (false, o padrão), no limite do dia. */
    public static void firstContactTextOnly(Session session, boolean textOnly) {
        sender(session, 50, textOnly);
    }

    /** firstContactTextOnly nulo = mantém como está. */
    private static void sender(Session session, int dailyCap, Boolean firstContactTextOnly) {
        session.json("""
                        {"senderName":%s,"senderCompany":"Vitrify QA","signature":null,
                         "dailySendCap":%d,"minSendIntervalMinutes":0,"noResponseDays":7,
                         "firstContactTextOnly":%s}"""
                        .formatted(Json.str(SENDER_NAME), dailyCap, firstContactTextOnly))
                .put("/api/settings")
                .then().statusCode(200);
    }
}

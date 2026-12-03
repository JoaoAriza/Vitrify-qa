package com.joao.vitrify.qa;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dados únicos por execução. O banco de teste só zera no env/up.cmd; até lá a suíte pode
 * rodar várias vezes, então nomes, cidades e telefones nunca se repetem entre execuções
 * (um telefone que já recebeu o primeiro contato fica bloqueado para sempre, de propósito).
 */
public final class TestData {

    /** Marca desta execução (base 36 do relógio): aparece nos nomes, cidades e place_ids. */
    public static final String RUN = Long.toString(System.currentTimeMillis(), 36).toUpperCase();

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    private TestData() {
    }

    /** "Padaria QA L5X2K9-3" */
    public static String unique(String prefix) {
        return prefix + " " + RUN + "-" + SEQUENCE.incrementAndGet();
    }

    /** Uma cidade só desta execução: os relatórios filtrados por ela contam só o que o teste fez. */
    public static String city() {
        return unique("Cidade QA");
    }

    /** Celular brasileiro (DDD 44) que nunca recebeu contato: +55 44 99XXX-XXXX. */
    public static String mobileBr() {
        int number = ThreadLocalRandom.current().nextInt(0, 10_000_000);
        String digits = String.format("%07d", number);
        return "+55 44 99" + digits.substring(0, 3) + "-" + digits.substring(3);
    }

    /** Celular britânico: +44 7400 XXXXXX. */
    public static String mobileUk() {
        return "+44 7400 " + String.format("%06d", ThreadLocalRandom.current().nextInt(0, 1_000_000));
    }

    /** Só os dígitos (E.164 sem o +), como no link do WhatsApp. */
    public static String digits(String phone) {
        return phone.replaceAll("\\D", "");
    }

    /** Corpo do POST /api/clients: padaria no Paraná com tema claro. */
    public static String clientJson(String businessName, String city, String phone) {
        return """
                {"businessName":%s,"category":"Padaria","countryCode":"BR","region":"PR","city":%s,
                 "address":"Av. Brasil, 100","phone":%s,
                 "theme":{"primary":"#0f766e","mode":"light","fontPair":"moderna"}}"""
                .formatted(Json.str(businessName), Json.str(city), Json.str(phone));
    }
}

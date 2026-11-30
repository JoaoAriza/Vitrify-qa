package com.joao.vitrify.qa;

import java.util.List;
import java.util.stream.Collectors;

/**
 * JSON mínimo para os corpos das requisições. Os testes montam o corpo como texto (o que
 * vai pelo fio fica visível no próprio teste); isto só escapa os valores.
 */
public final class Json {

    private Json() {
    }

    /** "texto" com aspas e escapes; null vira null. */
    public static String str(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }

    /** ["a","b"] */
    public static String array(List<String> values) {
        return values.stream().map(Json::str).collect(Collectors.joining(",", "[", "]"));
    }
}

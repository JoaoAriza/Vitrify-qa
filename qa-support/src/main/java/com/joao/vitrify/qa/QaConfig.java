package com.joao.vitrify.qa;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * A configuração do ambiente de teste: {@code qa.properties} (a mesma que o {@code env/up.ps1}
 * lê), com a opção de trocar qualquer valor por {@code -Dchave=valor} na linha de comando.
 */
public final class QaConfig {

    private static final Properties PROPERTIES = load();

    private QaConfig() {
    }

    public static String get(String key) {
        String override = System.getProperty(key);
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        String value = PROPERTIES.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("qa.properties sem a chave " + key);
        }
        return value.trim();
    }

    public static String backendUrl() {
        return get("backend.url");
    }

    public static String frontendUrl() {
        return get("frontend.url");
    }

    public static int fakeGooglePort() {
        return Integer.parseInt(get("fake-google.port"));
    }

    public static String fakeGoogleApiKey() {
        return get("fake-google.api-key");
    }

    public static String fakeWebApiKey() {
        return get("fake-web.api-key");
    }

    public static String adminEmail() {
        return get("admin.email");
    }

    public static String adminPassword() {
        return get("admin.password");
    }

    private static Properties load() {
        Properties properties = new Properties();
        try (InputStream in = QaConfig.class.getResourceAsStream("/qa.properties")) {
            if (in == null) {
                throw new IllegalStateException("qa.properties não está no classpath");
            }
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }
}

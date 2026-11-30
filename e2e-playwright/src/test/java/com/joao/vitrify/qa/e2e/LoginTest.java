package com.joao.vitrify.qa.e2e;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.joao.vitrify.qa.QaConfig;
import com.microsoft.playwright.options.AriaRole;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** HANDOFF §4.1: rotas protegidas e o erro genérico de login, pela tela. */
@DisplayName("E2E · login")
class LoginTest extends E2eTest {

    @Test
    @DisplayName("E2E-02 sem sessão a rota protegida leva ao login; senha errada mostra o erro e não entra")
    void loginErrado() {
        page.navigate("/relatorios");
        assertThat(page).hasURL(Pattern.compile("/login"));

        loginUi(QaConfig.adminEmail(), "senha-errada");

        assertThat(page.getByRole(AriaRole.ALERT)).not().isEmpty();
        assertThat(page).hasURL(Pattern.compile("/login"));
    }
}

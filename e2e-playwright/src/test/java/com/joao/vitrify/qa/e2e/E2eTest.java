package com.joao.vitrify.qa.e2e;

import com.joao.vitrify.qa.QaConfig;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.Tracing;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Base dos E2E: Chromium headless (o mesmo que o backend já baixou), um contexto novo por
 * teste e uma guarda de rede — só o frontend/backend de teste em 127.0.0.1 passam; o wa.me
 * vira uma página falsa (nada vai para o WhatsApp) e qualquer outro destino é bloqueado.
 * Se o teste falhar, o trace do Playwright fica em target/playwright-traces.
 */
@ExtendWith(E2eTest.FailureWatcher.class)
abstract class E2eTest {

    static final String WHATSAPP_STUB = "<!doctype html><title>WhatsApp (simulado)</title><p>WhatsApp simulado pelo vitrify-qa</p>";

    private static Playwright playwright;
    private static Browser browser;

    protected BrowserContext context;
    protected Page page;

    @BeforeAll
    static void launchBrowser() {
        // Sem download: usa o Chromium que o Playwright do backend instalou.
        playwright = Playwright.create(new Playwright.CreateOptions()
                .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                .setHeadless(!"false".equals(System.getProperty("headless"))));
        // As asserções esperam 5 s por padrão; numa máquina ocupada o backend leva mais que isso.
        PlaywrightAssertions.setDefaultAssertionTimeout(10_000);
    }

    @AfterAll
    static void closeBrowser() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @BeforeEach
    void openContext() {
        context = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(QaConfig.frontendUrl())
                .setLocale("pt-BR")
                .setTimezoneId("America/Sao_Paulo")
                .setViewportSize(1366, 900));
        context.grantPermissions(List.of("clipboard-read", "clipboard-write"), new BrowserContext.GrantPermissionsOptions()
                .setOrigin(QaConfig.frontendUrl()));
        context.setDefaultTimeout(15_000);
        context.route("**/*", route -> {
            String url = route.request().url();
            if (url.startsWith("https://wa.me/") || url.startsWith("https://api.whatsapp.com/")) {
                route.fulfill(new Route.FulfillOptions()
                        .setStatus(200).setContentType("text/html; charset=utf-8").setBody(WHATSAPP_STUB));
            } else if (isLocal(url)) {
                route.resume();
            } else {
                route.abort();
            }
        });
        context.tracing().start(new Tracing.StartOptions().setScreenshots(true).setSnapshots(true));
        page = context.newPage();
    }

    @AfterEach
    void closeContext(TestInfo info) {
        if (context == null) {
            return;
        }
        Optional<Throwable> failure = FailureWatcher.lastFailure();
        if (failure.isPresent()) {
            Path trace = Paths.get("target", "playwright-traces", info.getTestClass().map(Class::getSimpleName).orElse("e2e")
                    + "-" + info.getTestMethod().map(m -> m.getName()).orElse("test") + ".zip");
            context.tracing().stop(new Tracing.StopOptions().setPath(trace));
            System.out.println("Trace do Playwright (abra o .zip em https://trace.playwright.dev): " + trace.toAbsolutePath());
        } else {
            context.tracing().stop();
        }
        context.close();
    }

    // ── Passos de tela ───────────────────────────────────────────────────────

    /** Login pela tela, como o usuário. */
    protected void loginUi(String email, String password) {
        page.navigate("/login");
        page.getByLabel("E-mail").fill(email);
        page.getByLabel("Senha").fill(password);
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Entrar")).click();
    }

    private static boolean isLocal(String url) {
        if (url.startsWith("data:") || url.startsWith("blob:") || url.startsWith("about:")) {
            return true;
        }
        try {
            String host = URI.create(url).getHost();
            return "127.0.0.1".equals(host) || "localhost".equals(host);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Guarda a falha do teste para o @AfterEach decidir se salva o trace. AfterTestExecution
     * roda logo depois do método de teste e ANTES dos @AfterEach (o TestWatcher seria tarde).
     */
    static final class FailureWatcher implements AfterTestExecutionCallback {

        private static final ThreadLocal<Throwable> FAILURE = new ThreadLocal<>();

        static Optional<Throwable> lastFailure() {
            return Optional.ofNullable(FAILURE.get());
        }

        @Override
        public void afterTestExecution(ExtensionContext context) {
            FAILURE.set(context.getExecutionException().orElse(null));
        }
    }
}

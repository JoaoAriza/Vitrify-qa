# vitrify-qa

Suíte de testes do Vitrify **de fora para dentro** (HANDOFF §8, fase 9): **REST Assured + JUnit**
nos endpoints e **Playwright Java** no navegador, contra um ambiente de teste isolado — banco
descartável, Google simulado, WhatsApp interceptado. Nunca a API real do Google (regra 4), nada
sai da máquina, e não importa nenhuma classe do Backend nem do Frontend.

Pressupõe `Backend\` e `Frontend\` como pastas irmãs (`C:\Projetos\Vitrify\{Backend,Frontend,vitrify-qa}`).

## Rodando

```powershell
env\up.cmd       # Postgres de teste + backend (compilado na hora) + frontend
mvn test         # API, depois E2E
env\down.cmd     # desliga tudo e apaga o banco de teste
```

- `env\up.cmd -SkipBuild` usa o jar que já está em `Backend\target` (sobe em ~20 s).
- Só uma suíte: `mvn test -pl api-restassured -am` ou `mvn test -pl e2e-playwright -am`.
- Logs do ambiente em `env\.run\` (backend.log, frontend.log). Se um E2E falhar, o trace do
  Playwright fica em `e2e-playwright\target\playwright-traces\` (abra em https://trace.playwright.dev).

Pré-requisitos: Docker Desktop ligado, Java 21, Maven, `npm install` já feito no `Frontend\` e o
Chromium do Playwright que o backend usa (`chromium_headless_shell`; se faltar, veja "Primeira vez"
no README do backend). Os E2E rodam headless; `-Dheadless=false` exige o Chromium completo
(`install chromium` no lugar de `install --only-shell chromium`).

## Ambiente de teste

| Serviço | Endereço | O que é |
|---|---|---|
| Postgres | `127.0.0.1:5436` | `env\docker-compose.test.yml`, dados em tmpfs: cada `up` começa vazio |
| Backend | `127.0.0.1:8091` | o jar do `..\Backend`, com o Google e a busca na web apontados para o simulado, sem abrir os sites achados e com o worker de vídeo desligado |
| Frontend | `127.0.0.1:5175` | o Vite do `..\Frontend`, com o proxy para a 8091 |
| Google simulado | `127.0.0.1:8099` | WireMock que **os próprios testes** sobem (Places, Geocoding e a Tavily da verificação na web) |

Portas próprias: dá para rodar com o ambiente de desenvolvimento (8081 / 5174 / 5435) ligado. O
`.env` do Backend não é lido — toda a configuração vem de `qa-support\src\main\resources\qa.properties`
(fonte única do `up.ps1` e dos testes; qualquer valor pode ir na linha de comando: `-Dbackend.url=...`).
São só valores de teste: o admin é do banco descartável e as chaves do Google e da Tavily são falsas.

## O que está coberto

| Id | Caso |
|---|---|
| AUTH-01 | login abre a sessão (cookie HttpOnly + SameSite=Strict) e o logout fecha |
| AUTH-02 | senha errada e e-mail desconhecido dão o mesmo 401 genérico |
| AUTH-03 | sem sessão: 401 nas rotas da API e na prévia da vitrine |
| AUTH-04 | POST sem o header do CSRF: 403, mesmo logado |
| AUTH-05 | 6ª tentativa de login no minuto: 429 com Retry-After (até com a senha certa); depois volta |
| CLI-01 | cadastro normaliza o telefone (E.164, celular) e deduz idioma e fuso pelo país |
| CLI-02 | campos obrigatórios: 400 em ProblemDetail com o erro de cada campo |
| CLI-03 | editar e excluir o cadastro |
| CLI-04 | foto com extensão falsa recusada; imagem de verdade aceita e re-codificada |
| VIT-01 | 3 modelos; PNG desktop 1440 px e mobile 390 px em 2x |
| VIT-02 | `<script>` no nome do estabelecimento sai escapado na vitrine (regra 6) |
| VIT-03 | ZIP do site com o `index.html` |
| VIT-04 | composição do serviço em lista, um preço por variação (`Small car £80 \| SUV £110`) e a categoria no idioma do cliente |
| VIT-05 | aviso de privacidade no rodapé com a lei e a autoridade do país e os dados legais; página sem script, formulário nem iframe |
| VIT-06 | nenhum vídeo sozinho: "Gerar vídeo" põe só a vitrine escolhida na fila; escolher outra tira da primeira; versão antiga = 409 |
| BUS-01 | 3 páginas = 60 resultados; field mask exato; chave só no header |
| BUS-02 | importar vira cliente MAPS pré-preenchido, com as comodidades da aba "Sobre" e a nota do Google (1 consulta de detalhes); importar de novo liga ao mesmo cadastro |
| BUS-03 | trava de cota: para exatamente no limite e recusa a busca seguinte sem chamar o Google |
| BUS-04 | cidade inteira: estimativa antes (sem busca), Geocoding em cache, grade sem duplicatas |
| BUS-05 | resultado de outra cidade (nome da cidade na rua ou no nome do lugar) fica de fora e a busca conta quantos |
| BUS-06 | Reino Unido sem estado: a cidade vem em `postal_town`, a busca vai em inglês e diz as cidades que ficaram de fora |
| BUS-07 | verificação na web depois da busca: acha o site e o Instagram que não estão no Maps, ignora o guia, só manda nome e cidade, e o cadastro importado já vem com os links |
| FIL-01 | sem o primeiro contato, o link direto do WhatsApp é recusado (só pela Fila) |
| FIL-02 | "Enviar agora": a Fila revalida a trava e devolve o link do WhatsApp Web com a mensagem em pt-BR e o PNG |
| FIL-03 | "desfazer" em até 10 s: o envio deixa de contar e a vaga volta |
| FIL-04 | limite diário: no limite, o próximo é recusado (409) |
| FIL-05 | "não contatar" bloqueia o envio na hora |
| FIL-06 | primeiro contato só com texto: pede para mandar o vídeo, sem imagem e sem frase de benefícios |
| RES-01 | resultado só depois do primeiro contato |
| RES-02 | vídeo só depois do aceite (regra 10); o aceite vai para a timeline |
| REL-01 | resumo e funil com os números exatos do que o teste fez |
| REL-02 | CSV: UTF-8 com BOM, `;` e telefone protegido contra fórmula |
| REL-03 | todos os quadros da página de Relatórios respondem, até num período sem envio nenhum |
| E2E-01 | **jornada completa pela tela**: login → busca (resultados em aba nova, coluna Website com o endereço do site) → importar → gerar vitrines (com destaques, comodidades e a nota do Google) → "Enviar agora" (WhatsApp simulado, texto conferido) → "amostra aceita" → relatório filtrado pela cidade |
| E2E-02 | rota protegida sem sessão leva ao login; senha errada mostra o erro e não entra |
| E2E-03 | "Colar lista" no cadastro: prévia, salvar e conferir nome, preços e composição no backend |

## Como a suíte foi pensada

- **Rate limit do login** (5 tentativas/min por IP, certas ou erradas): uma sessão de admin por JVM,
  reaproveitada por todos os testes; o login espera o Retry-After uma vez se tomar 429. O AUTH-05
  roda por último (`@Order`) e espera o minuto virar antes de devolver o ambiente ao E2E.
- **Sessão "de navegador"** (`qa-support/Session`): guarda os cookies e devolve o `XSRF-TOKEN` no
  header `X-XSRF-TOKEN` em POST/PUT/DELETE, como o axios do frontend.
- **Dados únicos por execução** (`TestData`): nomes, cidades, place_ids e celulares nunca se
  repetem, então a suíte roda de novo no mesmo banco. Os relatórios são filtrados por uma cidade
  só do teste, por isso os números são exatos. Cada execução gasta ~7 primeiros contatos do
  limite de 50/dia: depois de umas 7 no mesmo dia, `env\down.cmd` + `env\up.cmd` zera tudo.
- **Configurações para o teste** (`QaSettings`): janelas da Fila abertas o dia todo, todos os dias,
  limite no teto, sem intervalo mínimo e sem limite por hora — a trava continua valendo (FIL-04, FIL-05 provam), só não
  depende da hora em que a suíte roda.
- **Google simulado** (`FakeGoogle`): cada teste diz o que o "Google" responde e confere o que
  chegou nele (field mask, chave, retângulo da grade, quantas chamadas). A busca na web responde
  "nada encontrado" se o teste não disser outra coisa.
- **E2E sem rede**: só `127.0.0.1` passa; o `web.whatsapp.com` vira uma página falsa (o teste lê a URL e a
  mensagem) e qualquer outro destino é bloqueado.

## Commits

Mesmo hook dos outros repositórios (`git config core.hooksPath .githooks`: gitleaks + bloqueio de
`.env` e `env\.run\`). O `.gitleaks.toml` libera **só** a senha do admin do banco de teste, só no
`qa.properties` — qualquer outro segredo continua barrando o commit.

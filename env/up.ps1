<#
  Sobe o ambiente de teste do vitrify-qa, isolado do de desenvolvimento:
    1. Postgres descartavel (docker compose, 127.0.0.1:5436, dados em tmpfs)
    2. Backend (jar do ..\Backend) em 127.0.0.1:8091, com o Google e a busca na web apontados para
       o simulado (127.0.0.1:8099, que os proprios testes sobem) e o worker de video desligado
    3. Frontend (Vite do ..\Frontend) em 127.0.0.1:5175, com o proxy para a 8091

  Backend e frontend sobem desacoplados deste terminal (Start-Process via ShellExecute, sem
  janela): nao herdam a saida dele (quem le por pipe nao fica esperando), herdam o ambiente
  do usuario (o Playwright do backend acha o Chromium em %LOCALAPPDATA%) e so param com o
  env\down.cmd.

  Uso:  env\up.cmd            (compila o backend antes)
        env\up.cmd -SkipBuild (usa o jar que ja esta em Backend\target)
#>
param([switch]$SkipBuild)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'qa-env.ps1')

foreach ($port in @($BackendPort, $FrontendPort, $DbPort)) {
    if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
        throw "A porta $port ja esta em uso. Rode env\down.cmd (ou pare o que esta nela) antes."
    }
}
# O backend (PNG das vitrines) e os E2E usam o Chromium headless do Playwright: sem ele, avisa
# ja aqui em vez de deixar testes falharem com 503 la na frente.
$browsers = if ($env:PLAYWRIGHT_BROWSERS_PATH) { $env:PLAYWRIGHT_BROWSERS_PATH } else { Join-Path $env:LOCALAPPDATA 'ms-playwright' }
if (-not (Get-ChildItem $browsers -Filter 'chromium_headless_shell-*' -Directory -ErrorAction SilentlyContinue)) {
    throw ("Chromium do Playwright nao encontrado em $browsers. Instale uma vez, na pasta Backend:`n" +
        '  mvn exec:java -e -D exec.mainClass=com.microsoft.playwright.CLI -D exec.args="install --only-shell chromium"')
}

New-Item -ItemType Directory -Force $RunDir | Out-Null
$storage = Join-Path $RunDir 'storage'
if (Test-Path $storage) { Remove-Item -Recurse -Force $storage }
New-Item -ItemType Directory -Force $storage | Out-Null

# cmd.exe desacoplado e sem janela; as variaveis do set valem so para ele (e o que ele rodar).
function Start-Detached([string]$Name, [hashtable]$Environment, [string]$Command, [string]$Directory) {
    $sets = ($Environment.GetEnumerator() | ForEach-Object { "set `"$($_.Key)=$($_.Value)`"" }) -join ' && '
    $log = Join-Path $RunDir "$Name.log"
    $err = Join-Path $RunDir "$Name.err.log"
    $arguments = "/d /s /c `"$sets && $Command 1> `"$log`" 2> `"$err`"`""
    # Sem -Redirect*/-NoNewWindow o Start-Process usa ShellExecute: nenhum handle herdado.
    $process = Start-Process -FilePath 'cmd.exe' -ArgumentList $arguments -WorkingDirectory $Directory `
        -WindowStyle Hidden -PassThru
    Set-Content (Join-Path $RunDir "$Name.pid") $process.Id
}

function Wait-Url([string]$Url, [int]$Seconds) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 5
            if ($response.StatusCode -eq 200) { return }
        } catch { }
        Start-Sleep -Seconds 2
    }
    throw "Nao respondeu em $Seconds s: $Url (veja os logs em env\.run)."
}

Write-Host "1/3 Postgres de teste (porta $DbPort)..."
# --progress plain: a animacao do compose redesenha as linhas de cima e apagava as mensagens.
docker compose --progress plain -f $ComposeFile up -d --wait
if ($LASTEXITCODE -ne 0) { throw 'docker compose falhou (o Docker Desktop esta ligado?).' }

Write-Host "2/3 Backend (porta $BackendPort)..."
$backendDir = Join-Path $ProjectsRoot 'Backend'
if (-not $SkipBuild) {
    & mvn -q -f (Join-Path $backendDir 'pom.xml') -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'O build do backend falhou.' }
}
$jar = Get-ChildItem (Join-Path $backendDir 'target') -Filter 'vitrify-*.jar' -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike '*plain*' } | Select-Object -First 1
if (-not $jar) { throw 'Jar do backend nao encontrado em Backend\target: rode sem -SkipBuild.' }

# O .env do Backend NAO e lido: o diretorio de trabalho e env\.run, e o spring.config.import
# procura o .env no diretorio atual. Tudo vem daqui (qa.properties).
$google = "http://127.0.0.1:$GooglePort"
Start-Detached 'backend' @{
    SERVER_PORT = "$BackendPort"; DB_HOST = '127.0.0.1'; DB_PORT = "$DbPort"
    DB_NAME = $Qa['db.name']; DB_USERNAME = $Qa['db.user']; DB_PASSWORD = $Qa['db.password']
    ADMIN_EMAIL = $Qa['admin.email']; ADMIN_PASSWORD = $Qa['admin.password']
    STORAGE_DIR = $storage; GOOGLE_MAPS_API_KEY = $Qa['fake-google.api-key']
    TAVILY_API_KEY = $Qa['fake-web.api-key']
} ("java -jar `"$($jar.FullName)`" --app.places.base-url=$google --app.geocoding.base-url=$google " +
   "--app.web-search.base-url=$google --app.exa.base-url=$google/exa --app.web-search.open-sites=false " +
   "--app.site-dns.servers= " +
   "--app.video.worker-enabled=false") $RunDir

Write-Host "3/3 Frontend (porta $FrontendPort)..."
# --bypass-lock: o Vite 8 recusa um 2o dev server do mesmo projeto, e o de desenvolvimento
# (5174) pode estar ligado; aqui e outra porta e outro backend, entao nao ha conflito.
Start-Detached 'frontend' @{ BACKEND_URL = $Qa['backend.url'] } "npm run dev -- --port $FrontendPort --bypass-lock" `
    (Join-Path $ProjectsRoot 'Frontend')

Wait-Url "$($Qa['backend.url'])/actuator/health" 180
Wait-Url $Qa['frontend.url'] 90

Write-Host ''
Write-Host "Pronto: backend $($Qa['backend.url']) | frontend $($Qa['frontend.url']) | Postgres 127.0.0.1:$DbPort"
Write-Host 'Testes: mvn test     Desligar: env\down.cmd'

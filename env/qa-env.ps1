# Carregado por up.ps1 e down.ps1: le qa.properties (a mesma configuracao dos testes) e
# exporta as variaveis do docker compose. So ASCII de proposito (o PowerShell 5.1 le .ps1
# sem BOM como ANSI).

$QaRoot = Split-Path -Parent $PSScriptRoot
$ProjectsRoot = Split-Path -Parent $QaRoot
$RunDir = Join-Path $PSScriptRoot '.run'
$ComposeFile = Join-Path $PSScriptRoot 'docker-compose.test.yml'

$Qa = @{}
Get-Content (Join-Path $QaRoot 'qa-support\src\main\resources\qa.properties') | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith('#') -and $line.Contains('=')) {
        $i = $line.IndexOf('=')
        $Qa[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim()
    }
}

$BackendPort = ([uri]$Qa['backend.url']).Port
$FrontendPort = ([uri]$Qa['frontend.url']).Port
$GooglePort = [int]$Qa['fake-google.port']
$DbPort = [int]$Qa['db.port']

$env:QA_DB_NAME = $Qa['db.name']
$env:QA_DB_USER = $Qa['db.user']
$env:QA_DB_PASSWORD = $Qa['db.password']
$env:QA_DB_PORT = "$DbPort"

# O PID so e nosso se o processo ainda for o que subimos (evita matar um PID reaproveitado).
function Get-QaProcess([string]$Name, [string]$Marker) {
    $pidFile = Join-Path $RunDir "$Name.pid"
    if (-not (Test-Path $pidFile)) { return $null }
    $id = [int](Get-Content $pidFile)
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId = $id" -ErrorAction SilentlyContinue
    if ($proc -and $proc.CommandLine -and $proc.CommandLine.Contains($Marker)) { return $id }
    return $null
}

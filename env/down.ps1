<#
  Desliga o ambiente de teste do vitrify-qa: para o frontend e o backend que o up.ps1 subiu
  (so se o PID ainda for deles), derruba o Postgres de teste (os dados somem: tmpfs) e apaga
  os arquivos gerados. Os logs ficam em env\.run ate o proximo up.
#>
$ErrorActionPreference = 'Continue'
. (Join-Path $PSScriptRoot 'qa-env.ps1')

foreach ($target in @(@{ Name = 'frontend'; Marker = 'npm run dev' }, @{ Name = 'backend'; Marker = 'vitrify' })) {
    $id = Get-QaProcess $target.Name $target.Marker
    if ($id) {
        taskkill /PID $id /T /F | Out-Null
        Write-Host "$($target.Name) parado (PID $id)."
    }
    $pidFile = Join-Path $RunDir "$($target.Name).pid"
    if (Test-Path $pidFile) { Remove-Item $pidFile }
}

docker compose --progress plain -f $ComposeFile down -v
$storage = Join-Path $RunDir 'storage'
if (Test-Path $storage) { Remove-Item -Recurse -Force $storage }
Write-Host 'Ambiente de teste desligado.'

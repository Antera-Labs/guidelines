# Lanza correr.sh desde PowerShell con el bash de Git (el «bash» de Windows puede ser el de WSL).
#   .\tests\navegador\correr.ps1 -Flujo comite -Visual
param(
    [string]$Flujo = 'todos',
    [switch]$Visual,
    [switch]$Conservar,
    [switch]$Eliminar,
    [switch]$Listar
)
$bash = Join-Path (git --exec-path) '..\..\..\bin\bash.exe'
if (-not (Test-Path $bash)) { throw 'No se encontró el bash de Git para Windows.' }
$opciones = @('--flujo', $Flujo)
if ($Visual) { $opciones += '--visual' }
if ($Conservar) { $opciones += '--conservar' }
if ($Eliminar) { $opciones += '--eliminar' }
if ($Listar) { $opciones += '--listar' }
& $bash (Join-Path $PSScriptRoot 'correr.sh').Replace('\', '/') @opciones
exit $LASTEXITCODE

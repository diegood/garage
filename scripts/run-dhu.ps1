# Lanza el Desktop Head Unit (simulador de Android Auto) contra el movil por USB.
# Requisitos en el movil: Android Auto real (no el stub), modo desarrollador de Android Auto
# activado y "Iniciar servidor de unidad principal" pulsado en su menu (tres puntos).
param(
    [string]$Serial = "RF8R41TVD9W",
    [string]$Config = "default_720p.ini"
)

$sdk = "D:\descargas\SDK"
$adb = "$sdk\platform-tools\adb.exe"
$dhuDir = "$sdk\extras\google\auto"

& $adb -s $Serial forward tcp:5277 tcp:5277
if ($LASTEXITCODE -ne 0) { Write-Error "No se pudo hacer adb forward. Esta el movil conectado?"; exit 1 }

Set-Location $dhuDir
& ".\desktop-head-unit.exe" -c "config\$Config"

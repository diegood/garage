<#
.SYNOPSIS
  Compila Garage Almeria y lo sube a Google Play (por defecto, prueba interna).

.DESCRIPTION
  1. Pruebas unitarias y app bundle de release firmado (keystore.properties, fuera de git).
  2. Sube el .aab con scripts\subir-play.mjs (API de Google Play con cuenta de servicio),
     La versión sale de git (código = nº de commits), así que cada commit nuevo publica.

  Android Auto en coches reales solo acepta apps de plantilla instaladas desde Play,
  así que cada cambio visible en el coche pasa por aquí.

  Cuenta de servicio: variable GARAGE_PLAY_CUENTA; por defecto la de papelitos
  (misma cuenta de desarrollador; necesita permiso sobre esta app en Play Console).

.EXAMPLE
  .\scripts\publicar-play.ps1 -Prueba
  Compila y comprueba el acceso a Play, sin subir.
#>
[CmdletBinding()]
param(
  [ValidateSet('internal', 'alpha', 'beta')]
  [string]$Pista = 'internal',
  # Compila y comprueba el acceso, pero no sube nada.
  [switch]$Prueba
)

$ErrorActionPreference = 'Stop'
$Paquete = 'com.github.diegood.mygaragedoor'
$Repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Cuenta = if ($env:GARAGE_PLAY_CUENTA) { $env:GARAGE_PLAY_CUENTA } else {
  (Get-ChildItem 'D:\proyectos\papelitos\firebase' -Filter 'cuenta_servicio_*play*.json' -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
}
if (-not $Cuenta -or -not (Test-Path $Cuenta)) { throw 'Falta la cuenta de servicio de Google Play (GARAGE_PLAY_CUENTA).' }
if (-not (Test-Path (Join-Path $Repo 'keystore.properties'))) { throw 'Falta keystore.properties (firma de release).' }
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio2\jbr' }

function Ejecutar([string]$Comando, [string[]]$Argumentos) {
  & $Comando @Argumentos
  if ($LASTEXITCODE -ne 0) { throw "Falló: $Comando $($Argumentos -join ' ') (código $LASTEXITCODE)" }
}

# Misma formula que app\build.gradle.kts: codigo = nº de commits, nombre = base.codigo
$gradle = Get-Content (Join-Path $Repo 'app\build.gradle.kts') -Raw
$Codigo = "$(& git -C $Repo rev-list --count HEAD)".Trim()
$Nombre = "$([regex]::Match($gradle, 'versionBase\s*=\s*"([^"]+)"').Groups[1].Value).$Codigo"
Write-Host "Versión $Nombre (código $Codigo) -> pista $Pista" -ForegroundColor Green

$subidor = Join-Path $PSScriptRoot 'subir-play.mjs'
Ejecutar node @($subidor, '--cuenta', $Cuenta, '--paquete', $Paquete, '--pista', $Pista, '--comprobar')

Push-Location $Repo
try { Ejecutar (Join-Path $Repo 'gradlew.bat') @(':app:testReleaseUnitTest', ':app:bundleRelease', '--console=plain', '-q') }
finally { Pop-Location }
$aab = Join-Path $Repo 'app\build\outputs\bundle\release\app-release.aab'
if (-not (Test-Path $aab)) { throw "No se generó $aab" }

if ($Prueba) { Write-Host "Modo prueba: compilado $aab, nada subido." -ForegroundColor Yellow; return }
& node $subidor --cuenta $Cuenta --paquete $Paquete --aab $aab --codigo $Codigo --nombre $Nombre --pista $Pista
if ($LASTEXITCODE -eq 3) { Write-Host 'Esa versión ya estaba en Play.' -ForegroundColor Yellow }
elseif ($LASTEXITCODE -ne 0) { throw 'Falló la subida a Google Play.' }

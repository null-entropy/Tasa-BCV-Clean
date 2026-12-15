#Requires -Version 5.1
<#
Prepara la app, verifica el archivo instalable, guarda una copia en entregas\
y (si hay un telefono conectado) la instala conservando los datos y la abre.

Uso:
    .\herramientas\probar.ps1
    .\herramientas\probar.ps1 -SoloPreparar
    .\herramientas\probar.ps1 -Dispositivo "SERIAL"
    .\herramientas\probar.ps1 -Captura

Nunca desinstala, nunca borra datos y nunca publica en GitHub.
#>
[CmdletBinding()]
param(
    [switch]$SoloPreparar,
    [switch]$Captura,
    [string]$Dispositivo = ""
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "comun.ps1")

$Raiz = Split-Path -Parent $PSScriptRoot
$Paquete = $script:PaqueteEsperado

function Get-VersionInstalada {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [Parameter(Mandatory = $true)][string]$Serial
    )

    $r = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $Serial, "shell", "dumpsys", "package", $Paquete)
    $texto = $r.Output -join "`n"
    $codigo = $null
    $nombre = $null
    if ($texto -match '(?m)^\s*versionCode=(\d+)') { $codigo = [int]$Matches[1] }
    if ($texto -match '(?m)^\s*versionName=([^\r\n]+)') { $nombre = $Matches[1].Trim() }
    if ($null -eq $codigo) { return $null }
    return [pscustomobject]@{
        VersionCode = $codigo
        VersionName = $nombre
    }
}

try {
    $Sdk = Get-SdkPath -Root $Raiz
    $Adb = Join-Path $Sdk "platform-tools\adb.exe"
    $Aapt2 = Find-BuildTool -Sdk $Sdk -Nombre "aapt2.exe"
    $ApkSigner = Find-BuildTool -Sdk $Sdk -Nombre "apksigner.bat"

    $gradlew = Join-Path $Raiz "gradlew.bat"
    if (-not (Test-Path -LiteralPath $gradlew)) { throw "No se encontro gradlew.bat en la raiz del proyecto." }

    if (-not (Test-Path -LiteralPath (Join-Path $Raiz "keystore.properties"))) {
        throw "Falta keystore.properties: sin la llave de firma no se puede preparar la entrega."
    }

    Write-Host "[1/5] Preparando la app (assembleRelease)..."
    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    Push-Location $Raiz
    try {
        & $gradlew "assembleRelease" "--console=plain"
        $codigoGradle = $LASTEXITCODE
    } finally {
        Pop-Location
        $ErrorActionPreference = $anterior
    }
    if ($codigoGradle -ne 0) {
        throw "La preparacion de la app fallo. No se instalo ningun archivo viejo."
    }

    $apkCompilado = Join-Path $Raiz "app\build\outputs\apk\release\app-release.apk"
    if (-not (Test-Path -LiteralPath $apkCompilado)) {
        throw "La preparacion termino pero no se encontro el archivo instalable esperado."
    }

    Write-Host "[2/5] Verificando paquete, version y firma..."
    $info = Get-ApkInfo -Apk $apkCompilado -Aapt2 $Aapt2
    if ($info.Package -ne $Paquete) {
        throw "El paquete del archivo instalable es '$($info.Package)' y se esperaba '$Paquete'."
    }

    $firma = Assert-ApkFirmada -Apk $apkCompilado -ApkSigner $ApkSigner

    $versionAgents = Get-AgentsVersion -Root $Raiz
    if ($versionAgents.VersionCode -ne $info.VersionCode -or $versionAgents.VersionName -ne $info.VersionName) {
        throw "AGENTS.md dice versionCode $($versionAgents.VersionCode) / versionName $($versionAgents.VersionName), pero el archivo instalable tiene $($info.VersionCode) / $($info.VersionName). Actualiza AGENTS.md antes de probar."
    }

    $apkSha = Get-FileSha256 -Path $apkCompilado
    $apkBytes = (Get-Item -LiteralPath $apkCompilado).Length
    $huellaFuente = Get-SourceFingerprint -Root $Raiz

    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $headSha = (& git -C $Raiz rev-parse HEAD 2>$null | Out-String).Trim()
        $estadoGit = (& git -C $Raiz status --porcelain=v1 2>$null | Out-String).Trim()
    } finally {
        $ErrorActionPreference = $anterior
    }
    if ([string]::IsNullOrWhiteSpace($headSha)) { throw "No se pudo leer el estado de Git del proyecto." }

    Write-Host "[3/5] Guardando copia de prueba en entregas\..."
    $entregas = Join-Path $Raiz "entregas"
    if (-not (Test-Path -LiteralPath $entregas)) {
        New-Item -ItemType Directory -Path $entregas | Out-Null
    }

    # Limpia solo copias de otras versiones que hayan quedado de ciclos anteriores.
    foreach ($archivo in Get-ChildItem -LiteralPath $entregas -File) {
        if ($archivo.Name -match '^TasaBCV-Clean-v(.+)-[0-9a-f]{8}\.(apk|json)$') {
            if ($Matches[1] -ne $info.VersionName) {
                Remove-Item -LiteralPath $archivo.FullName -Force
            }
        } elseif ($archivo.Name -match '^captura-v(.+)-[0-9a-f]{8}\.png$') {
            if ($Matches[1] -ne $info.VersionName) {
                Remove-Item -LiteralPath $archivo.FullName -Force
            }
        }
    }

    $base = "TasaBCV-Clean-v$($info.VersionName)-$($apkSha.Substring(0, 8))"
    $apkPrueba = Join-Path $entregas "$base.apk"
    $fichaPrueba = Join-Path $entregas "$base.json"
    Copy-Item -LiteralPath $apkCompilado -Destination $apkPrueba -Force

    $ficha = [ordered]@{
        VersionName       = $info.VersionName
        VersionCode       = $info.VersionCode
        PackageName       = $info.Package
        ApkFile           = "$base.apk"
        ApkSha256         = $apkSha
        ApkSize           = $apkBytes
        CertSha256        = $firma.Sha256
        SourceFingerprint = $huellaFuente
        GitHead           = $headSha
        GitClean          = [string]::IsNullOrWhiteSpace($estadoGit)
        BuildTimeUtc      = [DateTime]::UtcNow.ToString("o")
    } | ConvertTo-Json -Depth 4

    $utf8SinBom = New-Object System.Text.UTF8Encoding($false)
    [IO.File]::WriteAllText($fichaPrueba, $ficha, $utf8SinBom)

    Write-Host "      Archivo: $apkPrueba"
    Write-Host "      Huella SHA-256: $apkSha"

    if ($SoloPreparar) {
        Write-Host ""
        Write-Host "Preparacion completada. No se instalo ni se publico nada."
        exit 0
    }

    Write-Host "[4/5] Buscando telefono conectado..."
    if (-not (Test-Path -LiteralPath $Adb)) {
        throw "No se encontro adb en el SDK: $Adb"
    }

    $disp = Invoke-Captura -Archivo $Adb -Argumentos @("devices")
    $estados = @()
    foreach ($linea in $disp.Output) {
        if ($linea -match '^\s*(\S+)\s+(device|unauthorized|offline|recovery|sideload|bootloader)\s*$') {
            $estados += [pscustomobject]@{
                Serial = $Matches[1]
                Estado = $Matches[2]
            }
        }
    }

    if (-not [string]::IsNullOrWhiteSpace($Dispositivo)) {
        $elegido = $estados | Where-Object { $_.Serial -eq $Dispositivo }
        if ($null -eq $elegido) {
            $lista = if ($estados.Count -gt 0) { ($estados | ForEach-Object { "$($_.Serial) [$($_.Estado)]" }) -join ", " } else { "ninguno" }
            throw "El telefono indicado '$Dispositivo' no aparece. Conectados: $lista."
        }
    } else {
        if ($estados.Count -eq 0) {
            throw "No hay ningun telefono conectado. Conectalo por cable, activa 'Depuracion por USB' en Opciones de desarrollador y acepta el aviso que aparece en el telefono."
        }
        if ($estados.Count -gt 1) {
            $lista = ($estados | ForEach-Object { "$($_.Serial) [$($_.Estado)]" }) -join ", "
            throw "Hay mas de un telefono conectado ($lista). Repite el comando agregando -Dispositivo `"SERIAL`" para elegir uno."
        }
        $elegido = $estados[0]
    }

    if ($elegido.Estado -ne "device") {
        if ($elegido.Estado -eq "unauthorized") {
            throw "El telefono aparece conectado pero no ha autorizado a este computador. Desbloquealo, acepta el aviso de 'Depuracion por USB' y vuelve a intentar."
        }
        throw "El telefono aparece en estado '$($elegido.Estado)'. Desconectalo y vuelve a conectarlo, luego intenta de nuevo."
    }

    $serial = $elegido.Serial
    $instalada = Get-VersionInstalada -Adb $Adb -Serial $serial
    if ($null -ne $instalada -and $instalada.VersionCode -gt $info.VersionCode) {
        throw "El telefono tiene instalada la version $($instalada.VersionName) ($($instalada.VersionCode)), que es mayor que la nueva $($info.VersionName) ($($info.VersionCode)). Android no permite bajar el numero interno sin desinstalar. Hay que elegir un numero de version mayor; no se desinstalo nada."
    }

    Write-Host "[5/5] Instalando en el telefono $serial conservando los datos..."
    $instalacion = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "install", "-r", $apkPrueba)
    $textoInstalacion = $instalacion.Output -join "`n"
    $resumenInstalacion = ($textoInstalacion -replace '\s+', ' ').Trim()

    if ($instalacion.ExitCode -ne 0 -or $textoInstalacion -notmatch '(?m)^Success\s*$') {
        if ($resumenInstalacion -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|signatures do not match') {
            throw "El telefono tiene la app firmada con otra llave, asi que Android no permite instalarla encima. No se desinstalo nada: hay que revisar la firma antes de continuar."
        }
        if ($resumenInstalacion -match 'INSTALL_FAILED_USER_RESTRICTED') {
            throw "El telefono bloqueo la instalacion por cable. Activa 'Instalar mediante USB' en Opciones de desarrollador (algunos fabricantes lo piden) y vuelve a intentar. No se desinstalo nada."
        }
        if ($resumenInstalacion -match 'INSTALL_FAILED_VERSION_DOWNGRADE') {
            throw "Android rechazo la instalacion porque el numero interno no es mayor. Elige un numero de version mayor; no se desinstalo nada."
        }
        throw "No se pudo instalar en el telefono: $resumenInstalacion"
    }

    $instaladaAhora = Get-VersionInstalada -Adb $Adb -Serial $serial
    if ($null -eq $instaladaAhora -or
        $instaladaAhora.VersionCode -ne $info.VersionCode -or
        $instaladaAhora.VersionName -ne $info.VersionName) {
        $actual = if ($null -eq $instaladaAhora) { "desconocida" } else { "$($instaladaAhora.VersionName) ($($instaladaAhora.VersionCode))" }
        throw "La instalacion respondio correctamente pero el telefono muestra la version $actual. Revisa el telefono antes de continuar."
    }

    $null = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "shell", "am", "force-stop", $Paquete)
    $null = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "logcat", "-c")
    $inicio = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "shell", "am", "start", "-W", "-n", "$Paquete/.MainActivity")
    $textoInicio = $inicio.Output -join "`n"
    if ($inicio.ExitCode -ne 0 -or $textoInicio -notmatch 'Status:\s*ok') {
        throw "La app se instalo pero no se pudo abrir automaticamente: $($textoInicio -replace '\s+', ' ')"
    }

    Start-Sleep -Seconds 2
    $proceso = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "shell", "pidof", $Paquete)
    $textoProceso = ($proceso.Output -join " ").Trim()
    if ($textoProceso -notmatch '^\d+') {
        throw "La app se instalo pero se cerro al abrir. Revisa el telefono y el registro de errores."
    }

    $log = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "logcat", "-d", "-t", "500")
    $textoLog = $log.Output -join "`n"
    if ($textoLog -match 'FATAL EXCEPTION' -and $textoLog -match [regex]::Escape("Process: $Paquete")) {
        throw "La app abrio pero su registro muestra un cierre inesperado. No se puede dar la prueba por buena."
    }

    if ($Captura) {
        $remoto = "/sdcard/tasabcv_captura_tmp.png"
        $captura = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "shell", "screencap", "-p", $remoto)
        if ($captura.ExitCode -eq 0) {
            $capturaLocal = Join-Path $entregas "captura-v$($info.VersionName)-$($apkSha.Substring(0, 8)).png"
            $bajada = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "pull", $remoto, $capturaLocal)
            $null = Invoke-Captura -Archivo $Adb -Argumentos @("-s", $serial, "shell", "rm", $remoto)
            if ($bajada.ExitCode -eq 0 -and (Test-Path -LiteralPath $capturaLocal)) {
                Write-Host "      Captura: $capturaLocal"
            }
        }
    }

    $antes = if ($null -eq $instalada) { "no estaba instalada" } else { "$($instalada.VersionName) ($($instalada.VersionCode))" }

    Write-Host ""
    Write-Host "PRUEBA LISTA"
    Write-Host "  Version nueva: $($info.VersionName) ($($info.VersionCode))"
    Write-Host "  Version instalada antes: $antes"
    Write-Host "  Telefono: $serial (version instalada ahora: $($instaladaAhora.VersionName) $($instaladaAhora.VersionCode))"
    Write-Host "  Archivo de prueba: $apkPrueba"
    Write-Host "  Huella SHA-256: $apkSha"
    Write-Host "  Tamano: $apkBytes bytes"
    Write-Host "  Firma: valida ($($firma.Dn))"
    Write-Host "  App abierta y activa: si"
    Write-Host "  Cierres inesperados en el registro: no se detectaron"
    Write-Host "  NO se publico nada. La version publica en GitHub sigue igual."
} catch {
    Write-Host ""
    Write-Host "ERROR: $($_.Exception.Message)"
    exit 1
}

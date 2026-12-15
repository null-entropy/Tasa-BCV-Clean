# Funciones compartidas por probar.ps1 y publicar.ps1.
# Compatible con Windows PowerShell 5.1. Sin dependencias externas.

$script:CertificadoDnEsperado = "CN=Dolar BCV, OU=App, O=Dolar BCV, L=Caracas, ST=Distrito Capital, C=VE"
$script:CertificadoSha256Esperado = "0e3eea8bfe7bb0bc24492b488b82d86839a0c2453167d710eaa6bc1f30eaef37"
$script:PaqueteEsperado = "com.tasabcv.app"

function Invoke-Captura {
    param(
        [Parameter(Mandatory = $true)][string]$Archivo,
        [string[]]$Argumentos = @()
    )

    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $lineas = @()
        & $Archivo @Argumentos 2>&1 | ForEach-Object {
            if ($null -ne $_) { $lineas += $_.ToString() }
        }
        $codigo = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $anterior
    }

    return [pscustomobject]@{
        Output   = [string[]]$lineas
        ExitCode = $codigo
    }
}

function Get-SdkPath {
    param([Parameter(Mandatory = $true)][string]$Root)

    $candidatos = New-Object System.Collections.Generic.List[string]

    $localProperties = Join-Path $Root "local.properties"
    if (Test-Path -LiteralPath $localProperties) {
        foreach ($linea in [IO.File]::ReadAllLines($localProperties)) {
            if ($linea -match '^\s*sdk\.dir\s*=\s*(.+?)\s*$') {
                $valor = $Matches[1].Trim().Trim('"')
                # Desescapa formato de propiedades Java: C\:\\Android\\Sdk -> C:\Android\Sdk
                $valor = $valor -replace '\\(.)', '$1'
                $candidatos.Add($valor)
            }
        }
    }

    if ($env:ANDROID_HOME) { $candidatos.Add($env:ANDROID_HOME) }
    if ($env:ANDROID_SDK_ROOT) { $candidatos.Add($env:ANDROID_SDK_ROOT) }
    $candidatos.Add("C:\Android\Sdk")

    foreach ($candidato in $candidatos) {
        if ([string]::IsNullOrWhiteSpace($candidato)) { continue }
        if ((Test-Path -LiteralPath (Join-Path $candidato "platform-tools\adb.exe")) -or
            (Test-Path -LiteralPath (Join-Path $candidato "build-tools"))) {
            return [IO.Path]::GetFullPath($candidato)
        }
    }

    throw "No se encontro el SDK de Android. Revisa local.properties o la carpeta C:\Android\Sdk."
}

function Find-BuildTool {
    param(
        [Parameter(Mandatory = $true)][string]$Sdk,
        [Parameter(Mandatory = $true)][string]$Nombre
    )

    $buildTools = Join-Path $Sdk "build-tools"
    if (-not (Test-Path -LiteralPath $buildTools)) {
        throw "No existe la carpeta build-tools dentro del SDK: $buildTools"
    }

    $preferida = Join-Path $buildTools "34.0.0\$Nombre"
    if (Test-Path -LiteralPath $preferida) { return $preferida }

    $versiones = Get-ChildItem -LiteralPath $buildTools -Directory |
        Sort-Object { try { [version]$_.Name } catch { [version]"0.0" } } -Descending
    foreach ($version in $versiones) {
        $ruta = Join-Path $version.FullName $Nombre
        if (Test-Path -LiteralPath $ruta) { return $ruta }
    }

    throw "No se encontro '$Nombre' dentro de la carpeta build-tools del SDK."
}

function Get-ApkInfo {
    param(
        [Parameter(Mandatory = $true)][string]$Apk,
        [Parameter(Mandatory = $true)][string]$Aapt2
    )

    $resultado = Invoke-Captura -Archivo $Aapt2 -Argumentos @("dump", "badging", $Apk)
    if ($resultado.ExitCode -ne 0) {
        throw "No se pudo leer la informacion del archivo instalable: $($resultado.Output -join ' ')"
    }

    foreach ($linea in $resultado.Output) {
        if ($linea -match "^package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'") {
            return [pscustomobject]@{
                Package     = $Matches[1]
                VersionCode = [int]$Matches[2]
                VersionName = $Matches[3]
            }
        }
    }

    throw "El archivo instalable no tiene la informacion de paquete y version esperada."
}

function Assert-ApkFirmada {
    param(
        [Parameter(Mandatory = $true)][string]$Apk,
        [Parameter(Mandatory = $true)][string]$ApkSigner
    )

    $resultado = Invoke-Captura -Archivo $ApkSigner -Argumentos @("verify", "--verbose", "--print-certs", $Apk)
    $texto = $resultado.Output -join "`n"

    if ($resultado.ExitCode -ne 0 -or $texto -notmatch '(?m)^Verifies\s*$') {
        throw "La firma del archivo instalable no es valida. No se puede instalar ni publicar."
    }

    if ($texto -notmatch '(?m)^Number of signers:\s*1\s*$') {
        throw "El archivo instalable debe tener exactamente un firmante."
    }

    $dn = $null
    $sha = $null
    if ($texto -match '(?m)^Signer #1 certificate DN:\s*(.+?)\s*$') { $dn = $Matches[1].Trim() }
    if ($texto -match '(?m)^Signer #1 certificate SHA-256 digest:\s*([0-9a-fA-F]+)\s*$') { $sha = $Matches[1].Trim().ToLowerInvariant() }

    if (-not $dn -or $dn -ne $script:CertificadoDnEsperado) {
        throw "El sello de firma no corresponde a Dolar BCV. Se esperaba: $($script:CertificadoDnEsperado)."
    }
    if (-not $sha -or $sha -ne $script:CertificadoSha256Esperado) {
        throw "La huella de la llave de firma no coincide con la de la app publicada. No se continua."
    }

    return [pscustomobject]@{
        Dn           = $dn
        Sha256       = $sha
        SalidaCruda  = $texto
    }
}

function Get-FileSha256 {
    param([Parameter(Mandatory = $true)][string]$Path)
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Get-SourceFingerprint {
    param([Parameter(Mandatory = $true)][string]$Root)

    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $listado = @(& git -C $Root ls-files --cached --others --exclude-standard 2>$null)
        $codigo = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $anterior
    }
    if ($codigo -ne 0) { throw "No se pudo leer la lista de archivos del proyecto con git." }

    $archivos = $listado |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) } |
        Sort-Object -Unique

    $sha = [System.Security.Cryptography.SHA256]::Create()
    $sb = New-Object System.Text.StringBuilder
    try {
        foreach ($relativo in $archivos) {
            $completo = Join-Path $Root ($relativo -replace '/', '\')
            if (-not (Test-Path -LiteralPath $completo -PathType Leaf)) { continue }

            $stream = [IO.File]::OpenRead($completo)
            try {
                $hashArchivo = ([BitConverter]::ToString($sha.ComputeHash($stream)) -replace '-', '').ToLowerInvariant()
            } finally {
                $stream.Dispose()
            }
            [void]$sb.Append($relativo).Append('|').Append($hashArchivo).Append("`n")
        }
        $bytes = [Text.Encoding]::UTF8.GetBytes($sb.ToString())
        $final = ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
    return $final
}

function Get-AgentsVersion {
    param([Parameter(Mandatory = $true)][string]$Root)

    $ruta = Join-Path $Root "AGENTS.md"
    if (-not (Test-Path -LiteralPath $ruta)) { throw "No existe AGENTS.md en la raiz del proyecto." }
    $texto = [IO.File]::ReadAllText($ruta, [Text.Encoding]::UTF8)

    if ($texto -notmatch 'Versi.n actual:\s*`versionCode\s+(\d+)\s*/\s*versionName\s+([0-9]+(?:\.[0-9]+)+)`') {
        throw "No se encontro la linea 'Version actual: versionCode X / versionName Y' en AGENTS.md."
    }
    return [pscustomobject]@{
        VersionCode = [int]$Matches[1]
        VersionName = $Matches[2]
    }
}

function Get-GitHubHeaders {
    $anteriorPrompt = $env:GIT_TERMINAL_PROMPT
    $anteriorGcm = $env:GCM_INTERACTIVE
    $env:GIT_TERMINAL_PROMPT = "0"
    $env:GCM_INTERACTIVE = "Never"
    try {
        $credencial = ("protocol=https`nhost=github.com`n`n" | & git credential fill 2>$null) | Out-String
        $codigo = $LASTEXITCODE
    } finally {
        if ($null -eq $anteriorPrompt) { Remove-Item Env:GIT_TERMINAL_PROMPT -ErrorAction SilentlyContinue } else { $env:GIT_TERMINAL_PROMPT = $anteriorPrompt }
        if ($null -eq $anteriorGcm) { Remove-Item Env:GCM_INTERACTIVE -ErrorAction SilentlyContinue } else { $env:GCM_INTERACTIVE = $anteriorGcm }
    }

    if ($codigo -ne 0 -or $credencial -notmatch '(?m)^password=([^\r\n]+)') {
        throw "No hay una credencial de GitHub guardada en este equipo. Inicia sesion con git o el administrador de credenciales."
    }

    $token = $Matches[1].Trim()
    return @{
        Authorization = "Bearer $token"
        Accept        = "application/vnd.github+json"
        "User-Agent"  = "TasaBCVClean-Release"
    }
}

function Get-GitHubList {
    param(
        [Parameter(Mandatory = $true)][string]$Uri,
        [Parameter(Mandatory = $true)][hashtable]$Headers
    )

    $todos = @()
    $pagina = 1
    while ($true) {
        $separador = if ($Uri -match '\?') { '&' } else { '?' }
        $respuesta = Invoke-RestMethod -Uri "$Uri${separador}per_page=100&page=$pagina" -Headers $Headers -Method Get
        if ($null -eq $respuesta) { break }
        $items = @($respuesta)
        if ($items.Count -eq 0) { break }
        $todos += $items
        if ($items.Count -lt 100) { break }
        $pagina++
    }
    return $todos
}

function Get-ValorObjeto {
    param(
        [Parameter(Mandatory = $true)]$Objeto,
        [Parameter(Mandatory = $true)][string]$Propiedad
    )
    if ($null -eq $Objeto) { return $null }
    $prop = $Objeto.PSObject.Properties[$Propiedad]
    if ($null -eq $prop) { return $null }
    return $prop.Value
}

function Compare-Versiones {
    param(
        [Parameter(Mandatory = $true)][string]$A,
        [Parameter(Mandatory = $true)][string]$B
    )
    $partesA = $A.Split('.') | ForEach-Object { [int]$_ }
    $partesB = $B.Split('.') | ForEach-Object { [int]$_ }
    $max = [Math]::Max($partesA.Count, $partesB.Count)
    for ($i = 0; $i -lt $max; $i++) {
        $va = if ($i -lt $partesA.Count) { $partesA[$i] } else { 0 }
        $vb = if ($i -lt $partesB.Count) { $partesB[$i] } else { 0 }
        if ($va -gt $vb) { return 1 }
        if ($va -lt $vb) { return -1 }
    }
    return 0
}

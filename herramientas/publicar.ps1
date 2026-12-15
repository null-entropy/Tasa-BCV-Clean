#Requires -Version 5.1
<#
Publica en GitHub exactamente una copia aprobada guardada en entregas\.

Uso:
    .\herramientas\publicar.ps1 -Apk "entregas\TasaBCV-Clean-v4.9.11-xxxxxxxx.apk" -Version "4.9.11" -Notas "Resumen en lenguaje llano." -Simular
    .\herramientas\publicar.ps1 -Apk "entregas\TasaBCV-Clean-v4.9.11-xxxxxxxx.apk" -Version "4.9.11" -NotasArchivo "notas.txt" -Confirmar

Sin -Simular exige -Confirmar. Nunca imprime ni guarda la credencial de GitHub.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Apk,
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Notas = "",
    [string]$NotasArchivo = "",
    [switch]$Simular,
    [switch]$Confirmar
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "comun.ps1")

$Raiz = Split-Path -Parent $PSScriptRoot
$Owner = "null-entropy"
$Repo = "Tasa-BCV-Clean"
$Api = "https://api.github.com/repos/$Owner/$Repo"
$NombreActivo = "TasaBCV-Clean.apk"
$TipoActivo = "application/vnd.android.package-archive"
$Entregas = Join-Path $Raiz "entregas"

function Get-HttpStatusCode {
    param($RegistroError)
    try {
        $respuesta = $RegistroError.Exception.Response
        if ($null -ne $respuesta) { return [int]$respuesta.StatusCode }
    } catch {}
    return 0
}

function Invoke-ConReintento {
    param(
        [Parameter(Mandatory = $true)][scriptblock]$Accion,
        [int]$Intentos = 3,
        [int]$EsperaSegundos = 2
    )
    for ($i = 1; $i -le $Intentos; $i++) {
        try { return & $Accion } catch {
            if ($i -eq $Intentos) { throw }
            Start-Sleep -Seconds $EsperaSegundos
        }
    }
}

function Remove-Recurso {
    param(
        [Parameter(Mandatory = $true)][string]$Uri,
        [Parameter(Mandatory = $true)][hashtable]$Headers
    )
    for ($i = 1; $i -le 3; $i++) {
        try {
            Invoke-RestMethod -Uri $Uri -Headers $Headers -Method Delete | Out-Null
            return
        } catch {
            if ((Get-HttpStatusCode $_) -eq 404) { return }
            if ($i -eq 3) { throw }
            Start-Sleep -Seconds 2
        }
    }
}

function Get-ActivoEsperado {
    param(
        $Release,
        [string]$Nombre,
        [long]$Tamano,
        [string]$Sha
    )
    $assets = @(Get-ValorObjeto -Objeto $Release -Propiedad "assets")
    if ($assets.Count -ne 1) { return $null }
    $activo = $assets[0]
    if ([string](Get-ValorObjeto -Objeto $activo -Propiedad "name") -ne $Nombre) { return $null }
    if ([long](Get-ValorObjeto -Objeto $activo -Propiedad "size") -ne $Tamano) { return $null }
    $digest = [string](Get-ValorObjeto -Objeto $activo -Propiedad "digest")
    if ([string]::IsNullOrWhiteSpace($digest)) { return $null }
    if ($digest.ToLowerInvariant() -ne "sha256:$Sha") { return $null }
    return $activo
}

function Test-DescargaPublica {
    param(
        [Parameter(Mandatory = $true)][string]$Url,
        [Parameter(Mandatory = $true)][string]$ShaEsperado,
        [Parameter(Mandatory = $true)][long]$TamanoEsperado,
        [int]$Intentos = 15,
        [int]$EsperaSegundos = 2
    )
    $temporal = Join-Path ([IO.Path]::GetTempPath()) ("tasabcv_descarga_" + [Guid]::NewGuid().ToString("N") + ".apk")
    try {
        for ($i = 1; $i -le $Intentos; $i++) {
            try {
                if (Test-Path -LiteralPath $temporal) { Remove-Item -LiteralPath $temporal -Force }
                Invoke-WebRequest -Uri $Url -OutFile $temporal -UseBasicParsing -TimeoutSec 60
                if ((Test-Path -LiteralPath $temporal) -and ((Get-Item -LiteralPath $temporal).Length -eq $TamanoEsperado)) {
                    if ((Get-FileSha256 -Path $temporal) -eq $ShaEsperado) { return $true }
                }
            } catch {}
            if ($i -lt $Intentos) { Start-Sleep -Seconds $EsperaSegundos }
        }
        return $false
    } finally {
        if (Test-Path -LiteralPath $temporal) { Remove-Item -LiteralPath $temporal -Force -ErrorAction SilentlyContinue }
    }
}

function Clear-Entregas {
    param([string]$Carpeta)
    if (-not (Test-Path -LiteralPath $Carpeta)) { return 0 }
    $borrados = 0
    foreach ($archivo in Get-ChildItem -LiteralPath $Carpeta -File) {
        if ($archivo.Extension -in @(".apk", ".json", ".png", ".sha256")) {
            Remove-Item -LiteralPath $archivo.FullName -Force
            $borrados++
        }
    }
    $restantes = @(Get-ChildItem -LiteralPath $Carpeta -Force)
    if ($restantes.Count -eq 0) {
        Remove-Item -LiteralPath $Carpeta -Force
    }
    return $borrados
}

try {
    $Version = $Version.Trim()
    if ($Version -match '^[vV]') { $Version = $Version.Substring(1) }
    if ($Version -notmatch '^\d+(\.\d+)+$') {
        throw "La version debe tener un formato como 4.9.11."
    }
    $Tag = "v$Version"

    if (-not [string]::IsNullOrWhiteSpace($NotasArchivo)) {
        $rutaNotas = if ([IO.Path]::IsPathRooted($NotasArchivo)) { $NotasArchivo } else { Join-Path $Raiz $NotasArchivo }
        if (-not (Test-Path -LiteralPath $rutaNotas)) { throw "No existe el archivo de notas: $rutaNotas" }
        $Notas = [IO.File]::ReadAllText($rutaNotas, [Text.Encoding]::UTF8)
    }
    $Notas = $Notas.Trim()
    if ([string]::IsNullOrWhiteSpace($Notas)) {
        throw "Faltan las notas de la version (-Notas o -NotasArchivo)."
    }
    if ($Notas.Length -gt 1200) {
        throw "Las notas son demasiado largas para el cartel de la app (maximo recomendado: 1200 caracteres)."
    }
    if ($Notas -match '\*\*|__|`|(?m)^#{1,6}\s|\[[^\]]+\]\(') {
        throw "Las notas deben ser texto plano y en lenguaje llano, sin negritas, titulos ni enlaces con formato Markdown."
    }

    $Sdk = Get-SdkPath -Root $Raiz
    $Aapt2 = Find-BuildTool -Sdk $Sdk -Nombre "aapt2.exe"
    $ApkSigner = Find-BuildTool -Sdk $Sdk -Nombre "apksigner.bat"

    if (-not [IO.Path]::IsPathRooted($Apk)) { $Apk = Join-Path $Raiz $Apk }
    $apkFull = [IO.Path]::GetFullPath($Apk)
    if (-not (Test-Path -LiteralPath $apkFull -PathType Leaf)) {
        throw "No existe el archivo instalable indicado: $apkFull"
    }
    $entregasFull = [IO.Path]::GetFullPath($Entregas).TrimEnd('\')
    $padreApk = [IO.Path]::GetDirectoryName($apkFull).TrimEnd('\')
    if ($padreApk -ne $entregasFull) {
        throw "Solo se puede publicar una copia guardada dentro de entregas\. No se publica desde app\build ni desde otra carpeta."
    }
    if ([IO.Path]::GetFileName($apkFull) -notmatch ("^TasaBCV-Clean-v" + [regex]::Escape($Version) + "-[0-9a-f]{8}\.apk$")) {
        throw "El nombre del archivo no corresponde a la version $Version dentro de entregas\."
    }

    $fichaPath = [IO.Path]::ChangeExtension($apkFull, ".json")
    if (-not (Test-Path -LiteralPath $fichaPath)) {
        throw "Falta la ficha de prueba que acompana al archivo. Prepara la copia con herramientas\probar.ps1."
    }
    $textoFicha = [IO.File]::ReadAllText($fichaPath, [Text.Encoding]::UTF8)
    $ficha = $textoFicha | ConvertFrom-Json

    $info = Get-ApkInfo -Apk $apkFull -Aapt2 $Aapt2
    if ($info.Package -ne $script:PaqueteEsperado) {
        throw "El paquete del archivo instalable no es $($script:PaqueteEsperado)."
    }
    if ($info.VersionName -ne $Version) {
        throw "El archivo instalable dice version $($info.VersionName), pero se intenta publicar la $Version."
    }

    $firma = Assert-ApkFirmada -Apk $apkFull -ApkSigner $ApkSigner
    $apkSha = Get-FileSha256 -Path $apkFull
    $apkBytes = (Get-Item -LiteralPath $apkFull).Length

    $fichaVersion = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "VersionName")
    $fichaCode = [long](Get-ValorObjeto -Objeto $ficha -Propiedad "VersionCode")
    $fichaPackage = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "PackageName")
    $fichaSha = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "ApkSha256")
    $fichaSize = [long](Get-ValorObjeto -Objeto $ficha -Propiedad "ApkSize")
    $fichaCert = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "CertSha256")
    $fichaFuente = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "SourceFingerprint")
    $estadoPublicacion = [string](Get-ValorObjeto -Objeto $ficha -Propiedad "EstadoPublicacion")

    if ($fichaVersion -ne $info.VersionName -or $fichaCode -ne $info.VersionCode -or
        $fichaPackage -ne $info.Package -or $fichaSha -ne $apkSha -or
        $fichaSize -ne $apkBytes -or $fichaCert -ne $firma.Sha256) {
        throw "La ficha de prueba no coincide con el archivo instalable. Vuelve a prepararlo y probarlo antes de publicar."
    }

    $huellaActual = Get-SourceFingerprint -Root $Raiz
    if ($fichaFuente -ne $huellaActual) {
        throw "El contenido del proyecto cambio despues de preparar esta copia. Vuelve a preparar la app y probarla; no se publicara una copia vieja."
    }

    $versionAgents = Get-AgentsVersion -Root $Raiz
    if ($versionAgents.VersionCode -ne $info.VersionCode -or $versionAgents.VersionName -ne $info.VersionName) {
        throw "AGENTS.md no coincide con la version del archivo instalable. Corrige AGENTS.md antes de publicar."
    }

    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $estadoGit = (& git -C $Raiz status --porcelain=v1 2>$null | Out-String).Trim()
        $headSha = (& git -C $Raiz rev-parse HEAD 2>$null | Out-String).Trim()
        $archivosGit = @(& git -C $Raiz ls-files 2>$null)
        $codigoGit = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $anterior
    }
    if ($codigoGit -ne 0 -or [string]::IsNullOrWhiteSpace($headSha)) {
        throw "No se pudo leer el estado de Git del proyecto."
    }
    if (-not [string]::IsNullOrWhiteSpace($estadoGit)) {
        throw "Hay cambios sin guardar en el proyecto. Primero guarda y sube los cambios aprobados; despues publica."
    }
    foreach ($archivoGit in $archivosGit) {
        if ($archivoGit -match '^(keystore/|keystore\.properties$|local\.properties$)' -or
            $archivoGit -match '\.apk$' -or $archivoGit -match '^entregas/') {
            throw "El proyecto tiene un archivo que nunca debe estar en Git: $archivoGit. Revisalo antes de continuar."
        }
    }

    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $headers = Get-GitHubHeaders

    $referenciaMain = Invoke-ConReintento -Accion { Invoke-RestMethod -Uri "$Api/git/ref/heads/main" -Headers $headers -Method Get }
    $mainSha = [string](Get-ValorObjeto -Objeto (Get-ValorObjeto -Objeto $referenciaMain -Propiedad "object") -Propiedad "sha")
    if ($mainSha -ne $headSha) {
        throw "El codigo guardado en este equipo no coincide con lo que esta subido en origin/main. Primero guarda y sube los cambios aprobados."
    }

    $releases = @(Get-GitHubList -Uri "$Api/releases" -Headers $headers)
    $etiquetas = @(Get-GitHubList -Uri "$Api/tags" -Headers $headers)

    $mismaVersion = @($releases | Where-Object { [string](Get-ValorObjeto -Objeto $_ -Propiedad "tag_name") -eq $Tag })
    $publicadaMisma = @($mismaVersion | Where-Object { -not [bool](Get-ValorObjeto -Objeto $_ -Propiedad "draft") })
    $borradoresMisma = @($mismaVersion | Where-Object { [bool](Get-ValorObjeto -Objeto $_ -Propiedad "draft") })
    $reanudar = $false
    $releaseExistente = $null

    if ($publicadaMisma.Count -gt 1) {
        throw "Hay mas de una publicacion con la etiqueta $Tag. Revisa GitHub antes de continuar."
    }
    if ($publicadaMisma.Count -eq 1) {
        $candidata = $publicadaMisma[0]
        $activoExistente = Get-ActivoEsperado -Release $candidata -Nombre $NombreActivo -Tamano $apkBytes -Sha $apkSha
        if ($null -eq $activoExistente) {
            throw "Ya existe una publicacion con la version $Version, pero su archivo no coincide con esta copia aprobada. No se reemplaza: hay que usar una version mayor."
        }
        if ($estadoPublicacion -ne "en_curso") {
            throw "Ya existe una publicacion con la version $Version. Para publicar un cambio hay que usar una version mayor."
        }
        $reanudar = $true
        $releaseExistente = $candidata
    } else {
        $ultimaPublicada = $null
        try {
            $ultimaPublicada = Invoke-RestMethod -Uri "$Api/releases/latest" -Headers $headers -Method Get
        } catch {
            if ((Get-HttpStatusCode $_) -ne 404) { throw }
        }
        if ($null -ne $ultimaPublicada) {
            $tagAnterior = [string](Get-ValorObjeto -Objeto $ultimaPublicada -Propiedad "tag_name")
            if ($tagAnterior -notmatch '^[vV](\d+(?:\.\d+)+)$') {
                throw "No se pudo interpretar la etiqueta de la ultima publicacion: $tagAnterior"
            }
            $versionAnterior = $Matches[1]
            if ((Compare-Versiones -A $Version -B $versionAnterior) -le 0) {
                throw "La version nueva ($Version) debe ser mayor que la ultima publicada ($versionAnterior)."
            }
        }
    }

    $refEtiqueta = $null
    try {
        $refEtiqueta = Invoke-RestMethod -Uri "$Api/git/ref/tags/$([uri]::EscapeDataString($Tag))" -Headers $headers -Method Get
    } catch {
        if ((Get-HttpStatusCode $_) -ne 404) { throw }
    }

    $ultimaActualTexto = if ($null -ne $releaseExistente) { $Tag } else { "otra version anterior" }
    if ($null -eq $releaseExistente) {
        try {
            $tmpLatest = Invoke-RestMethod -Uri "$Api/releases/latest" -Headers $headers -Method Get
            $ultimaActualTexto = [string](Get-ValorObjeto -Objeto $tmpLatest -Propiedad "tag_name")
        } catch {}
    }

    if ($Simular) {
        Write-Host "SIMULACION: no se modifica nada en GitHub ni en el proyecto."
        Write-Host "  Version a publicar: $Version (etiqueta $Tag)"
        Write-Host "  Archivo aprobado: $apkFull"
        Write-Host "  Tamano: $apkBytes bytes"
        Write-Host "  Huella SHA-256: $apkSha"
        Write-Host "  Firma: valida ($($firma.Dn))"
        Write-Host "  Codigo local coincide con origin/main: si ($($headSha.Substring(0, 7)))"
        Write-Host "  Ultima version publicada actualmente: $ultimaActualTexto"
        if ($reanudar) {
            Write-Host "  Estado: la publicacion $Tag ya existe y coincide; se reanudaria la verificacion y la limpieza."
        } else {
            Write-Host "  Estado: se crearia un borrador, se subiria $NombreActivo, se publicaria como la ultima version y luego se borrarian las publicaciones y etiquetas anteriores."
            if ($borradoresMisma.Count -gt 0) {
                Write-Host "  Se eliminarian $($borradoresMisma.Count) borrador(es) viejo(s) de $Tag antes de crear el nuevo."
            }
            if ($null -ne $refEtiqueta) {
                Write-Host "  Se eliminaria la marca de version vieja $Tag antes de crear el borrador."
            }
        }
        Write-Host "  La copia local en entregas\ se borraria solo despues de verificar todo."
        exit 0
    }

    if (-not $Confirmar) {
        throw "Falta -Confirmar. Solo se ejecuta la publicacion real cuando el usuario dio su aprobacion expresa."
    }

    $publicada = $false
    $releaseFinal = $null
    $nuevoId = [long]0

    if ($reanudar) {
        $releaseFinal = $releaseExistente
        $nuevoId = [long](Get-ValorObjeto -Objeto $releaseFinal -Propiedad "id")
        Write-Host "La publicacion $Tag ya existe y coincide. Se reanuda la verificacion y la limpieza."
    } else {
        # Marca local para poder reanudar con seguridad si la publicacion se corta a mitad.
        $ficha | Add-Member -NotePropertyName "EstadoPublicacion" -NotePropertyValue "en_curso" -Force
        $ficha | Add-Member -NotePropertyName "InicioPublicacionUtc" -NotePropertyValue ([DateTime]::UtcNow.ToString("o")) -Force
        $fichaActualizada = $ficha | ConvertTo-Json -Depth 6
        $utf8Ficha = New-Object System.Text.UTF8Encoding($false)
        [IO.File]::WriteAllText($fichaPath, $fichaActualizada, $utf8Ficha)

        foreach ($borradorViejo in $borradoresMisma) {
            $idViejo = [long](Get-ValorObjeto -Objeto $borradorViejo -Propiedad "id")
            Remove-Recurso -Uri "$Api/releases/$idViejo" -Headers $headers
        }
        if ($null -ne $refEtiqueta) {
            Remove-Recurso -Uri "$Api/git/refs/tags/$([uri]::EscapeDataString($Tag))" -Headers $headers
        }

        $borrador = $null
        try {
            $cuerpoBorrador = [ordered]@{
                tag_name         = $Tag
                target_commitish = $headSha
                name             = "Tasa BCV - Clean $Tag"
                body             = $Notas
                draft            = $true
                prerelease       = $false
            } | ConvertTo-Json -Compress

            $borrador = Invoke-RestMethod -Uri "$Api/releases" -Headers $headers -Method Post -Body ([Text.Encoding]::UTF8.GetBytes($cuerpoBorrador)) -ContentType "application/json; charset=utf-8"
            $borradorId = [long](Get-ValorObjeto -Objeto $borrador -Propiedad "id")

            Write-Host "Borrador creado. Subiendo $NombreActivo..."
            $subida = Invoke-RestMethod -Uri "https://uploads.github.com/repos/$Owner/$Repo/releases/$borradorId/assets?name=$NombreActivo" -Headers $headers -Method Post -InFile $apkFull -ContentType $TipoActivo
            $subidaNombre = [string](Get-ValorObjeto -Objeto $subida -Propiedad "name")
            $subidaTamano = [long](Get-ValorObjeto -Objeto $subida -Propiedad "size")
            $subidaEstado = [string](Get-ValorObjeto -Objeto $subida -Propiedad "state")
            $subidaDigest = [string](Get-ValorObjeto -Objeto $subida -Propiedad "digest")

            if ($subidaNombre -ne $NombreActivo -or $subidaTamano -ne $apkBytes -or
                $subidaEstado -ne "uploaded" -or [string]::IsNullOrWhiteSpace($subidaDigest) -or
                $subidaDigest.ToLowerInvariant() -ne "sha256:$apkSha") {
                throw "El archivo subido al borrador no coincide en nombre, tamano o huella con la copia aprobada."
            }

            Write-Host "Archivo subido y verificado. Publicando como la ultima version..."
            $cuerpoPublicar = @{ draft = $false; prerelease = $false; make_latest = "true" } | ConvertTo-Json -Compress
            $releaseFinal = Invoke-RestMethod -Uri "$Api/releases/$borradorId" -Headers $headers -Method Patch -Body ([Text.Encoding]::UTF8.GetBytes($cuerpoPublicar)) -ContentType "application/json; charset=utf-8"
            $publicada = $true
            $nuevoId = [long](Get-ValorObjeto -Objeto $releaseFinal -Propiedad "id")
        } catch {
            $errorOriginal = $_
            if (-not $publicada) {
                # Si la peticion de publicar llego a GitHub pero la respuesta se corto, se reconoce y se sigue.
                $quizas = $null
                try { $quizas = Invoke-RestMethod -Uri "$Api/releases/tags/$Tag" -Headers $headers -Method Get } catch {}
                if ($null -ne $quizas -and -not [bool](Get-ValorObjeto -Objeto $quizas -Propiedad "draft") -and
                    $null -ne (Get-ActivoEsperado -Release $quizas -Nombre $NombreActivo -Tamano $apkBytes -Sha $apkSha)) {
                    $releaseFinal = $quizas
                    $publicada = $true
                    $nuevoId = [long](Get-ValorObjeto -Objeto $releaseFinal -Propiedad "id")
                } else {
                    if ($null -ne $borrador) {
                        try { Invoke-RestMethod -Uri "$Api/releases/$([long](Get-ValorObjeto -Objeto $borrador -Propiedad "id"))" -Headers $headers -Method Delete | Out-Null } catch {}
                    }
                    try { Invoke-RestMethod -Uri "$Api/git/refs/tags/$([uri]::EscapeDataString($Tag))" -Headers $headers -Method Delete | Out-Null } catch {}
                    throw "No se pudo publicar la version. Se limpio el borrador y la publicacion anterior sigue intacta. Detalle: $($errorOriginal.Exception.Message)"
                }
            } else {
                throw
            }
        }
    }

    Write-Host "Verificando la publicacion publica..."
    $ultima = $null
    for ($i = 1; $i -le 15; $i++) {
        try {
            $candidataLatest = Invoke-RestMethod -Uri "$Api/releases/latest" -Headers $headers -Method Get
            if ($null -ne $candidataLatest -and
                [long](Get-ValorObjeto -Objeto $candidataLatest -Propiedad "id") -eq $nuevoId -and
                [string](Get-ValorObjeto -Objeto $candidataLatest -Propiedad "tag_name") -eq $Tag -and
                -not [bool](Get-ValorObjeto -Objeto $candidataLatest -Propiedad "draft") -and
                -not [bool](Get-ValorObjeto -Objeto $candidataLatest -Propiedad "prerelease")) {
                $ultima = $candidataLatest
                break
            }
        } catch {}
        if ($i -lt 15) { Start-Sleep -Seconds 2 }
    }
    if ($null -eq $ultima) {
        throw "La version $Tag quedo publicada pero GitHub todavia no la muestra como la ultima. No se borro nada; vuelve a ejecutar publicar.ps1 -Simular o -Confirmar para completar la verificacion y limpieza."
    }

    $activoFinal = Get-ActivoEsperado -Release $ultima -Nombre $NombreActivo -Tamano $apkBytes -Sha $apkSha
    if ($null -eq $activoFinal) {
        throw "La ultima publicacion no contiene exactamente $NombreActivo con el tamano y la huella aprobados. No se borro nada; revisa GitHub."
    }

    $commitEtiqueta = ""
    for ($i = 1; $i -le 10; $i++) {
        $etiquetasAhora = @(Get-GitHubList -Uri "$Api/tags" -Headers $headers)
        $etiquetaNueva = @($etiquetasAhora | Where-Object { [string](Get-ValorObjeto -Objeto $_ -Propiedad "name") -eq $Tag }) | Select-Object -First 1
        if ($null -ne $etiquetaNueva) {
            $commitEtiqueta = [string](Get-ValorObjeto -Objeto (Get-ValorObjeto -Objeto $etiquetaNueva -Propiedad "commit") -Propiedad "sha")
            if ($commitEtiqueta -eq $headSha) { break }
        }
        if ($i -lt 10) { Start-Sleep -Seconds 2 }
    }
    if ($commitEtiqueta -ne $headSha) {
        throw "La marca de version $Tag no apunta al codigo aprobado. No se borro nada; revisa GitHub."
    }

    $urlUltima = "https://github.com/$Owner/$Repo/releases/latest/download/$NombreActivo"
    $urlActivo = [string](Get-ValorObjeto -Objeto $activoFinal -Propiedad "browser_download_url")

    if (-not (Test-DescargaPublica -Url $urlUltima -ShaEsperado $apkSha -TamanoEsperado $apkBytes)) {
        throw "El enlace publico de descarga no coincide con la copia aprobada. La version nueva queda publicada y no se borro nada; se debe corregir con una version mayor."
    }
    if (-not [string]::IsNullOrWhiteSpace($urlActivo) -and $urlActivo -ne $urlUltima) {
        if (-not (Test-DescargaPublica -Url $urlActivo -ShaEsperado $apkSha -TamanoEsperado $apkBytes)) {
            throw "El enlace directo del archivo publicado no coincide con la copia aprobada. La version nueva queda publicada y no se borro nada; se debe corregir con una version mayor."
        }
    }

    Write-Host "Verificacion publica correcta. Limpiando publicaciones y etiquetas anteriores..."
    $releasesAhora = @(Get-GitHubList -Uri "$Api/releases" -Headers $headers)
    foreach ($releaseVieja in $releasesAhora) {
        $idViejo = [long](Get-ValorObjeto -Objeto $releaseVieja -Propiedad "id")
        if ($idViejo -ne $nuevoId) {
            Remove-Recurso -Uri "$Api/releases/$idViejo" -Headers $headers
        }
    }

    $etiquetasAhora = @(Get-GitHubList -Uri "$Api/tags" -Headers $headers)
    foreach ($etiquetaVieja in $etiquetasAhora) {
        $nombreViejo = [string](Get-ValorObjeto -Objeto $etiquetaVieja -Propiedad "name")
        if ($nombreViejo -ne $Tag) {
            Remove-Recurso -Uri "$Api/git/refs/tags/$([uri]::EscapeDataString($nombreViejo))" -Headers $headers
        }
    }

    $anterior = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $tagsLocales = @(& git -C $Raiz tag -l 2>$null)
        foreach ($tagLocal in $tagsLocales) {
            $nombreLocal = $tagLocal.Trim()
            if (-not [string]::IsNullOrWhiteSpace($nombreLocal) -and $nombreLocal -ne $Tag) {
                & git -C $Raiz tag -d $nombreLocal 2>$null | Out-Null
            }
        }
        & git -C $Raiz fetch --tags origin 2>$null | Out-Null
    } finally {
        $ErrorActionPreference = $anterior
    }

    $releasesFinales = @(Get-GitHubList -Uri "$Api/releases" -Headers $headers)
    $tagsFinales = @(Get-GitHubList -Uri "$Api/tags" -Headers $headers)
    if ($releasesFinales.Count -ne 1 -or [long](Get-ValorObjeto -Objeto $releasesFinales[0] -Propiedad "id") -ne $nuevoId) {
        throw "La limpieza no dejo exactamente una publicacion (la nueva). La version nueva sigue publicada; vuelve a ejecutar publicar.ps1 -Confirmar para completar la limpieza."
    }
    if ($tagsFinales.Count -ne 1 -or [string](Get-ValorObjeto -Objeto $tagsFinales[0] -Propiedad "name") -ne $Tag) {
        throw "La limpieza no dejo exactamente una etiqueta de version ($Tag). La version nueva sigue publicada; vuelve a ejecutar publicar.ps1 -Confirmar para completar la limpieza."
    }

    $limpiados = Clear-Entregas -Carpeta $Entregas

    Write-Host ""
    Write-Host "PUBLICACION COMPLETA"
    Write-Host "  Version publicada: $Version ($Tag)"
    Write-Host "  Codigo: $($headSha.Substring(0, 7)) (origin/main)"
    Write-Host "  Archivo: $NombreActivo ($apkBytes bytes)"
    Write-Host "  Huella SHA-256: $apkSha"
    Write-Host "  Descarga verificada: $urlUltima"
    Write-Host "  Publicaciones activas en GitHub: 1"
    Write-Host "  Etiquetas activas en GitHub: 1 ($Tag)"
    Write-Host "  Archivos temporales borrados de entregas\: $limpiados"
    if (Test-Path -LiteralPath $Entregas) {
        Write-Host "  Aviso: quedan archivos ajenos en entregas\; no se borraron."
    } else {
        Write-Host "  Carpeta entregas\ limpia y retirada."
    }
} catch {
    Write-Host ""
    Write-Host "ERROR: $($_.Exception.Message)"
    exit 1
}

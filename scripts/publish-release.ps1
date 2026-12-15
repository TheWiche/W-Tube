<#
  Compila, firma y publica una version de W-Tube en GitHub Releases.

  Uso:
    .\scripts\publish-release.ps1 -DryRun   # todo menos publicar
    .\scripts\publish-release.ps1           # publica

  Antes: sube versionCode y versionName en lite/build.gradle.kts y escribe
  docs/releases/vX.Y.Z.md (es lo que la app muestra al ofrecer la actualizacion).
#>
param([switch]$DryRun)

# Errores de cmdlets detienen el script. Los programas nativos se revisan por codigo de salida:
# con 'Stop' global, un simple aviso de Java por stderr lo tumbaria.
$PSDefaultParameterValues['*:ErrorAction'] = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$repo = 'TheWiche/W-Tube'

function Assert-LastExit([string]$what) {
    if ($LASTEXITCODE -ne 0) { throw "Fallo: $what (codigo $LASTEXITCODE)" }
}

$gradle = Get-Content 'lite/build.gradle.kts' -Raw
if ($gradle -notmatch 'wtubeVersionName.*\?: "(\d+\.\d+\.\d+)"') {
    throw 'No encuentro versionName en lite/build.gradle.kts'
}
$tag = "v$($Matches[1])"
$notes = "docs/releases/$tag.md"
if (-not (Test-Path $notes)) { throw "Falta $notes" }
if (-not (Test-Path 'keystore.properties')) {
    throw 'Falta keystore.properties: sin la clave de siempre nadie podria actualizar.'
}

if (-not $DryRun) {
    if (git status --porcelain) { throw 'Hay cambios sin commit.' }
    if ((git branch --show-current) -ne 'main') { throw 'Publica desde la rama main.' }
    git fetch --quiet origin main; Assert-LastExit 'git fetch'
    if ((git rev-parse HEAD) -ne (git rev-parse origin/main)) { throw 'main local y origin/main difieren: haz push o pull.' }
    if (git ls-remote --tags origin "refs/tags/$tag") { throw "La etiqueta $tag ya existe: sube la version." }
}

node --test lite/src/test/js/adguard.test.mjs; Assert-LastExit 'pruebas del filtro'
.\gradlew.bat testDebugUnitTest :lite:assembleRelease --console=plain; Assert-LastExit 'compilacion'

$sdk = ((Get-Content 'local.properties' | Where-Object { $_ -like 'sdk.dir=*' }) -replace '^sdk\.dir=', '') -replace '\\:', ':' -replace '\\\\', '\'
$apksigner = Get-ChildItem "$sdk\build-tools\*\apksigner.bat" | Sort-Object FullName | Select-Object -Last 1
if (-not $apksigner) { throw 'No encuentro apksigner en el SDK.' }

$out = 'build/release'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory $out | Out-Null
$files = foreach ($abi in 'arm64-v8a', 'armeabi-v7a', 'x86_64', 'universal') {
    $target = "$out/wtube-$tag-$abi-release.apk"
    Copy-Item "lite/build/outputs/apk/release/lite-$abi-release.apk" $target
    & $apksigner.FullName verify $target; Assert-LastExit "firma de $target"
    $target
}
$files | ForEach-Object { "{0}  {1:N2} MB" -f $_, ((Get-Item $_).Length / 1MB) }

if ($DryRun) {
    Write-Output "DryRun: $tag compilada y firmada. No se publico nada."
    return
}

gh release create $tag @files --repo $repo --target (git rev-parse HEAD) --title "W-Tube $tag" --notes-file $notes
Assert-LastExit 'gh release create'

param([string]$OutputDirectory = (Join-Path $PSScriptRoot 'build'), [switch]$Fixture)
$ErrorActionPreference = 'Stop'
$sdk = $env:ANDROID_SDK_ROOT
if (!$sdk) { $sdk = $env:ANDROID_HOME }
if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$platform = Join-Path $sdk 'platforms/android-36/android.jar'
$tools = Join-Path $sdk 'build-tools/36.0.0'
$build = Join-Path $PSScriptRoot 'build'
$key = Join-Path $build 'local-test-signing.p12'
$staging = Join-Path $build ([guid]::NewGuid().ToString('N'))

function Invoke-Tool([string]$tool, [string[]]$toolArgs) {
    & $tool @toolArgs
    if ($LASTEXITCODE -ne 0) { throw "$tool failed with exit code $LASTEXITCODE" }
}

New-Item -ItemType Directory -Force -Path $OutputDirectory, $build, $staging | Out-Null
$sourceRoot = $PSScriptRoot
$apkName = 'android-shared-control-0.1.0.apk'
if ($Fixture) {
    $sourceRoot = Join-Path $PSScriptRoot 'tests/fixture'
    $apkName = 'control-gesture-fixture.apk'
}
$output = Join-Path (Resolve-Path -LiteralPath $OutputDirectory) $apkName
$classes = Join-Path $staging 'classes'
$generated = Join-Path $staging 'generated'
$dex = Join-Path $staging 'dex'
New-Item -ItemType Directory -Path $classes, $generated, $dex | Out-Null
$compiled = Join-Path $staging 'resources.zip'
$unsigned = Join-Path $staging 'unsigned.apk'
$aligned = Join-Path $staging 'aligned.apk'
$signed = Join-Path $staging 'signed.apk'
$classArchive = Join-Path $staging 'classes.jar'
try {
    $link = @('link','-I',$platform,'--manifest',"$sourceRoot/AndroidManifest.xml",
        '--min-sdk-version','29','--target-sdk-version','34','--java',$generated,'-o',$unsigned)
    if (!$Fixture) {
        Invoke-Tool "$tools/aapt2.exe" @('compile','--dir',"$sourceRoot/res",'-o',$compiled)
        $link += $compiled
    }
    Invoke-Tool "$tools/aapt2.exe" $link
    $sources = @(Get-ChildItem -Recurse -File -Filter '*.java' -Path "$sourceRoot/src",$generated |
        ForEach-Object FullName)
    if (!$Fixture) { $sources += Join-Path $PSScriptRoot '../mvp-core/src/SharedInputGate.java' }
    Invoke-Tool 'javac.exe' (@('--release','8','-encoding','UTF-8','-cp',$platform,'-d',$classes) + $sources)
    Invoke-Tool 'jar.exe' @('cf',$classArchive,'-C',$classes,'.')
    Invoke-Tool "$tools/d8.bat" @('--lib',$platform,'--min-api','29','--output',$dex,$classArchive)
    Invoke-Tool 'jar.exe' @('uf',$unsigned,'-C',$dex,'classes.dex')
    Invoke-Tool "$tools/zipalign.exe" @('-f','4',$unsigned,$aligned)
    if (!(Test-Path -LiteralPath $key)) {
        Invoke-Tool 'keytool.exe' @('-genkeypair','-keystore',$key,'-storetype','PKCS12',
            '-storepass','android','-keypass','android','-alias','localtest','-keyalg','RSA',
            '-keysize','2048','-validity','3650','-dname','CN=Android Shared Control Test')
    }
    Invoke-Tool "$tools/apksigner.bat" @('sign','--ks',$key,'--ks-pass','pass:android',
        '--ks-key-alias','localtest','--v4-signing-enabled','false','--out',$signed,$aligned)
    Invoke-Tool "$tools/apksigner.bat" @('verify','--verbose',$signed)
    Copy-Item -LiteralPath $signed -Destination $output -Force
    Get-FileHash -LiteralPath $output -Algorithm SHA256 | Format-List
} finally {
    # Remove only the fresh per-build directory under this script's build directory.
    $resolved = (Resolve-Path -LiteralPath $staging).Path
    $buildPath = (Resolve-Path -LiteralPath $build).Path + [IO.Path]::DirectorySeparatorChar
    if ($resolved.StartsWith($buildPath, [StringComparison]::OrdinalIgnoreCase)) {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}

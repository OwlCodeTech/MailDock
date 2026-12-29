[CmdletBinding()]
param(
    [switch] $Release,
    [ValidateSet("arm64-v8a", "armeabi-v7a", "x86_64")]
    [string[]] $Abis = @("arm64-v8a"),
    [switch] $SkipBindgen
)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    # Some IDE shells inherit PATH but omit rustup's user-level settings.
    if (!$env:RUSTUP_HOME) { $env:RUSTUP_HOME = [Environment]::GetEnvironmentVariable('RUSTUP_HOME', 'User') }
    if (!$env:ANDROID_NDK_HOME) { $env:ANDROID_NDK_HOME = $env:NDK_HOME }
    if (!$env:ANDROID_NDK_HOME) {
        $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
            Where-Object { $_ -and (Test-Path "$_\ndk") } | Select-Object -First 1
        $env:ANDROID_NDK_HOME = (Get-ChildItem "$sdk\ndk" -Directory |
            Where-Object { $_.Name -match '^\d+(\.\d+){1,3}$' } |
            Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1).FullName
    }
    if (!(Test-Path "$env:ANDROID_NDK_HOME\source.properties")) { throw 'Set ANDROID_NDK_HOME to an installed Android NDK.' }

    $manifest = 'crates/maildock-uniffi/Cargo.toml'
    $jni = 'android/app/src/main/jniLibs'
    $targets = @()
    foreach ($abi in $Abis) { $targets += @('-t', $abi) }
    $ndkArgs = @('ndk') + $targets + @('--platform', '26', '-o', $jni, 'build', '--manifest-path', $manifest, '--lib')
    if ($Release) { $ndkArgs += '--release' }
    & cargo @ndkArgs
    if ($LASTEXITCODE) { throw 'Android Rust build failed' }
    if (!$SkipBindgen) {
        $library = "$jni/$($Abis[0])/libmaildock_uniffi.so"
        cargo run --manifest-path $manifest --bin uniffi-bindgen -- generate --library $library --language kotlin --out-dir android/app/src/main/java --no-format
        if ($LASTEXITCODE) { throw 'Kotlin binding generation failed' }
        # UniFFI 0.28 emits Throwable.message twice for errors with a message field.
        $file = 'android/app/src/main/java/uniffi/maildock_uniffi/maildock_uniffi.kt'
        $lines = Get-Content -Encoding UTF8 $file | ForEach-Object {
            if ($_ -notmatch '^\s*(override val message$|get\(\) = "message=)') {
                $_.TrimEnd().Replace('val `message`: kotlin.String', 'override val `message`: kotlin.String')
            }
        }
        [IO.File]::WriteAllText((Resolve-Path $file), (($lines -join "`n").TrimEnd() + "`n"), [Text.UTF8Encoding]::new($false))
    }
} finally {
    Pop-Location
}


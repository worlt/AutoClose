# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2026 AutoClose contributors
# See the repository LICENSE file for the complete license text.

param(
    [ValidatePattern('^[A-Za-z0-9_.-]{1,100}$')]
    [string]$GithubOwner = 'worlt',

    [ValidatePattern('^[A-Za-z0-9_.-]{1,100}$')]
    [string]$GithubRepository = 'AutoClose'
)

$ErrorActionPreference = 'Stop'
$gradle = Join-Path $PSScriptRoot 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradle)) {
    throw 'Gradle wrapper is missing. Open this folder in Android Studio first.'
}

function Read-SecretText([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

function Convert-SecureStringToText([System.Security.SecureString]$SecureValue) {
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecureValue)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

$profilePath = Join-Path $env:USERPROFILE '.autoclose-release-signing.xml'
$profile = $null
if (Test-Path -LiteralPath $profilePath -PathType Leaf) {
    try {
        $profile = Import-Clixml -LiteralPath $profilePath
        $storePath = $profile.KeyStorePath
        $keyAlias = $profile.KeyAlias
        $storePassword = Convert-SecureStringToText $profile.StorePassword
        $keyPassword = Convert-SecureStringToText $profile.KeyPassword
    }
    catch {
        throw 'The saved release-signing profile could not be read by this Windows account. Restore the profile or move it aside to enter signing details manually.'
    }
}
else {
    $storePath = Read-Host 'Release keystore file (keep it outside the project folder)'
    $keyAlias = Read-Host 'Release key alias'
    if ([string]::IsNullOrWhiteSpace($keyAlias)) { throw 'Key alias cannot be empty.' }
    $storePassword = Read-SecretText 'Keystore password'
    $keyPassword = Read-SecretText 'Key password'
}

if (-not (Test-Path -LiteralPath $storePath -PathType Leaf)) {
    throw "Release keystore file was not found: $storePath"
}
$storePath = (Resolve-Path -LiteralPath $storePath).Path
if ([string]::IsNullOrWhiteSpace($keyAlias) -or
    [string]::IsNullOrWhiteSpace($storePassword) -or
    [string]::IsNullOrWhiteSpace($keyPassword)) {
    throw 'Release signing profile is incomplete.'
}

$env:AUTOCLOSE_RELEASE_STORE_FILE = $storePath
$env:AUTOCLOSE_RELEASE_KEY_ALIAS = $keyAlias
$env:AUTOCLOSE_RELEASE_STORE_PASSWORD = $storePassword
$env:AUTOCLOSE_RELEASE_KEY_PASSWORD = $keyPassword

try {
    & $gradle --no-daemon :app:testDebugUnitTest :app:lintRelease :app:assembleRelease `
        "-PgithubOwner=$GithubOwner" "-PgithubRepository=$GithubRepository"
    if ($LASTEXITCODE -ne 0) { throw "Gradle release build failed with exit code $LASTEXITCODE." }

    $apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
    if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
        throw 'Release APK was not produced. Check Gradle output and signing configuration.'
    }
    Write-Host "Signed release APK: $apk"
}
finally {
    Remove-Item Env:AUTOCLOSE_RELEASE_STORE_FILE -ErrorAction SilentlyContinue
    Remove-Item Env:AUTOCLOSE_RELEASE_KEY_ALIAS -ErrorAction SilentlyContinue
    Remove-Item Env:AUTOCLOSE_RELEASE_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:AUTOCLOSE_RELEASE_KEY_PASSWORD -ErrorAction SilentlyContinue
    $storePassword = $null
    $keyPassword = $null
    $profile = $null
}

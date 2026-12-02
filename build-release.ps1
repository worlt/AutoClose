param(
    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[A-Za-z0-9_.-]{1,100}$')]
    [string]$GithubOwner,

    [Parameter(Mandatory = $true)]
    [ValidatePattern('^[A-Za-z0-9_.-]{1,100}$')]
    [string]$GithubRepository
)

$ErrorActionPreference = 'Stop'
$gradle = Join-Path $PSScriptRoot 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradle)) {
    throw 'Gradle wrapper is missing. Open this folder in Android Studio first.'
}

$storePath = Read-Host 'Release keystore file (keep it outside the project folder)'
if (-not (Test-Path -LiteralPath $storePath -PathType Leaf)) {
    throw 'Release keystore file was not found.'
}
$storePath = (Resolve-Path -LiteralPath $storePath).Path
$keyAlias = Read-Host 'Release key alias'
if ([string]::IsNullOrWhiteSpace($keyAlias)) { throw 'Key alias cannot be empty.' }

function Read-SecretText([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

$env:AUTOCLOSE_RELEASE_STORE_FILE = $storePath
$env:AUTOCLOSE_RELEASE_KEY_ALIAS = $keyAlias
$env:AUTOCLOSE_RELEASE_STORE_PASSWORD = Read-SecretText 'Keystore password'
$env:AUTOCLOSE_RELEASE_KEY_PASSWORD = Read-SecretText 'Key password'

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
}

# SPDX-License-Identifier: AGPL-3.0-only
# Copyright (C) 2026 AutoClose contributors
# See the repository LICENSE file for the complete license text.

$ErrorActionPreference = 'Stop'
$gradle = Join-Path $PSScriptRoot 'gradlew.bat'
if (-not (Test-Path -LiteralPath $gradle)) { throw 'Gradle wrapper is missing. Open this folder in Android Studio first, or restore gradlew.bat and gradle-wrapper.jar.' }
& $gradle --no-daemon testDebugUnitTest assembleDebug
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "APK: $PSScriptRoot\app\build\outputs\apk\debug\app-debug.apk"

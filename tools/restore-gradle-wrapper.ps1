$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$wrapperDir = Join-Path $projectRoot 'gradle/wrapper'
$targetJar = Join-Path $wrapperDir 'gradle-wrapper.jar'
function Read-Sha256([string]$path) {
    $stream = [IO.File]::OpenRead($path)
    $digest = [Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($digest.ComputeHash($stream))).Replace('-', '') }
    finally { $stream.Dispose(); $digest.Dispose() }
}
$properties = Get-Content -Raw -LiteralPath (Join-Path $wrapperDir 'gradle-wrapper.properties')
if ($properties -notmatch 'gradle-([0-9]+\.[0-9]+(?:\.[0-9]+)?)-bin\.zip') {
    throw 'Cannot determine the pinned Gradle version.'
}
$version = $Matches[1]
$tag = if ($version.Split('.').Count -eq 2) { "v$version.0" } else { "v$version" }
$checksumUrl = "https://services.gradle.org/distributions/gradle-$version-wrapper.jar.sha256"
$expected = ([string](Invoke-RestMethod -Uri $checksumUrl)).Trim()
if ($expected -notmatch '^[0-9a-fA-F]{64}$') { throw 'Invalid upstream checksum.' }
if ((Test-Path -LiteralPath $targetJar) -and (Read-Sha256 $targetJar) -eq $expected) {
    Write-Output "Gradle $version Wrapper already verified."
    exit 0
}
$download = Join-Path $wrapperDir ([Guid]::NewGuid().ToString() + '.download')
try {
    Invoke-WebRequest -UseBasicParsing -Uri "https://raw.githubusercontent.com/gradle/gradle/$tag/gradle/wrapper/gradle-wrapper.jar" -OutFile $download
    if ((Read-Sha256 $download) -ne $expected) { throw 'Wrapper checksum mismatch.' }
    if (Test-Path -LiteralPath $targetJar) { [IO.File]::Replace($download, $targetJar, $null) }
    else { [IO.File]::Move($download, $targetJar) }
    Write-Output "Gradle $version Wrapper restored and verified."
} finally {
    if (Test-Path -LiteralPath $download) { Remove-Item -LiteralPath $download }
}

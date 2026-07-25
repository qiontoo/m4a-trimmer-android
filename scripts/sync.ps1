param(
    [Parameter(Mandatory = $true)]
    [string]$Message
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$buildRoot = $root
$mappedDrive = $null
$locationPushed = $false

if ($root -match '[^\x00-\x7F]') {
    $usedDrives = (Get-PSDrive -PSProvider FileSystem).Name
    $driveLetter = @('Z', 'Y', 'X', 'W', 'V') | Where-Object { $_ -notin $usedDrives } | Select-Object -First 1
    if (-not $driveLetter) { throw "No free drive letter is available for the ASCII build path." }
    $mappedDrive = "${driveLetter}:"
    & subst.exe $mappedDrive $root
    if ($LASTEXITCODE -ne 0) { throw "Failed to create the ASCII build path." }
    $buildRoot = "$mappedDrive\"
}

try {
    Push-Location $buildRoot
    $locationPushed = $true
    & .\gradlew.bat testDebugUnitTest lintDebug assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Android verification failed." }
    Pop-Location
    $locationPushed = $false

    Push-Location $root
    $locationPushed = $true
    git add --all
    if (-not (git status --porcelain)) {
        Write-Host "No changes to synchronize."
        exit 0
    }
    git commit -m $Message
    if ($LASTEXITCODE -ne 0) { throw "Git commit failed." }
    git push origin main
    if ($LASTEXITCODE -ne 0) { throw "Git push failed." }
} finally {
    if ($locationPushed) { Pop-Location }
    if ($mappedDrive) { & subst.exe $mappedDrive /D | Out-Null }
}

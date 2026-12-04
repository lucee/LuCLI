param(
    [string]$Version = "",
    [string]$InstallDir = "",
    [string]$DownloadBase = ""
)

$ErrorActionPreference = "Stop"

# Binaries are served from lucli.lucee.org. Release assets are published on
# GitHub Releases and redirected from there; snapshots come from R2.

if (-not $Version -or $Version.Trim() -eq "") {
    if ($env:LUCLI_VERSION -and $env:LUCLI_VERSION.Trim() -ne "") {
        $Version = $env:LUCLI_VERSION.Trim()
    } else {
        $Version = "latest"
    }
}

if (-not $InstallDir -or $InstallDir.Trim() -eq "") {
    if ($env:LUCLI_INSTALL_DIR -and $env:LUCLI_INSTALL_DIR.Trim() -ne "") {
        $InstallDir = $env:LUCLI_INSTALL_DIR.Trim()
    }
}

if (-not $DownloadBase -or $DownloadBase.Trim() -eq "") {
    if ($env:LUCLI_DOWNLOAD_BASE -and $env:LUCLI_DOWNLOAD_BASE.Trim() -ne "") {
        $DownloadBase = $env:LUCLI_DOWNLOAD_BASE.Trim()
    } else {
        $DownloadBase = "https://lucli.lucee.org"
    }
}
$DownloadBase = $DownloadBase.TrimEnd("/")

function Write-Info {
    param([string]$Message)
    Write-Host $Message
}

function Resolve-ReleaseVersion {
    param([string]$RequestedVersion)

    if ($RequestedVersion -and $RequestedVersion -ne "latest" -and $RequestedVersion -ne "snapshot") {
        if ($RequestedVersion.StartsWith("v")) { return $RequestedVersion.Substring(1) }
        return $RequestedVersion
    }

    $response = Invoke-RestMethod -Uri "$DownloadBase/releases/latest"
    if (-not $response.version) {
        throw "Could not resolve the latest release version from $DownloadBase/releases/latest."
    }
    return [string]$response.version
}

function Resolve-InstallDir {
    param([string]$RequestedDir)

    if ($RequestedDir) {
        return $RequestedDir
    }

    $defaultDir = Join-Path $env:USERPROFILE ".local\bin"
    if (-not (Test-Path $defaultDir)) {
        New-Item -ItemType Directory -Path $defaultDir -Force | Out-Null
    }
    return $defaultDir
}

function Add-ToUserPathIfMissing {
    param([string]$Dir)

    $userPath = [Environment]::GetEnvironmentVariable("Path", "User")
    $segments = @()
    if ($userPath) {
        $segments = $userPath.Split(";") | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" }
    }

    $alreadyPresent = $segments | Where-Object { $_.TrimEnd('\') -ieq $Dir.TrimEnd('\') }
    if ($alreadyPresent) {
        return
    }

    $newPath = if ($userPath -and $userPath.Trim() -ne "") { "$userPath;$Dir" } else { $Dir }
    [Environment]::SetEnvironmentVariable("Path", $newPath, "User")
    Write-Info "Added $Dir to your user PATH. Restart your terminal to pick it up."
}

if ($Version -eq "snapshot") {
    $asset = "lucli-snapshot.exe"
    $downloadUrl = "$DownloadBase/snapshots/latest/$asset"
    $label = "snapshot"
} else {
    $versionOnly = Resolve-ReleaseVersion -RequestedVersion $Version
    $asset = "lucli-$versionOnly.exe"
    $downloadUrl = "$DownloadBase/releases/$versionOnly/$asset"
    $label = $versionOnly
}
$targetFileName = "lucli.exe"
$tempExtension = ".exe"

$targetDir = Resolve-InstallDir -RequestedDir $InstallDir
if (-not (Test-Path $targetDir)) {
    New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
}

$targetPath = Join-Path $targetDir $targetFileName
$tempPath = Join-Path ([System.IO.Path]::GetTempPath()) ("lucli-install-" + [guid]::NewGuid() + $tempExtension)

Write-Info "Downloading $asset from $label..."
try {
    Invoke-WebRequest -Uri $downloadUrl -OutFile $tempPath -ErrorAction Stop
} catch {
    $statusCode = $null
    if ($_.Exception.Response -ne $null) {
        $statusCode = [int]$_.Exception.Response.StatusCode
    }
    if ($statusCode -ne 404 -or $Version -eq "snapshot") {
        throw
    }
    Write-Info "Windows .exe asset not found for $label, trying legacy .bat launcher..."
    $asset = "lucli-$versionOnly.bat"
    $downloadUrl = "$DownloadBase/releases/$versionOnly/$asset"
    $targetFileName = "lucli.bat"
    $tempExtension = ".bat"
    $targetPath = Join-Path $targetDir $targetFileName
    $tempPath = Join-Path ([System.IO.Path]::GetTempPath()) ("lucli-install-" + [guid]::NewGuid() + $tempExtension)
    Write-Info "Downloading $asset from $label..."
    Invoke-WebRequest -Uri $downloadUrl -OutFile $tempPath -ErrorAction Stop
}

Move-Item -Path $tempPath -Destination $targetPath -Force
Write-Info "Installed LuCLI launcher to $targetPath"

Add-ToUserPathIfMissing -Dir $targetDir

Write-Info "Run 'lucli --version' in a new terminal to verify."

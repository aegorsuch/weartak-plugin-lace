# Build the exact canonical SDK revision; APK signing remains the plugin's responsibility.
param()
$ErrorActionPreference = "Stop"
if ($args.Count -ne 0) { throw "SDK revision is pinned in scripts/sdk-source.properties; no ref argument is accepted." }
$root = Split-Path $PSScriptRoot -Parent
$pin = ConvertFrom-StringData (Get-Content (Join-Path $PSScriptRoot "sdk-source.properties") -Raw)
if ($pin.revision -cnotmatch '^[0-9a-f]{40}$' -or $pin.tree -cnotmatch '^[0-9a-f]{40}$') {
    throw "Invalid SDK revision or tree pin."
}
$tmp = Join-Path ([IO.Path]::GetTempPath()) ("weartak-sdk-" + [guid]::NewGuid())
$repo = "https://git.tak.gov/weartak-plugins/weartak-plugin-sdk.git"
try {
    git init --quiet $tmp
    if ($LASTEXITCODE -ne 0) { throw "SDK repository initialization failed." }
    git -C $tmp remote add origin $repo
    if ($LASTEXITCODE -ne 0) { throw "SDK remote setup failed." }
    if ($env:SDK_READ_TOKEN) {
        $user = "oauth2"
        $token = $env:SDK_READ_TOKEN
    } elseif ($env:CI_JOB_TOKEN) {
        $user = "gitlab-ci-token"
        $token = $env:CI_JOB_TOKEN
    } else {
        $token = $null
    }
    if ($token) {
        $authorization = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("${user}:$token"))
        $env:GIT_CONFIG_COUNT = "1"
        $env:GIT_CONFIG_KEY_0 = "http.$repo.extraheader"
        $env:GIT_CONFIG_VALUE_0 = "Authorization: Basic $authorization"
    }
    try {
        git -C $tmp fetch --quiet --depth 1 origin $pin.revision
        if ($LASTEXITCODE -ne 0) { throw "SDK fetch failed; check TAK.gov access." }
    } finally {
        if ($token) {
            Remove-Item Env:GIT_CONFIG_COUNT, Env:GIT_CONFIG_KEY_0, Env:GIT_CONFIG_VALUE_0
        }
    }
    git -C $tmp checkout --quiet --detach FETCH_HEAD
    if ($LASTEXITCODE -ne 0) { throw "SDK checkout failed." }
    $revision = git -C $tmp rev-parse HEAD
    if ($LASTEXITCODE -ne 0) { throw "Cannot inspect SDK commit." }
    $tree = git -C $tmp rev-parse 'HEAD^{tree}'
    if ($LASTEXITCODE -ne 0 -or $revision -cne $pin.revision -or $tree -cne $pin.tree) {
        throw "SDK source revision or tree does not match pin."
    }
    Write-Output "Building SDK commit $revision tree $tree"
    Push-Location $tmp
    try {
        & .\gradlew.bat --no-daemon --console=plain testDebugUnitTest testReleaseUnitTest assembleDebug assembleRelease
        if ($LASTEXITCODE -ne 0) { throw "Canonical SDK build or tests failed." }
    } finally { Pop-Location }
    foreach ($variant in @("debug", "release")) {
        $source = Join-Path $tmp "build\outputs\aar\weartak-plugin-sdk-$variant.aar"
        if (!(Test-Path -LiteralPath $source) -or (Get-Item -LiteralPath $source).Length -eq 0) {
            throw "SDK $variant AAR missing or empty."
        }
    }
    $dest = Join-Path $root "app\libs"
    New-Item -ItemType Directory -Force $dest | Out-Null
    foreach ($variant in @("debug", "release")) {
        $name = "weartak-plugin-sdk-$variant.aar"
        $source = Join-Path $tmp "build\outputs\aar\$name"
        $expected = (Get-FileHash $source -Algorithm SHA256).Hash
        Copy-Item $source (Join-Path $dest $name) -Force
        $hash = (Get-FileHash (Join-Path $dest $name) -Algorithm SHA256).Hash
        if ($hash -cne $expected) { throw "SDK $variant AAR copy verification failed." }
        Write-Output "$name SHA-256 $hash"
    }
} finally {
    if (Test-Path -LiteralPath $tmp) {
        $extended = "\\?\$tmp"
        $objects = "$extended\.git\objects"
        if ([IO.Directory]::Exists($objects)) {
            foreach ($file in [IO.Directory]::EnumerateFiles($objects, "*", [IO.SearchOption]::AllDirectories)) {
                $attributes = [IO.File]::GetAttributes($file)
                if (($attributes -band [IO.FileAttributes]::ReadOnly) -ne 0) {
                    [IO.File]::SetAttributes($file, ($attributes -band (-bnot [int][IO.FileAttributes]::ReadOnly)))
                }
            }
        }
        [IO.Directory]::Delete($extended, $true)
    }
}

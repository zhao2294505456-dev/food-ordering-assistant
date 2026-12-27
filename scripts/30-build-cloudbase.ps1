param([string]$Maven = 'mvn', [string]$Pnpm = 'pnpm', [string]$MavenRepository = '', [switch]$SkipInstall)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
function Run-Checked([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool 构建失败，已停止生成上传包。" }
}
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$output = Join-Path $root ".runtime/cloudbase-$stamp"
New-Item -ItemType Directory -Path $output -ErrorAction Stop | Out-Null
$previousHusky = $env:HUSKY
$previousAdminBase = $env:CAMPUS_ADMIN_BASE
$previousApi = $env:VITE_API_BASE_URL
try {
    $env:HUSKY = '0'
    $env:VITE_API_BASE_URL = '/api'
    Push-Location (Join-Path $root '用户端')
    try {
        if (-not $SkipInstall) { Run-Checked $Pnpm @('install', '--frozen-lockfile') }
        Run-Checked $Pnpm @('build:h5')
    } finally { Pop-Location }
    $env:CAMPUS_ADMIN_BASE = '/console/'
    Push-Location (Join-Path $root '管理端')
    try {
        if (-not $SkipInstall) { Run-Checked $Pnpm @('install', '--frozen-lockfile') }
        Run-Checked $Pnpm @('build')
    } finally { Pop-Location }
    Push-Location (Join-Path $root '后端')
    try {
        $mavenArgs = @('-DskipTests', 'package')
        if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$MavenRepository" }
        Run-Checked $Maven $mavenArgs
    } finally { Pop-Location }
    Copy-Item -LiteralPath (Join-Path $root '后端/target/template.jar') -Destination (Join-Path $output 'app.jar')
    Copy-Item -LiteralPath (Join-Path $root '用户端/dist/build/h5') -Destination (Join-Path $output 'user') -Recurse
    Copy-Item -LiteralPath (Join-Path $root '管理端/dist') -Destination (Join-Path $output 'console') -Recurse
    foreach ($file in @('Dockerfile', '.dockerignore', 'nginx.conf', 'entrypoint.sh')) {
        Copy-Item -LiteralPath (Join-Path $root "deploy/cloudbase/$file") -Destination (Join-Path $output $file)
    }
    # Linux 启动脚本始终使用 LF，无论 Windows Git 的换行符配置如何。
    $entry = Join-Path $output 'entrypoint.sh'
    [IO.File]::WriteAllText($entry, ([IO.File]::ReadAllText($entry) -replace "`r`n", "`n"), [Text.UTF8Encoding]::new($false))
    $zip = "$output.zip"
    Compress-Archive -Path (Join-Path $output '*') -DestinationPath $zip
    Write-Host "上传文件夹：$output"
    Write-Host "上传压缩包：$zip"
    Write-Host '只包含Jar、静态前端和容器配置；没有导出本机数据库、密码、JWT密钥、上传图片或测试记录。'
} finally {
    $env:HUSKY = $previousHusky
    $env:CAMPUS_ADMIN_BASE = $previousAdminBase
    $env:VITE_API_BASE_URL = $previousApi
}

param([string]$Maven = 'mvn')
$ErrorActionPreference = 'Stop'
if ($env:CAMPUS_POSTGRES_TEST_URL -notmatch '^jdbc:postgresql://127\.0\.0\.1:[0-9]+/campus_pg_test_[A-Za-z0-9_]+$') {
    throw '只能对本机 campus_pg_test_ 前缀的独立测试库运行，不能连接云端业务库。'
}
if ([string]::IsNullOrWhiteSpace($env:CAMPUS_POSTGRES_TEST_USER)) { throw '请设置 CAMPUS_POSTGRES_TEST_USER。' }
$previous = $env:CAMPUS_POSTGRES_TEST
try {
    $env:CAMPUS_POSTGRES_TEST = '1'
    Push-Location (Join-Path (Split-Path $PSScriptRoot -Parent) '后端')
    try {
        & $Maven '-Dtest=PostgresIntegrationTest' test
        if ($LASTEXITCODE -ne 0) { throw 'PostgreSQL 回归失败。' }
    } finally { Pop-Location }
} finally { $env:CAMPUS_POSTGRES_TEST = $previous }

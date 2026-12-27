. "$PSScriptRoot/common.ps1"
Load-CampusConfig
Invoke-CampusSql "CREATE DATABASE IF NOT EXISTS ``$CampusDbName`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;" -WithoutDatabase
$count = @(Invoke-CampusSql 'SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE();')
if ([int]$count[-1] -ne 0) { throw '目标数据库不是空库。脚本已停止，不覆盖已有表；已有库请按增量迁移方式维护。' }
$schema = Get-Content -LiteralPath (Join-Path $CampusRoot '数据库/School.sql') -Raw -Encoding UTF8
$group = Get-Content -LiteralPath (Join-Path $CampusRoot '后端/src/main/resources/db/group-order.sql') -Raw -Encoding UTF8
$identityPath = Join-Path $CampusRoot '后端/src/main/resources/db/identity-demo.sql'
$identity = if (Test-Path -LiteralPath $identityPath) { "`n" + (Get-Content -LiteralPath $identityPath -Raw -Encoding UTF8) } else { '' }
$migrationsDir = Join-Path $CampusRoot '后端/src/main/resources/db/migrations'
$migrations = ''
if (Test-Path -LiteralPath $migrationsDir) {
    $migrationFiles = Get-ChildItem -LiteralPath $migrationsDir -Filter '*.sql' -File | Sort-Object Name
    foreach ($file in $migrationFiles) {
        $migrations += "`n" + (Get-Content -LiteralPath $file.FullName -Raw -Encoding UTF8)
    }
}
Invoke-CampusSql ($schema + "`n" + $group + $identity + $migrations)
Write-Host '基础表与拼单表已初始化；未导入任何用户、收款码或历史账单。下一步创建首个管理员，并启动后端。'

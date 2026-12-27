$ErrorActionPreference = 'Stop'
$CampusRoot = Split-Path $PSScriptRoot -Parent
function Require-Tool([string]$Name) {
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) { throw "缺少 $Name，请安装并加入 PATH 后重开终端。" }
}
function Load-CampusConfig {
    $config = Join-Path $CampusRoot '配置/local.ps1'
    if (-not (Test-Path -LiteralPath $config)) { throw '请先复制 配置/local.example.ps1 为 配置/local.ps1 并填写本机数据库配置。' }
    . $config
    if ($CampusDbName -notmatch '^[A-Za-z][A-Za-z0-9_]{0,63}$') { throw '数据库名只能以字母开头，包含字母、数字、下划线。' }
    if ($CampusDbPassword -eq 'CHANGE_ME') { throw '请先填写自己的数据库密码；本地确实为空时可填空字符串。' }
    $script:CampusDbHost = $CampusDbHost
    $script:CampusDbPort = $CampusDbPort
    $script:CampusDbName = $CampusDbName
    $script:CampusDbUser = $CampusDbUser
    $script:CampusDbPassword = $CampusDbPassword
    $script:CampusBackendPort = $CampusBackendPort
    $script:DeepSeekApiKey = if (Get-Variable -Name DeepSeekApiKey -Scope Local -ErrorAction SilentlyContinue) { $DeepSeekApiKey } else { '' }
    $script:DeepSeekModel = if (Get-Variable -Name DeepSeekModel -Scope Local -ErrorAction SilentlyContinue) { $DeepSeekModel } else { '' }
    $script:CampusMapServiceKey = if (Get-Variable -Name CampusMapServiceKey -Scope Local -ErrorAction SilentlyContinue) { $CampusMapServiceKey } else { '' }
    $script:CampusMapWebKey = if (Get-Variable -Name CampusMapWebKey -Scope Local -ErrorAction SilentlyContinue) { $CampusMapWebKey } else { '' }
    $script:CampusDoubaoKey = if (Get-Variable -Name CampusDoubaoKey -Scope Local -ErrorAction SilentlyContinue) { $CampusDoubaoKey } else { '' }
    $script:CampusDoubaoModel = if (Get-Variable -Name CampusDoubaoModel -Scope Local -ErrorAction SilentlyContinue) { $CampusDoubaoModel } else { '' }
    $script:CampusSmsProvider = if (Get-Variable -Name CampusSmsProvider -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsProvider } else { '' }
    $script:CampusSmsDemoEnabled = if (Get-Variable -Name CampusSmsDemoEnabled -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsDemoEnabled } else { '' }
    $script:CampusSmsAccessKeyId = if (Get-Variable -Name CampusSmsAccessKeyId -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsAccessKeyId } else { '' }
    $script:CampusSmsAccessKeySecret = if (Get-Variable -Name CampusSmsAccessKeySecret -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsAccessKeySecret } else { '' }
    $script:CampusSmsSignName = if (Get-Variable -Name CampusSmsSignName -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsSignName } else { '' }
    $script:CampusSmsLoginTemplate = if (Get-Variable -Name CampusSmsLoginTemplate -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsLoginTemplate } else { '' }
    $script:CampusSmsBindTemplate = if (Get-Variable -Name CampusSmsBindTemplate -Scope Local -ErrorAction SilentlyContinue) { $CampusSmsBindTemplate } else { '' }
}
function Invoke-CampusSql([string]$Sql, [switch]$WithoutDatabase) {
    Require-Tool 'mysql'
    $arguments = @('--host', $CampusDbHost, '--port', "$CampusDbPort", '--user', $CampusDbUser, '--default-character-set=utf8mb4', '--batch', '--skip-column-names')
    if (-not $WithoutDatabase) { $arguments += @('--database', $CampusDbName) }
    $previousPassword = $env:MYSQL_PWD
    $previousEncoding = $OutputEncoding
    try {
        $env:MYSQL_PWD = $CampusDbPassword
        $OutputEncoding = New-Object System.Text.UTF8Encoding $false
        $Sql | & mysql @arguments
        if ($LASTEXITCODE -ne 0) { throw 'MySQL操作失败，请核对服务、账号、密码、端口和数据库权限。' }
    } finally {
        $env:MYSQL_PWD = $previousPassword
        $OutputEncoding = $previousEncoding
    }
}
function Set-CampusBackendEnvironment {
    $env:SPRING_DATASOURCE_URL = "jdbc:mysql://${CampusDbHost}:${CampusDbPort}/${CampusDbName}?useUnicode=true&useSSL=false&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true"
    $env:SPRING_DATASOURCE_USERNAME = $CampusDbUser
    $env:SPRING_DATASOURCE_PASSWORD = $CampusDbPassword
    $env:SERVER_PORT = "$CampusBackendPort"
    if (-not [string]::IsNullOrWhiteSpace($DeepSeekApiKey) -and $DeepSeekApiKey -ne 'CHANGE_ME') {
        $env:DEEPSEEK_API_KEY = $DeepSeekApiKey.Trim()
    }
    if (-not [string]::IsNullOrWhiteSpace($DeepSeekModel)) {
        $env:DEEPSEEK_MODEL = $DeepSeekModel.Trim()
    }
    if (-not [string]::IsNullOrWhiteSpace($CampusMapServiceKey)) { $env:CAMPUS_MAP_AMAP_SERVICE_KEY = $CampusMapServiceKey.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($CampusMapWebKey)) { $env:CAMPUS_MAP_AMAP_WEB_KEY = $CampusMapWebKey.Trim() }
    $env:DOUBAO_API_KEY = $script:CampusDoubaoKey
    if (-not [string]::IsNullOrWhiteSpace($script:CampusDoubaoModel)) { $env:DOUBAO_MODEL = $script:CampusDoubaoModel.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsProvider)) { $env:CAMPUS_SMS_PROVIDER = $script:CampusSmsProvider.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsDemoEnabled)) { $env:CAMPUS_SMS_DEMO_ENABLED = $script:CampusSmsDemoEnabled.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsAccessKeyId)) { $env:CAMPUS_SMS_ACCESS_KEY_ID = $script:CampusSmsAccessKeyId.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsAccessKeySecret)) { $env:CAMPUS_SMS_ACCESS_KEY_SECRET = $script:CampusSmsAccessKeySecret.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsSignName)) { $env:CAMPUS_SMS_SIGN_NAME = $script:CampusSmsSignName.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsLoginTemplate)) { $env:CAMPUS_SMS_LOGIN_TEMPLATE = $script:CampusSmsLoginTemplate.Trim() }
    if (-not [string]::IsNullOrWhiteSpace($script:CampusSmsBindTemplate)) { $env:CAMPUS_SMS_BIND_TEMPLATE = $script:CampusSmsBindTemplate.Trim() }
}

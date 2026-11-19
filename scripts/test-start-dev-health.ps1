# Extract the actual startup code and use mocks instead of project services.
param([switch]$FailureChild, [switch]$NoopGuard, [switch]$CredentialIsolationChild)
$ErrorActionPreference = "Stop"
$scriptPath = Join-Path $PSScriptRoot "..\start-dev.ps1"
$tokens = $null
$parseErrors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile(
    $scriptPath, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count) { throw "start-dev syntax error" }
if ($CredentialIsolationChild) {
    $javaBlock = [regex]::Match($ast.Extent.Text,
        '(?m)^# 4\.[^\r\n]*\r?\n(?<code>[\s\S]+?)^# 5\.')
    if (-not $javaBlock.Success) { throw 'Java launch block not found' }
    $launchJava = [scriptblock]::Create($javaBlock.Groups['code'].Value)
    $bootstrapBlock = $ast.Find({param($node)
        $node -is [System.Management.Automation.Language.TryStatementAst] -and
        $node.Body.Extent.Text.Contains('-m checkpoints.bootstrap')
    }, $true)
    if ($null -eq $bootstrapBlock) { throw 'bootstrap launch block not found' }
    $runBootstrap = [scriptblock]::Create($bootstrapBlock.Extent.Text)
    $isolationFunction = $ast.Find({param($node)
        $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and
        $node.Name -eq 'Invoke-WithoutModelCredentials'
    }, $true)
    if ($null -ne $isolationFunction) { . ([scriptblock]::Create($isolationFunction.Extent.Text)) }

    $env:DEEPSEEK_API_KEY = 'fixture-official-model-key'
    $env:MODEL_GATEWAY_API_KEY = 'fixture-custom-gateway-key'
    $env:AGENT_RUNTIME_MIGRATION_DATABASE_URL = 'fixture-migration-dsn'
    $env:SERVICE_AUTH_KEY_ACTIVE = 'fixture-service-auth-key'
    $env:AGENT_RUNTIME_URL = 'http://127.0.0.1:38081'
    $env:SERVER_PORT = '38080'
    $RuntimePython = 'Invoke-BootstrapFixture'
    $LogDir = $PSScriptRoot
    $ServerDir = $PSScriptRoot
    $script:bootstrapExit = 0
    $script:bootstrapLaunches = 0
    $script:failJavaLaunch = $false
    $script:javaLaunches = 0

    function Resolve-JavaHome {}
    function Stop-PortProcess {}
    function Write-Host {}
    function Pop-Location {}

    function Assert-NoModelCredentials([string]$ProcessLabel) {
        if ((Test-Path -LiteralPath Env:DEEPSEEK_API_KEY) -or (Test-Path -LiteralPath Env:MODEL_GATEWAY_API_KEY)) {
            throw "$ProcessLabel inherited model credentials"
        }
    }

    function Invoke-BootstrapFixture {
        if (($args -join ' ') -cne '-m checkpoints.bootstrap') { throw 'unexpected bootstrap process' }
        $script:bootstrapLaunches++
        Assert-NoModelCredentials 'bootstrap'
        if ($env:AGENT_RUNTIME_MIGRATION_DATABASE_URL -cne 'fixture-migration-dsn') {
            throw 'bootstrap lost its migration DSN'
        }
        $global:LASTEXITCODE = $script:bootstrapExit
    }

    function Start-Process {
        param($FilePath,$ArgumentList,$WorkingDirectory,$RedirectStandardOutput,$RedirectStandardError,$WindowStyle)
        if ($FilePath -ne 'cmd.exe' -or $ArgumentList -notcontains 'mvnw.cmd spring-boot:run') {
            throw 'unexpected process in Java launch'
        }
        $script:javaLaunches++
        Assert-NoModelCredentials 'Java launch'
        if ($env:SERVICE_AUTH_KEY_ACTIVE -cne 'fixture-service-auth-key' -or
            $env:AGENT_RUNTIME_URL -cne 'http://127.0.0.1:38081') {
            throw 'Java launch lost Runtime service configuration'
        }
        if ($script:failJavaLaunch) { throw 'fixture Java launch error' }
    }

    function Assert-ModelCredentialsRestored {
        if ($env:DEEPSEEK_API_KEY -cne 'fixture-official-model-key' -or
            $env:MODEL_GATEWAY_API_KEY -cne 'fixture-custom-gateway-key') {
            throw 'launcher did not restore model credentials in the parent environment'
        }
    }

    $composeCommand = $ast.Find({param($node)
        $node -is [System.Management.Automation.Language.CommandAst] -and
        $node.GetCommandName() -eq 'docker'
    }, $true)
    if ($null -eq $composeCommand) { throw 'Docker launch command not found' }
    # Select the top-level launcher statement, not the inner docker command.
    $composeLaunch = $ast.EndBlock.Statements | Where-Object {
        $_.Extent.StartOffset -le $composeCommand.Extent.StartOffset -and
        $_.Extent.EndOffset -ge $composeCommand.Extent.EndOffset
    } | Select-Object -First 1
    $ComposeDir = $PSScriptRoot
    $script:composeStarted = $false
    function docker {
        if ($args[0] -ne 'compose') { throw 'unexpected infrastructure command' }
        Assert-NoModelCredentials 'Docker Compose'
        $script:composeStarted = $true
        $global:LASTEXITCODE = 0
    }
    . ([scriptblock]::Create($composeLaunch.Extent.Text))
    if (-not $script:composeStarted) { throw 'Docker Compose was not invoked' }
    Assert-ModelCredentialsRestored
    Write-Output 'PASS: Docker Compose excludes both model credentials'

    . $runBootstrap
    Assert-ModelCredentialsRestored
    $script:bootstrapExit = 18
    try {
        . $runBootstrap
        throw 'nonzero bootstrap exit did not abort startup'
    } catch {
        if (-not $_.Exception.Message.StartsWith('Checkpoint ')) { throw }
    }
    Assert-ModelCredentialsRestored
    if ($script:bootstrapLaunches -ne 2) { throw 'expected two simulated bootstrap launches' }

    foreach ($variable in @('$modelGatewayKeys', '$runtimeKeys')) {
        $assignment = $ast.Find({param($node)
            $node -is [System.Management.Automation.Language.AssignmentStatementAst] -and
            $node.Left.Extent.Text -eq $variable
        }, $true)
        . ([scriptblock]::Create($assignment.Extent.Text))
    }
    if ($runtimeKeys -notcontains 'DEEPSEEK_API_KEY' -or $runtimeKeys -notcontains 'MODEL_GATEWAY_API_KEY') {
        throw 'Runtime allowlist lost model credentials'
    }
    Write-Output 'PASS: bootstrap keeps the migration DSN, excludes model keys, and restores them for Runtime'

    . $launchJava
    Assert-ModelCredentialsRestored
    $script:failJavaLaunch = $true
    try {
        . $launchJava
        throw 'Java launch failure did not propagate'
    } catch {
        if ($_.Exception.Message -cne 'fixture Java launch error') { throw }
    }
    Assert-ModelCredentialsRestored
    if ($script:javaLaunches -ne 2) { throw 'expected two simulated Java launches' }
    Write-Output 'PASS: Java excludes both model keys, retains service configuration, and restores parent credentials'
    exit 0
}
foreach ($name in @("Test-ServiceHealth", "Assert-ServicesReady")) {
    $node = $ast.Find({param($n)
        $n -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $n.Name -eq $name
    }, $true)
    . ([scriptblock]::Create($node.Extent.Text))
}
if ($NoopGuard) {
    # Mutation mode: the complete parent test must fail if the guard does nothing.
    function Assert-ServicesReady([bool]$RuntimeReady, [bool]$JavaReady) { }
}
if ($FailureChild) {
    Assert-ServicesReady $false $true
    exit 0
}
function Invoke-WebRequest { return $script:probeResponse }
$script:probeResponse = @{StatusCode=200;Content='{"status":"ok"}'}
if (-not (Test-ServiceHealth 'unused' 'ok')) { throw 'healthy rejected' }
$script:probeResponse = @{StatusCode=200;Content=[Text.Encoding]::UTF8.GetBytes('{"status":"UP"}')}
if (-not (Test-ServiceHealth 'unused' 'UP')) { throw 'binary JSON rejected' }
$script:probeResponse = @{StatusCode=200;Content='{"status":"unavailable"}'}
if (Test-ServiceHealth 'unused' 'ok') { throw 'unavailable accepted' }
$script:probeResponse = @{StatusCode=503;Content='{"status":"ok"}'}
if (Test-ServiceHealth 'unused' 'ok') { throw '503 accepted' }
$script:probeResponse = @{StatusCode=200;Content='invalid-json'}
if (Test-ServiceHealth 'unused' 'ok') { throw 'invalid JSON accepted' }
function Invoke-WebRequest { throw 'simulated timeout' }
if (Test-ServiceHealth 'unused' 'ok') { throw 'timeout accepted' }
Assert-ServicesReady $true $true
$pwsh = (Get-Process -Id $PID).Path
$childArguments = @('-NoProfile', '-File', $PSCommandPath, '-FailureChild')
if ($NoopGuard) { $childArguments += '-NoopGuard' }
& $pwsh @childArguments *> $null
if ($LASTEXITCODE -eq 0) { throw 'failure must exit nonzero' }
Write-Output 'PASS: healthy, unavailable, 503, malformed JSON, timeout, nonzero exit'
& $pwsh -NoProfile -File $PSCommandPath -CredentialIsolationChild
if ($LASTEXITCODE -ne 0) { throw 'Launch environment isolation failed' }
exit 0

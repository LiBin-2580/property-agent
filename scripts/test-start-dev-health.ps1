# Load only the actual health functions, never start or stop project services.
param([switch]$FailureChild, [switch]$NoopGuard)
$ErrorActionPreference = "Stop"
$scriptPath = Join-Path $PSScriptRoot "..\start-dev.ps1"
$tokens = $null
$parseErrors = $null
$ast = [System.Management.Automation.Language.Parser]::ParseFile(
    $scriptPath, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count) { throw "start-dev syntax error" }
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
exit 0

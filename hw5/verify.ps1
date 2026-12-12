param(
    [string]$NuSMV = 'NuSMV',
    [string]$OutputDirectory = (Join-Path $PSScriptRoot '../target/hw5')
)

$ErrorActionPreference = 'Stop'
$executable = (Get-Command $NuSMV -CommandType Application).Source
$model = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'request-reply.smv') -Raw
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null

$properties = 'no_error', 'starts_with_request', 'ack_resets', 'eventual_ack', 'ack_possible'
foreach ($scenario in @('fixed', 'waiting')) {
    $allowWait = if ($scenario -eq 'waiting') { 'TRUE' } else { 'FALSE' }
    $variant = Join-Path $OutputDirectory "$scenario.smv"
    Set-Content -LiteralPath $variant -Encoding ascii -Value "$model`nINIT allow_wait = $allowWait;"
    $commandFile = Join-Path $OutputDirectory "$scenario.commands"
    $commands = @('go')
    foreach ($property in $properties) {
        $check = if ($property -eq 'ack_possible') { 'check_ctlspec' } else { 'check_ltlspec' }
        $commands += "echo PROPERTY $property", "$check -P $property"
    }
    Set-Content -LiteralPath $commandFile -Encoding ascii -Value ($commands + 'quit')
    $output = & $executable -source $commandFile $variant
    $exitCode = $LASTEXITCODE
    $log = Join-Path $OutputDirectory "$scenario.log"
    $output | Set-Content -LiteralPath $log -Encoding utf8
    if ($exitCode -ne 0) { throw "NuSMV failed for $scenario (exit $exitCode). See $log" }

    $sections = ($output -join "`n") -split '(?m)^\s*PROPERTY (\w+)\s*$'
    $results = @{}
    for ($i = 1; $i -lt $sections.Length; $i += 2) {
        $result = [regex]::Match($sections[$i + 1], '(?m)^-- specification .* is (true|false)\s*$')
        if ($result.Success) { $results[$sections[$i]] = $result.Groups[1].Value }
    }
    foreach ($property in $properties) {
        $expected = if ($scenario -eq 'waiting' -and $property -eq 'eventual_ack') { 'false' } else { 'true' }
        if ($results[$property] -ne $expected) {
            throw "$scenario/$property should be $expected. See $log"
        }
        Write-Output "$scenario/$property = $expected"
    }
    if ($scenario -eq 'waiting' -and ($output -join "`n") -notmatch 'Loop starts here') {
        throw "Expected a cyclic counterexample in $log"
    }
}

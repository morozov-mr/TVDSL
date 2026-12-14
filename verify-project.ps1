param([string]$Jdk = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$javac = if ($Jdk) { Join-Path $Jdk 'bin/javac' } else { 'javac' }
$java = if ($Jdk) { Join-Path $Jdk 'bin/java' } else { 'java' }
$classes = Join-Path $PSScriptRoot 'target/project-check'
$runtime = Join-Path $PSScriptRoot 'lib/funny-runtime.jar'
$sources = Get-ChildItem (Join-Path $PSScriptRoot 'src/main/java/org/example') -Filter '*.java'
$tests = Get-ChildItem (Join-Path $PSScriptRoot 'src/test/java/org/example') -Filter '*.java'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
& $javac -encoding UTF-8 -d $classes $sources.FullName $tests.FullName
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$classpath = $classes + [System.IO.Path]::PathSeparator + $runtime

& $java -Xverify:all -cp $classpath org.example.ProjectRegression
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -Xverify:all -cp $classpath org.example.FinalRegression
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -Xverify:all -cp $classpath org.example.HW6Regression (Join-Path $PSScriptRoot 'hw6/Examples.funny')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$cliOutput = Join-Path $PSScriptRoot 'target/final-cli'
$demo = Join-Path $PSScriptRoot 'examples/FinalDemo.funny'
$result = & $java -Xverify:all -cp $classpath org.example.FunnyCompiler run `
    $demo FinalDemo $cliOutput demo '[5,1,9]'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if ($result -ne '16') { throw "CLI demo: expected 16, got $result" }
if (-not (Test-Path (Join-Path $cliOutput 'FinalDemo.class'))) { throw 'CLI did not emit FinalDemo.class' }

$tuple = & $java -Xverify:all -cp $classpath org.example.FunnyCompiler run `
    $demo FinalDemo $cliOutput minmax '[4,2,9]'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if ($tuple -ne '[2, 9]') { throw "CLI tuple: expected [2, 9], got $tuple" }

$errorLog = Join-Path $cliOutput 'divide-error.log'
$ErrorActionPreference = 'Continue'
& $java -Xverify:all -cp $classpath org.example.FunnyCompiler run `
    $demo FinalDemo $cliOutput divide 1 0 2> $errorLog
$runtimeExitCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($runtimeExitCode -ne 2) { throw "CLI divide by zero: expected exit code 2, got $runtimeExitCode" }
if (-not (Select-String -Path $errorLog -Pattern 'ArithmeticException' -Quiet)) {
    throw 'CLI divide by zero: ArithmeticException was not reported'
}

$invalidSource = Join-Path $cliOutput 'Invalid.funny'
$compileErrorLog = Join-Path $cliOutput 'compile-error.log'
Set-Content -Path $invalidSource -Value 'f() returns r:int { r = true; }' -Encoding Ascii
$ErrorActionPreference = 'Continue'
& $java -cp $classpath org.example.FunnyCompiler compile `
    $invalidSource Invalid $cliOutput 2> $compileErrorLog
$compileExitCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($compileExitCode -ne 1) { throw "CLI invalid source: expected exit code 1, got $compileExitCode" }
$compileError = Get-Content -Raw $compileErrorLog
if ($compileError -notmatch '\d+:\d+') { throw 'CLI invalid source: positioned diagnostic was not reported' }
if ($compileError -match 'IllegalStateException') { throw 'CLI invalid source: internal stack trace was reported' }
Write-Host 'FIN CLI checks passed: class emission, arguments/results, runtime exception, compile diagnostic.'

& $java -Xverify:all -cp $classpath org.example.BonusRegression (Join-Path $PSScriptRoot 'examples')
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$checks = Join-Path $PSScriptRoot 'examples/RuntimeChecks.funny'
$records = Join-Path $PSScriptRoot 'examples/RecordResults.funny'
$bonusOutput = Join-Path $cliOutput 'bonus'
$assertLog = Join-Path $cliOutput 'assert-error.log'
$ErrorActionPreference = 'Continue'
& $java -cp $classpath org.example.FunnyCompiler run --runtime-asserts `
    $checks RuntimeChecks $bonusOutput checked 3 2> $assertLog
$assertExitCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($assertExitCode -ne 2) { throw "CLI --runtime-asserts: expected exit code 2, got $assertExitCode" }
if (-not (Select-String -Path $assertLog -Pattern 'AssertionError' -Quiet)) {
    throw 'CLI --runtime-asserts: AssertionError was not reported'
}
$checkedPlain = & $java -cp $classpath org.example.FunnyCompiler run `
    $checks RuntimeChecks $bonusOutput checked 3
if ($checkedPlain -ne '4') { throw "CLI without --runtime-asserts: expected 4, got $checkedPlain" }

$report = & $java -cp $classpath org.example.FunnyCompiler run --record-results `
    $records RecordResults $bonusOutput report 9 2
if ($report -ne '[2, 9, [2, 9]]') { throw "CLI --record-results: expected [2, 9, [2, 9]], got $report" }
if (-not (Test-Path (Join-Path $bonusOutput 'RecordResults$report.class'))) {
    throw 'CLI --record-results did not emit the result class'
}
Write-Host 'Bonus CLI checks passed: --runtime-asserts and --record-results.'

& $java -Xverify:all -cp $classpath org.example.Main
exit $LASTEXITCODE

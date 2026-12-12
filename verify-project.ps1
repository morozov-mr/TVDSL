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

& $java -Xverify:all -cp $classpath org.example.Main
exit $LASTEXITCODE

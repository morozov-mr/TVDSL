param([string]$Jdk = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$javac = if ($Jdk) { Join-Path $Jdk 'bin/javac' } else { 'javac' }
$java = if ($Jdk) { Join-Path $Jdk 'bin/java' } else { 'java' }
$classes = Join-Path $root 'target/hw6-check'
$sources = Get-ChildItem (Join-Path $root 'src/main/java/org/example') -Filter '*.java'
$test = Join-Path $root 'src/test/java/org/example/HW6Regression.java'

New-Item -ItemType Directory -Force -Path $classes | Out-Null
& $javac -encoding UTF-8 -d $classes $sources.FullName $test
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -Xverify:all -cp $classes org.example.HW6Regression (Join-Path $PSScriptRoot 'Examples.funny')
exit $LASTEXITCODE

param(
    [Parameter(Mandatory = $true, Position = 0)][string]$Source,
    [Parameter(Position = 1)][string]$ClassName = 'FunnyProgram',
    [Parameter(Position = 2)][string]$Function = 'main',
    [Parameter(ValueFromRemainingArguments = $true)][string[]]$FunnyArguments,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$OutputDirectory
)

$ErrorActionPreference = 'Stop'
if (-not $OutputDirectory) { $OutputDirectory = Join-Path $PSScriptRoot 'target/funny-run' }
$javac = if ($Jdk) { Join-Path $Jdk 'bin/javac' } else { 'javac' }
$java = if ($Jdk) { Join-Path $Jdk 'bin/java' } else { 'java' }
$classes = Join-Path $PSScriptRoot 'target/funny-cli'
$runtime = Join-Path $PSScriptRoot 'lib/funny-runtime.jar'
$sources = Get-ChildItem (Join-Path $PSScriptRoot 'src/main/java/org/example') -Filter '*.java'

New-Item -ItemType Directory -Force -Path $classes | Out-Null
& $javac -encoding UTF-8 -d $classes $sources.FullName
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$classpath = $classes + [System.IO.Path]::PathSeparator + $runtime
& $java -Xverify:all -cp $classpath org.example.FunnyCompiler run `
    $Source $ClassName $OutputDirectory $Function @FunnyArguments
exit $LASTEXITCODE

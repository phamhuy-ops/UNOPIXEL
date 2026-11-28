param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("test", "build", "server", "client")]
    [string] $Mode,
    [int] $Port = 5050,
    [string] $ServerAddress = "127.0.0.1",
    [string] $Database = "uno.db"
)

$ErrorActionPreference = "Stop"
$toolCache = Join-Path $env:TEMP "unopixel-tools"
$java = $null
if ($env:JAVA_HOME) {
    $java = Join-Path $env:JAVA_HOME "bin/java.exe"
    if (-not (Test-Path -LiteralPath $java)) { $java = $null }
}
if (-not $java) {
    $command = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($command) { $java = $command.Source }
}
if (-not $java -and (Test-Path -LiteralPath $toolCache)) {
    $jdk = Get-ChildItem $toolCache -Directory -Filter "jdk*" | Select-Object -First 1
    if ($jdk) {
        $env:JAVA_HOME = $jdk.FullName
        $java = Join-Path $env:JAVA_HOME "bin/java.exe"
    }
}
if (-not $java) { throw "Install JDK 17+ and set JAVA_HOME or add Java to PATH." }

$maven = Get-Command mvn.cmd -ErrorAction SilentlyContinue
$mavenPath = if ($maven) { $maven.Source } else {
    Join-Path $toolCache "apache-maven-3.9.9/bin/mvn.cmd"
}
if (-not (Test-Path -LiteralPath $mavenPath)) { throw "Install Maven and add mvn.cmd to PATH." }

Push-Location $PSScriptRoot
try {
    if ($Mode -eq "test") {
        & $mavenPath test
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        return
    }
    & $mavenPath -q compile org.apache.maven.plugins:maven-dependency-plugin:3.7.1:copy-dependencies "-DincludeScope=runtime"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    if ($Mode -eq "build") { return }
    $classpath = "target/classes;target/dependency/*"
    if ($Mode -eq "server") {
        & $java -cp $classpath server.ServerMain $Port $Database
    } else {
        & $java -cp $classpath client.ClientMain $ServerAddress $Port
    }
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}


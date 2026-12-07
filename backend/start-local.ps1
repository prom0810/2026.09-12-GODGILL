param(
    [ValidatePattern('^[A-Za-z0-9._-]+$')]
    [string]$RedisDistro = "Ubuntu",
    [string]$JavaHome = ""
)

$ErrorActionPreference = "Stop"

function Test-LocalRedis {
    $connection = [Net.Sockets.TcpClient]::new()
    try {
        if (-not $connection.ConnectAsync("127.0.0.1", 6379).Wait(1500)) { return $false }
        $stream = $connection.GetStream()
        $stream.ReadTimeout = 1500
        $ping = [Text.Encoding]::ASCII.GetBytes("*1`r`n`$4`r`nPING`r`n")
        $stream.Write($ping, 0, $ping.Length)
        $buffer = New-Object byte[] 64
        $received = $stream.Read($buffer, 0, $buffer.Length)
        return [Text.Encoding]::ASCII.GetString($buffer, 0, $received).StartsWith("+PONG")
    } catch {
        return $false
    } finally {
        $connection.Dispose()
    }
}

$redisKeepAlive = $null
try {
    # systemd Redis alone does not keep a WSL distribution alive after its terminal closes.
    $redisKeepAlive = Start-Process -FilePath wsl.exe -ArgumentList @('-d', $RedisDistro, '--', 'sleep', 'infinity') -WindowStyle Hidden -PassThru
    & wsl.exe -d $RedisDistro -- redis-cli ping
    if ($LASTEXITCODE -ne 0) {
        throw "Redis is unavailable. Start the installed Redis service in WSL $RedisDistro, then retry."
    }
    for ($attempt = 0; $attempt -lt 10 -and -not (Test-LocalRedis); $attempt++) {
        Start-Sleep -Milliseconds 500
    }
    if (-not (Test-LocalRedis)) {
        throw "Windows cannot reach Redis at 127.0.0.1:6379. Check WSL localhost forwarding."
    }
    Write-Host "Redis PING succeeded. Starting the backend..."
    if ($JavaHome) { $env:JAVA_HOME = $JavaHome }
    Push-Location $PSScriptRoot
    try {
        & .\gradlew.bat bootRun
        if ($LASTEXITCODE -ne 0) { throw "The backend stopped with exit code $LASTEXITCODE." }
    } finally {
        Pop-Location
    }
} finally {
    if ($redisKeepAlive -and -not $redisKeepAlive.HasExited) {
        Stop-Process -Id $redisKeepAlive.Id -ErrorAction SilentlyContinue
    }
}

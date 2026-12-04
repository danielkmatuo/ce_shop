@echo off
setlocal DisableDelayedExpansion
set "CE_SHOP_TEST_BAT=%~f0"
where powershell.exe >nul 2>&1
if errorlevel 1 (
    echo Windows PowerShell is required.
    exit /b 1
)
powershell.exe -NoLogo -NoProfile -NonInteractive -Command "$source = [System.IO.File]::ReadAllText($env:CE_SHOP_TEST_BAT); $marker = '# --- EMBEDDED POWERSHELL ---'; $offset = $source.LastIndexOf($marker); if ($offset -lt 0) { exit 1 }; & ([scriptblock]::Create($source.Substring($offset + $marker.Length)))"
exit /b %errorlevel%
# --- EMBEDDED POWERSHELL ---
# Windows PowerShell 5.1-compatible runner, embedded in run_tests.bat.
$ErrorActionPreference = 'Stop'
$script:children = New-Object 'System.Collections.Generic.List[object]'
$script:ports = New-Object 'System.Collections.Generic.HashSet[int]'
$script:work = $null
$script:root = $null
$script:cp = $null
$script:zkCp = $null
$script:status = 0
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Free-Port {
    do {
        $listener = New-Object System.Net.Sockets.TcpListener -ArgumentList ([System.Net.IPAddress]::Loopback), 0
        try {
            $listener.Start()
            $port = $listener.LocalEndpoint.Port
        } finally { $listener.Stop() }
    } until ($script:ports.Add($port))
    return $port
}

function Port-Open([int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $attempt = $client.BeginConnect('127.0.0.1', $Port, $null, $null)
        try {
            if (-not $attempt.AsyncWaitHandle.WaitOne(300)) { return $false }
            $client.EndConnect($attempt)
            return $true
        } finally { $attempt.AsyncWaitHandle.Close() }
    } catch { return $false }
    finally { $client.Close() }
}

function Wait-Until([scriptblock]$Condition, [string]$Message, [int]$Seconds = 25) {
    $clock = [System.Diagnostics.Stopwatch]::StartNew()
    while ($clock.Elapsed.TotalSeconds -lt $Seconds) {
        if (& $Condition) { return }
        Start-Sleep -Milliseconds 100
    }
    throw "Timed out: $Message"
}

# Start-Process joins ArgumentList with spaces. Quote using Windows argv rules.
function Quote-Arg([string]$Value) {
    $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
    $escaped = [regex]::Replace($escaped, '(\\+)$', '$1$1')
    return ('"' + $escaped + '"')
}

function Start-Child {
    param([string]$Name, [string]$Executable, [string[]]$Argv, [string]$InputFile)
    $out = Join-Path $script:work ($Name + '.stdout.log')
    $err = Join-Path $script:work ($Name + '.stderr.log')
    $line = ($Argv | ForEach-Object { Quote-Arg $_ }) -join ' '
    $options = @{
        FilePath = $Executable; ArgumentList = $line; WorkingDirectory = $script:root
        RedirectStandardOutput = $out; RedirectStandardError = $err
        PassThru = $true; NoNewWindow = $true
    }
    if ($InputFile) { $options.RedirectStandardInput = $InputFile }
    $proc = Start-Process @options
    $entry = [pscustomobject]@{ Name = $Name; Process = $proc; Out = $out; Err = $err }
    $script:children.Add($entry)
    return $entry
}

function Read-Log([string]$Path) {
    if (-not [System.IO.File]::Exists($Path)) { return '' }
    $stream = [System.IO.File]::Open($Path, [System.IO.FileMode]::Open, [System.IO.FileAccess]::Read, [System.IO.FileShare]::ReadWrite)
    try {
        $reader = New-Object System.IO.StreamReader($stream)
        try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
    } finally { $stream.Dispose() }
}

function Child-Log($Child) {
    return ((Read-Log $Child.Out) + "`n" + (Read-Log $Child.Err))
}

function Stop-Child($Child) {
    if (-not $Child.Process.HasExited) {
        try { $Child.Process.Kill() }
        catch { if (-not $Child.Process.HasExited) { throw } }
        if (-not $Child.Process.WaitForExit(8000)) { throw "Cannot stop $($Child.Name)" }
    }
}

function Wait-Exit($Child, [int]$Seconds) {
    if (-not $Child.Process.WaitForExit($Seconds * 1000)) {
        Stop-Child $Child
        throw "Timed out: $($Child.Name)"
    }
    return $Child.Process.ExitCode
}

function Wait-Log($Child, [string]$Needle) {
    Wait-Until {
        if ($Child.Process.HasExited) { throw "$($Child.Name) exited before: $Needle" }
        (Child-Log $Child).Contains($Needle)
    } "$($Child.Name): $Needle"
}

function Pass([string]$Message) { Write-Host "PASS: $Message" }

function Start-Zk([string]$Name) {
    $runtime = Join-Path $script:work $Name
    $data = Join-Path $runtime 'data'
    [void][System.IO.Directory]::CreateDirectory($data)
    $port = Free-Port
    $cfg = Join-Path $runtime 'zoo.cfg'
    # Java properties treat backslashes as escape characters. Use forward slashes.
    $dataPath = $data.Replace('\','/')
    $dataPath = [regex]::Replace($dataPath, '[^\x20-\x7e]', { param($m) '\u{0:x4}' -f [int][char]$m.Value })
    $config = "tickTime=2000`ndataDir=$dataPath`nclientPort=$port`nclientPortAddress=127.0.0.1`nadmin.enableServer=false`n"
    [System.IO.File]::WriteAllText($cfg, $config, $utf8)
    $child = Start-Child -Name $Name -Executable $script:java -Argv @('-cp', $script:zkCp, 'org.apache.zookeeper.server.quorum.QuorumPeerMain', $cfg)
    Wait-Until {
        if ($child.Process.HasExited) { throw "$Name exited before listening" }
        Port-Open $port
    } "$Name listening"
    return [pscustomobject]@{ Child = $child; Address = "127.0.0.1:$port" }
}

function Start-Shop {
    param([string]$Name, [string]$Address, [int]$Port, [Nullable[int]]$Size)
    $argv = @('-cp', $script:cp, '-Djava.rmi.server.hostname=127.0.0.1', 'server.ShopServer', $Address, "$Port")
    if ($null -ne $Size) { $argv += "$Size" }
    return (Start-Child -Name $Name -Executable $script:java -Argv $argv)
}

$script:testCounter = 0
function Java-Test([string[]]$TestArgs, [int]$Seconds = 90) {
    $script:testCounter++
    $child = Start-Child -Name ("test-{0}-{1}" -f $script:testCounter, $TestArgs[0]) -Executable $script:java -Argv (@('-cp', $script:cp, 'IntegrationTests') + $TestArgs)
    $code = Wait-Exit $child $Seconds
    if ($code -ne 0) { throw "Java test failed: $($TestArgs -join ' ') (exit $code)" }
    foreach ($line in ((Read-Log $child.Out) -split '\r?\n')) {
        if ($line.StartsWith('PASS:')) { Write-Host $line }
    }
}

function Ready-Shop($Child, [int]$Port) {
    Wait-Log $Child 'Shop server ready at port '
    Java-Test -TestArgs @('probe', "$Port") -Seconds 15
}

function Rejected-Shop($Child, [string]$Message) {
    $code = Wait-Exit $Child 20
    if ($code -eq 0 -or -not (Child-Log $Child).Contains($Message)) {
        throw "Expected startup failure: $Message"
    }
    Pass "startup rejects $Message"
}

function Test-Cli([string]$Address) {
    $commands = @('LIST','GET 001','GET 999','GET abc','GET','BOGUS','CART','ADD 001','ADD 001','ADD 002','CART','REMOVE 001','CART','REMOVE 001','REMOVE 001','ADD 999','REMOVE 002','CART','EXIT')
    $inputPath = Join-Path $script:work 'cli-input.txt'
    [System.IO.File]::WriteAllLines($inputPath, [string[]]$commands, $utf8)
    $child = Start-Child -Name 'cli' -Executable $script:java -Argv @('-cp', $script:cp, 'client.ShopClient', $Address) -InputFile $inputPath
    $code = Wait-Exit $child 40
    $output = Read-Log $child.Out
    $expected = @('Keyboard','Mouse','Monitor','Product not found: 999','Product not found: abc','Usage: GET <id>','Unknown command.','Your cart is empty.','Product added.','Product removed.','001 x2','002 x1','Total: R$ 380.00','Total: R$ 230.00','Product is not in your cart.','Product not found.')
    if ($code -ne 0 -or $output.Contains('Request failed:') -or [regex]::Matches($output, 'Your cart is empty\.').Count -ne 2) { throw 'CLI smoke test failed' }
    foreach ($item in $expected) {
        if (-not $output.Contains($item)) { throw "CLI output missing: $item" }
    }
    Pass 'CLI commands, validation, displayed totals and EXIT'
}

try {
    $script:root = [System.IO.Path]::GetFullPath((Join-Path (Split-Path -Parent $env:CE_SHOP_TEST_BAT) '..'))
    if (-not (Test-Path -LiteralPath (Join-Path $script:root 'src/server/ShopServer.java') -PathType Leaf)) { throw 'Place tests/ in the ce_shop repository root.' }
    if (-not $env:ZK_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:ZK_HOME 'lib') -PathType Container)) { throw 'Set ZK_HOME to an Apache ZooKeeper installation containing lib/.' }
    $zkHome = (Resolve-Path -LiteralPath $env:ZK_HOME).Path
    $script:java = (Get-Command java.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $javac = (Get-Command javac.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
    $script:work = Join-Path ([System.IO.Path]::GetTempPath()) ('ce-shop-tests-' + [guid]::NewGuid().ToString('N'))
    $build = Join-Path $script:work 'classes'
    [void][System.IO.Directory]::CreateDirectory($build)
    $lib = Join-Path $zkHome 'lib\*'
    $conf = Join-Path $zkHome 'conf'
    $script:cp = "$build;$lib"
    $script:zkCp = "$lib;$conf"
    $sources = @(Get-ChildItem -LiteralPath (Join-Path $script:root 'src') -Recurse -File -Filter '*.java' | Sort-Object FullName | ForEach-Object { $_.FullName })
    $sources += (Join-Path $script:root 'tests/IntegrationTests.java')
    $compiler = Start-Child -Name 'compile' -Executable $javac -Argv (@('-cp', $script:cp, '-d', $build) + $sources)
    if ((Wait-Exit $compiler 60) -ne 0) { throw 'Java compilation failed' }
    Pass 'application and test compilation'

    $zk1 = Start-Zk 'zk-single'
    $port1 = Free-Port
    $single = Start-Shop -Name 'single' -Address $zk1.Address -Port $port1
    Ready-Shop $single $port1
    Pass 'default one-server barrier'
    Rejected-Shop (Start-Shop -Name 'zero' -Address $zk1.Address -Port (Free-Port) -Size 0) 'Barrier size must be positive'
    Rejected-Shop (Start-Shop -Name 'negative' -Address $zk1.Address -Port (Free-Port) -Size -1) 'Barrier size must be positive'
    Stop-Child $single
    Stop-Child $zk1.Child

    $zk2 = Start-Zk 'zk-multi'
    $address = $zk2.Address
    $portA = Free-Port; $portB = Free-Port; $portC = Free-Port
    $failed = Start-Shop -Name 'failed-participant' -Address $address -Port $portA -Size 2
    Wait-Log $failed '[BARRIER] Waiting: 1/2 servers.'
    if (Port-Open $portA) { throw 'RMI must not listen before barrier release' }
    Rejected-Shop (Start-Shop -Name 'inconsistent' -Address $address -Port (Free-Port) -Size 3) 'Servers have different barrier sizes'
    Stop-Child $failed
    Java-Test -TestArgs @('participants', $address, '0') -Seconds 35
    Pass 'killed participant disappears before barrier opens'
    $a = Start-Shop -Name 'server-a' -Address $address -Port $portA -Size 2
    Wait-Log $a '[BARRIER] Waiting: 1/2 servers.'
    Java-Test -TestArgs @('participants', $address, '1')
    if (Port-Open $portA) { throw 'RMI must not listen before barrier release' }
    $b = Start-Shop -Name 'server-b' -Address $address -Port $portB -Size 2
    Ready-Shop $a $portA
    Ready-Shop $b $portB
    Java-Test -TestArgs @(
        'discovery', $address, "$portA", "$portB"
    )
    Pass 'fresh runtime resets barrier; two participants release it'
    $c = Start-Shop -Name 'late-joiner' -Address $address -Port $portC -Size 2
    Ready-Shop $c $portC
    Java-Test -TestArgs @(
        'discovery', $address, "$portA", "$portB", "$portC"
    )
    Wait-Log $c '[BARRIER] Already released.'
    Stop-Child $c

    Java-Test -TestArgs @(
        'discovery', $address, "$portA", "$portB"
    )

    Pass 'third server bypasses released barrier'
    Test-Cli $address
    Java-Test -TestArgs @('rmi', "$portA", "$portB", $address) -Seconds 120
    Java-Test -TestArgs @('locks', $address) -Seconds 120
    Java-Test -TestArgs @('queue', $address) -Seconds 120
    Java-Test -TestArgs @('orders', "$portA", "$portB", $address) -Seconds 120
    Java-Test -TestArgs @('competing-orders', "$portA", "$portB") -Seconds 120

    $lockRoot = '/ce_shop/locks/process-crash-test'
    $owner = Start-Child -Name 'lock-owner' -Executable $script:java -Argv @('-cp', $script:cp, 'IntegrationTests', 'hold-lock', $address, $lockRoot)
    Wait-Log $owner 'TEST LOCK HELD'
    $successor = Start-Child -Name 'lock-successor' -Executable $script:java -Argv @('-cp', $script:cp, 'IntegrationTests', 'wait-lock', $address, $lockRoot)
    Wait-Log $successor '[LOCK] Waiting:'
    Stop-Child $owner
    if ((Wait-Exit $successor 30) -ne 0 -or -not (Child-Log $successor).Contains('PASS: successor acquired lock')) { throw 'Successor failed to acquire lock after owner process was killed' }
    Pass 'abrupt owner process failure, session expiration and lock handoff'
    Wait-Log $a '[ELECTION] Role:'
    Wait-Log $b '[ELECTION] Role:'

    $aLeader = (Child-Log $a).Contains(
        '[ELECTION] Role: LEADER'
    )

    $bLeader = (Child-Log $b).Contains(
        '[ELECTION] Role: LEADER'
    )

    if ($aLeader -eq $bLeader) {
        throw 'Exactly one server must be leader'
    }

    if ($aLeader) {
        $leader = $a
        $leaderPort = $portA
        $follower = $b
        $followerPort = $portB
    } else {
        $leader = $b
        $leaderPort = $portB
        $follower = $a
        $followerPort = $portA
    }

    Java-Test -TestArgs @(
        'election', $address, '2', "$leaderPort"
    )

    Stop-Child $leader

    Wait-Log $follower '[ELECTION] Role: LEADER'

    Java-Test -TestArgs @(
        'election', $address, '1', "$followerPort"
    )

    Java-Test -TestArgs @(
        'discovery', $address, "$followerPort"
    )

    Java-Test -TestArgs @(
        'probe', "$followerPort"
    )

    Java-Test -TestArgs @(
        'pending-order', $address, "$followerPort"
    )

    Pass 'leader failure and automatic election'

    Stop-Child $follower
    $restarted = Start-Shop -Name 'restarted' -Address $address -Port $portA -Size 2
    Ready-Shop $restarted $portA
    Wait-Log $restarted '[BARRIER] Already released.'
    Java-Test -TestArgs @('persist', "$portA")
    Pass 'restarted server bypasses released barrier even with no peers'
} catch {
    $script:status = 1
    [Console]::Error.WriteLine("FAIL: $($_.Exception.Message)")
    foreach ($child in $script:children) {
        try {
            $log = Child-Log $child
            if ($log.Length -gt 4000) { $log = $log.Substring($log.Length - 4000) }
            [Console]::Error.WriteLine("`n--- $($child.Name) (last 4000 characters) ---`n$log")
        } catch { [Console]::Error.WriteLine("Could not read log: $($child.Name)") }
    }
} finally {
    for ($i = $script:children.Count - 1; $i -ge 0; $i--) {
        try { Stop-Child $script:children[$i] }
        catch { $script:status = 1; [Console]::Error.WriteLine($_.Exception.Message) }
        finally { $script:children[$i].Process.Dispose() }
    }
    if ($script:work -and (Test-Path -LiteralPath $script:work)) {
        try { Remove-Item -LiteralPath $script:work -Recurse -Force -ErrorAction Stop }
        catch { $script:status = 1; [Console]::Error.WriteLine("Cleanup failed; temporary files remain at $script:work") }
    }
}
if ($script:status -eq 0) { Write-Host "`nALL AUTOMATED TESTS PASSED" }
exit $script:status

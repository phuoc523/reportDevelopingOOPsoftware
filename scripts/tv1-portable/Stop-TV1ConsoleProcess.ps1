[CmdletBinding()]
param(
    [Parameter(Mandatory)][int]$TargetPid,
    [Parameter(Mandatory)][long]$StartedUtcTicks
)

$ErrorActionPreference = 'Stop'
$process = Get-Process -Id $TargetPid -ErrorAction SilentlyContinue
if (-not $process) { return }
if ($process.StartTime.ToUniversalTime().Ticks -ne $StartedUtcTicks) {
    throw "PID $TargetPid no longer belongs to this runtime session."
}

Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;

public static class Tv1ConsoleShutdown {
    [DllImport("kernel32.dll", SetLastError = true)] public static extern bool FreeConsole();
    [DllImport("kernel32.dll", SetLastError = true)] public static extern bool AttachConsole(uint pid);
    [DllImport("kernel32.dll", SetLastError = true)] public static extern uint GetConsoleProcessList(uint[] ids, uint count);
    [DllImport("kernel32.dll", SetLastError = true)] public static extern bool SetConsoleCtrlHandler(IntPtr handler, bool ignore);
    [DllImport("kernel32.dll", SetLastError = true)] public static extern bool GenerateConsoleCtrlEvent(uint control, uint group);
}
'@

[void][Tv1ConsoleShutdown]::FreeConsole()
if (-not [Tv1ConsoleShutdown]::AttachConsole($TargetPid)) {
    throw "PID $TargetPid has no dedicated console accessible to this launcher."
}
try {
    $members = [uint32[]]::new(8)
    $count = [Tv1ConsoleShutdown]::GetConsoleProcessList($members, $members.Length)
    if ($count -ne 2 -or $TargetPid -notin $members[0..1] -or $PID -notin $members[0..1]) {
        throw "PID $TargetPid shares its console with another process."
    }
    if ($process.HasExited) { return }
    if (-not [Tv1ConsoleShutdown]::SetConsoleCtrlHandler([IntPtr]::Zero, $true) -or
        -not [Tv1ConsoleShutdown]::GenerateConsoleCtrlEvent(0, 0)) {
        throw "Could not send Ctrl+C to PID $TargetPid."
    }
    if (-not $process.WaitForExit(35000)) {
        throw "PID $TargetPid has not exited after Ctrl+C."
    }
} finally {
    [void][Tv1ConsoleShutdown]::FreeConsole()
}

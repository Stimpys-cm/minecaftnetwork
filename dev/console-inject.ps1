<#
  Uso interno de dev\lib.ps1: se une a la consola del proceso indicado y escribe una línea + Enter.
  Corre en su propio powershell porque FreeConsole/AttachConsole cambian la consola de este proceso.
#>
param([Parameter(Mandatory)][int]$TargetPid, [Parameter(Mandatory)][string]$Line)
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class McnConsole {
    [StructLayout(LayoutKind.Explicit, CharSet = CharSet.Unicode)]
    public struct KeyEvent {
        [FieldOffset(0)] public int KeyDown;
        [FieldOffset(4)] public ushort RepeatCount;
        [FieldOffset(6)] public ushort VirtualKeyCode;
        [FieldOffset(8)] public ushort VirtualScanCode;
        [FieldOffset(10)] public char UnicodeChar;
        [FieldOffset(12)] public uint ControlKeyState;
    }
    [StructLayout(LayoutKind.Explicit)]
    public struct InputRecord {
        [FieldOffset(0)] public ushort EventType;
        [FieldOffset(4)] public KeyEvent Key;
    }
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool FreeConsole();
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool AttachConsole(uint pid);
    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    static extern IntPtr CreateFileW(string name, uint access, uint share, IntPtr sec, uint disposition, uint flags, IntPtr template);
    [DllImport("kernel32.dll", SetLastError = true)] static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool WriteConsoleInputW(IntPtr handle, InputRecord[] records, uint length, out uint written);

    static InputRecord Key(char c, ushort vk, bool down) {
        InputRecord r = new InputRecord();
        r.EventType = 1; // KEY_EVENT
        r.Key.KeyDown = down ? 1 : 0;
        r.Key.RepeatCount = 1;
        r.Key.VirtualKeyCode = vk;
        r.Key.UnicodeChar = c;
        return r;
    }

    public static int Send(uint pid, string line) {
        FreeConsole();
        if (!AttachConsole(pid)) return 2;
        IntPtr input = CreateFileW("CONIN$", 0xC0000000, 3, IntPtr.Zero, 3, 0, IntPtr.Zero);
        if (input == new IntPtr(-1)) { FreeConsole(); return 3; }
        try {
            InputRecord[] records = new InputRecord[(line.Length + 1) * 2];
            int i = 0;
            foreach (char c in line) { records[i++] = Key(c, 0, true); records[i++] = Key(c, 0, false); }
            records[i++] = Key('\r', 0x0D, true);
            records[i++] = Key('\r', 0x0D, false);
            uint written;
            if (!WriteConsoleInputW(input, records, (uint)records.Length, out written)) return 4;
            return written == records.Length ? 0 : 5;
        } finally {
            CloseHandle(input);
            FreeConsole();
        }
    }
}
'@
exit [McnConsole]::Send([uint32]$TargetPid, $Line)

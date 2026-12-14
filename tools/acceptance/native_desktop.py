"""OS-specific ownership and diagnostics for the optional native desktop lane.

Windows launches a gated helper in a Job Object before allowing it to start the
IDE. The IDE and any detached children remain in that job. POSIX ownership
stays in run_ide.py's existing dedicated session. No process-name kills.
"""
import ctypes
from ctypes import wintypes
import os
from pathlib import Path
import subprocess
import sys


class WindowsJob:
    def __init__(self):
        kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        self.kernel = kernel
        for name, result, args in (
            ('CreateJobObjectW', wintypes.HANDLE, [ctypes.c_void_p, wintypes.LPCWSTR]),
            ('AssignProcessToJobObject', wintypes.BOOL, [wintypes.HANDLE, wintypes.HANDLE]),
            ('SetInformationJobObject', wintypes.BOOL, [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD]),
            ('QueryInformationJobObject', wintypes.BOOL, [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD, ctypes.c_void_p]),
            ('TerminateJobObject', wintypes.BOOL, [wintypes.HANDLE, wintypes.UINT]),
            ('CloseHandle', wintypes.BOOL, [wintypes.HANDLE]),
        ):
            func = getattr(kernel, name); func.restype = result; func.argtypes = args
        self.handle = kernel.CreateJobObjectW(None, None)
        if not self.handle:
            raise ctypes.WinError(ctypes.get_last_error())
        # JOBOBJECT_EXTENDED_LIMIT_INFORMATION. Use the actual ABI types,
        # not fixed byte offsets (the runner may be x64 or arm64).
        class Basic(ctypes.Structure):
            _fields_ = [('perProcess', ctypes.c_longlong), ('perJob', ctypes.c_longlong), ('flags', wintypes.DWORD),
                        ('minWorkingSet', ctypes.c_size_t), ('maxWorkingSet', ctypes.c_size_t), ('activeLimit', wintypes.DWORD),
                        ('affinity', ctypes.c_size_t), ('priority', wintypes.DWORD), ('scheduling', wintypes.DWORD)]
        class Extended(ctypes.Structure):
            _fields_ = [('basic', Basic), ('io', ctypes.c_ulonglong * 6), ('processMemory', ctypes.c_size_t),
                        ('jobMemory', ctypes.c_size_t), ('peakProcess', ctypes.c_size_t), ('peakJob', ctypes.c_size_t)]
        limits = Extended(); limits.basic.flags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        if not kernel.SetInformationJobObject(self.handle, 9, ctypes.byref(limits), ctypes.sizeof(limits)):
            error = ctypes.WinError(ctypes.get_last_error()); self.close(); raise error

    def assign(self, process):
        if not self.kernel.AssignProcessToJobObject(self.handle, wintypes.HANDLE(int(process._handle))):
            raise ctypes.WinError(ctypes.get_last_error())

    def pids(self):
        # JOBOBJECT_BASIC_PROCESS_ID_LIST; size may grow between calls.
        for capacity in (64, 256, 1024, 4096):
            class ProcessList(ctypes.Structure):
                _fields_ = [('assigned', wintypes.DWORD), ('count', wintypes.DWORD), ('pids', ctypes.c_size_t * capacity)]
            result = ProcessList()
            if self.kernel.QueryInformationJobObject(self.handle, 3, ctypes.byref(result), ctypes.sizeof(result), None):
                return [int(pid) for pid in result.pids[:result.count]]
            if ctypes.get_last_error() != 234:  # ERROR_MORE_DATA
                raise ctypes.WinError(ctypes.get_last_error())
        raise RuntimeError('IDE job process list exceeded its diagnostic budget')

    def close(self):
        if self.handle:
            self.kernel.CloseHandle(self.handle)
            self.handle = None

    def terminate(self, process):
        try:
            if self.pids() and not self.kernel.TerminateJobObject(self.handle, 1):
                raise ctypes.WinError(ctypes.get_last_error())
        finally:
            self.close()  # kill-on-close also covers exception/runner termination
            try:
                process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                process.kill(); process.wait(timeout=5)


def launch_windows(launcher, project, root, env, log):
    job = WindowsJob()
    process = None
    try:
        process = subprocess.Popen([sys.executable, '-I', '-S', str(Path(__file__).resolve()), str(launcher), str(project)],
                                   cwd=root, env=env, stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT)
        job.assign(process)
        process.stdin.write(b'launch\n'); process.stdin.close()
        return process, job
    except BaseException:
        job.close()
        if process is not None:
            process.kill(); process.wait(timeout=5)
        raise


def capture_command(system, path):
    if system == 'Darwin':
        return ['/usr/sbin/screencapture', '-x', str(path)]
    if system == 'Windows':
        # Path is a separate argument through environment, not interpolated into PowerShell.
        return ['powershell.exe', '-NoProfile', '-NonInteractive', '-Command',
                'Add-Type -AssemblyName System.Windows.Forms; Add-Type -AssemblyName System.Drawing; '
                '$r=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds; '
                '$b=New-Object System.Drawing.Bitmap($r.Width,$r.Height); '
                '$g=[System.Drawing.Graphics]::FromImage($b); '
                'try {$g.CopyFromScreen($r.Location,[System.Drawing.Point]::Empty,$r.Size); '
                '$b.Save($env:GO_ACCEPTANCE_CAPTURE,[System.Drawing.Imaging.ImageFormat]::Png)} finally {$g.Dispose();$b.Dispose()}']
    return ['import', '-window', 'root', str(path)]


if __name__ == '__main__':
    # This gate is only used on Windows. Do not start a child before job ownership.
    if os.name != 'nt' or len(sys.argv) != 3 or sys.stdin.buffer.readline() != b'launch\n':
        raise SystemExit('Native launcher gate not opened')
    raise SystemExit(subprocess.call(sys.argv[1:], stdin=subprocess.DEVNULL))

"""Contain a suspended Windows worker and its descendants in a kill-on-close job."""

from __future__ import annotations

import ctypes
import subprocess
from ctypes import wintypes
from typing import Any, cast

_KILL_ON_CLOSE = 0x00002000
_EXTENDED_LIMIT_INFORMATION = 9
_SNAP_THREADS = 0x00000004
_THREAD_SUSPEND_RESUME = 0x0002
CREATE_SUSPENDED = 0x00000004


def _win_error() -> OSError:
    # These ctypes APIs exist only on Windows; keep this module type-checkable on Linux.
    windows_ctypes = cast(Any, ctypes)
    return cast(OSError, windows_ctypes.WinError(windows_ctypes.get_last_error()))


class _BasicLimits(ctypes.Structure):
    _fields_ = [
        ("process_time", ctypes.c_longlong),
        ("job_time", ctypes.c_longlong),
        ("flags", wintypes.DWORD),
        ("min_working_set", ctypes.c_size_t),
        ("max_working_set", ctypes.c_size_t),
        ("active_process_limit", wintypes.DWORD),
        ("affinity", ctypes.c_size_t),
        ("priority_class", wintypes.DWORD),
        ("scheduling_class", wintypes.DWORD),
    ]


class _IoCounters(ctypes.Structure):
    _fields_ = [
        (name, ctypes.c_ulonglong)
        for name in ("reads", "writes", "other", "read_bytes", "write_bytes", "other_bytes")
    ]


class _ExtendedLimits(ctypes.Structure):
    _fields_ = [
        ("basic", _BasicLimits),
        ("io", _IoCounters),
        ("process_memory", ctypes.c_size_t),
        ("job_memory", ctypes.c_size_t),
        ("peak_process_memory", ctypes.c_size_t),
        ("peak_job_memory", ctypes.c_size_t),
    ]


class _ThreadEntry(ctypes.Structure):
    _fields_ = [
        ("size", wintypes.DWORD),
        ("usage", wintypes.DWORD),
        ("thread_id", wintypes.DWORD),
        ("owner_pid", wintypes.DWORD),
        ("base_priority", wintypes.LONG),
        ("delta_priority", wintypes.LONG),
        ("flags", wintypes.DWORD),
    ]


class WindowsJob:
    """Create the job before starting a child; never inherit the job handle."""

    def __init__(self) -> None:
        kernel = cast(Any, ctypes).WinDLL("kernel32", use_last_error=True)
        kernel.CreateJobObjectW.argtypes = (wintypes.LPVOID, wintypes.LPCWSTR)
        kernel.CreateJobObjectW.restype = wintypes.HANDLE
        kernel.SetInformationJobObject.argtypes = (
            wintypes.HANDLE,
            ctypes.c_int,
            wintypes.LPVOID,
            wintypes.DWORD,
        )
        kernel.SetInformationJobObject.restype = wintypes.BOOL
        kernel.AssignProcessToJobObject.argtypes = (wintypes.HANDLE, wintypes.HANDLE)
        kernel.AssignProcessToJobObject.restype = wintypes.BOOL
        kernel.TerminateJobObject.argtypes = (wintypes.HANDLE, wintypes.UINT)
        kernel.TerminateJobObject.restype = wintypes.BOOL
        kernel.CloseHandle.argtypes = (wintypes.HANDLE,)
        kernel.CloseHandle.restype = wintypes.BOOL
        kernel.CreateToolhelp32Snapshot.argtypes = (wintypes.DWORD, wintypes.DWORD)
        kernel.CreateToolhelp32Snapshot.restype = wintypes.HANDLE
        for name in ("Thread32First", "Thread32Next"):
            method = getattr(kernel, name)
            method.argtypes = (wintypes.HANDLE, ctypes.POINTER(_ThreadEntry))
            method.restype = wintypes.BOOL
        kernel.OpenThread.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
        kernel.OpenThread.restype = wintypes.HANDLE
        kernel.ResumeThread.argtypes = (wintypes.HANDLE,)
        kernel.ResumeThread.restype = wintypes.DWORD
        self._kernel = kernel
        self._handle = kernel.CreateJobObjectW(None, None)
        if not self._handle:
            raise _win_error()
        limits = _ExtendedLimits()
        limits.basic.flags = _KILL_ON_CLOSE
        if not kernel.SetInformationJobObject(
            self._handle, _EXTENDED_LIMIT_INFORMATION, ctypes.byref(limits), ctypes.sizeof(limits)
        ):
            error = _win_error()
            self.close()
            raise error

    def assign_and_resume(self, process: subprocess.Popen[bytes]) -> None:
        """Assign before the worker can spawn children, including frozen bootloaders."""
        kernel = self._kernel
        if not kernel.AssignProcessToJobObject(self._handle, int(cast(Any, process)._handle)):
            raise _win_error()
        snapshot = kernel.CreateToolhelp32Snapshot(_SNAP_THREADS, 0)
        if snapshot == ctypes.c_void_p(-1).value:
            raise _win_error()
        try:
            entry = _ThreadEntry()
            entry.size = ctypes.sizeof(entry)
            present = kernel.Thread32First(snapshot, ctypes.byref(entry))
            while present and entry.owner_pid != process.pid:
                present = kernel.Thread32Next(snapshot, ctypes.byref(entry))
            if not present:
                raise RuntimeError("Could not find the suspended worker thread.")
            thread = kernel.OpenThread(_THREAD_SUSPEND_RESUME, False, entry.thread_id)
            if not thread:
                raise _win_error()
            try:
                if kernel.ResumeThread(thread) != 1:
                    raise RuntimeError("Could not safely resume the exercise worker.")
            finally:
                kernel.CloseHandle(thread)
        finally:
            kernel.CloseHandle(snapshot)

    def terminate(self) -> None:
        if not self._kernel.TerminateJobObject(self._handle, 1):
            raise _win_error()

    def close(self) -> None:
        if self._handle:
            handle, self._handle = self._handle, None
            if not self._kernel.CloseHandle(handle):
                raise _win_error()

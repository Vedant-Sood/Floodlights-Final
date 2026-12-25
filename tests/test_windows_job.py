"""Exercise the Windows containment protocol without starting a Windows process."""

from types import SimpleNamespace

import pytest

from floodlight.config import Settings
from floodlight.io import windows_job


class _Function:
    def __init__(self, implementation):
        self.implementation = implementation

    def __call__(self, *args):
        return self.implementation(*args)


def test_job_assigns_before_resuming_and_closes_all_handles(monkeypatch):
    calls = []

    def record(name, value):
        return _Function(lambda *args: calls.append((name, args)) or value)

    def first(snapshot, entry):
        calls.append(("first", (snapshot,)))
        entry._obj.owner_pid = 42
        entry._obj.thread_id = 99
        return 1

    def limits(handle, information_class, value, size):
        calls.append(("limits", (handle,)))
        assert information_class == 9
        assert value._obj.basic.flags == 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        return 1

    api = SimpleNamespace(
        CreateJobObjectW=record("create", 10),
        SetInformationJobObject=_Function(limits),
        AssignProcessToJobObject=record("assign", 1),
        TerminateJobObject=record("terminate", 1),
        CloseHandle=record("close", 1),
        CreateToolhelp32Snapshot=record("snapshot", 11),
        Thread32First=_Function(first),
        Thread32Next=record("next", 0),
        OpenThread=record("open_thread", 12),
        ResumeThread=record("resume", 1),
    )
    monkeypatch.setattr(windows_job.ctypes, "WinDLL", lambda *args, **kwargs: api, raising=False)
    job = windows_job.WindowsJob()
    job.assign_and_resume(SimpleNamespace(_handle=20, pid=42))
    job.terminate()
    job.close()
    names = [name for name, _ in calls]
    assert names.index("limits") < names.index("assign") < names.index("resume")
    assert [args[0] for name, args in calls if name == "close"] == [12, 11, 10]


def test_failed_assignment_kills_suspended_worker_before_input(monkeypatch):
    from floodlight import exercise_supervisor as supervisor

    calls = []

    class Process:
        def poll(self):
            return None

        def kill(self):
            calls.append("kill")

        def wait(self):
            calls.append("wait")

        def communicate(self, **kwargs):
            pytest.fail("Worker must not receive settings after assignment failed")

    class Job:
        def assign_and_resume(self, process):
            calls.append("assign")
            raise RuntimeError("assignment failed")

        def close(self):
            calls.append("close")

    def spawn(command, **kwargs):
        assert kwargs["creationflags"] & windows_job.CREATE_SUSPENDED
        calls.append("spawn")
        return Process()

    monkeypatch.setattr(windows_job, "WindowsJob", Job)
    monkeypatch.setattr(supervisor, "sys", SimpleNamespace(platform="win32"))
    monkeypatch.setattr(supervisor, "worker_command", lambda role: ["fixture"])
    monkeypatch.setattr(
        supervisor,
        "subprocess",
        SimpleNamespace(Popen=spawn, PIPE=-1, CREATE_NEW_PROCESS_GROUP=0x200),
    )
    with pytest.raises(RuntimeError, match="assignment failed"):
        supervisor.run_supervised(Settings(), 1, repeats=False, report=None)
    assert calls == ["spawn", "assign", "kill", "wait", "close"]

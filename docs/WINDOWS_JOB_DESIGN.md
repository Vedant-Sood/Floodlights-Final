# Windows exercise process containment: proposed design

Status: design only. The current implementation creates a suspended process
before assigning it to a job. If the supervisor dies in that interval, a
suspended orphan can remain. Do not treat the current job implementation as
closing this gap.

Microsoft documents `PROC_THREAD_ATTRIBUTE_JOB_LIST` for Windows 10 and later
and Windows Server 2016 and later: job handles supplied through an extended
startup attribute list are assigned to the new process at creation. The value
must remain alive until the attribute list is destroyed. See
[UpdateProcThreadAttribute](https://learn.microsoft.com/en-us/windows/win32/api/processthreadsapi/nf-processthreadsapi-updateprocthreadattribute)
and [Job Objects](https://learn.microsoft.com/en-us/windows/win32/procthread/job-objects).
Nested jobs require Windows 8 or later and can still be restricted by a parent
job. The project needs an explicit supported Windows version policy.

## Proposed fail-closed contract

1. Create a non-inheritable job with KILL_ON_JOB_CLOSE before launching. Prepare
   an inheritable child stdin read handle and only the explicitly intended
   standard handles. Keep the job handle out of the inherited handle list.
2. Initialize an extended startup attribute list with JOB_LIST and a restricted
   HANDLE_LIST. Keep both arrays and the attribute-list storage alive through
   CreateProcessW. Launch with EXTENDED_STARTUPINFO_PRESENT; use Windows command
   line quoting consistent with the fixed worker arguments. Send settings only
   over the pipe, never in the command line.
3. If job creation, attribute setup, pipe setup or CreateProcessW fails, close
   every acquired handle and return failure. Do not fall back to spawning a
   suspended process and assigning it afterward, nor to an uncontained worker.
   Unsupported Windows versions and incompatible enclosing jobs fail closed.
4. After successful creation, close the primary thread handle and child-side
   pipe handles in the parent. Adapt the process handle to bounded settings
   delivery, timeout, exit-code collection and report staging. Close the job on
   success, failure, timeout and cancellation, including after leader exit;
   wait/reap and close the process handle. Never publish a stale report as current.
5. Ensure the frozen PyInstaller bootloader and descendants remain in the job.
   Handle inheritance, pipe EOF and job nesting must be checked on real Windows.
   A job only kills members when the last job handle closes; inherited or
   duplicated handles can defeat this condition. This design does not claim to
   contain deliberate breakaway or creation by unrelated OS services.

## Required verification before integration

- Mocked Win32 boundary tests: successful call order and ownership; each partial
  failure; unsupported attribute and parent-job rejection; no process created
  after preflight failure; no unsafe fallback; no leaked handles; correct quoting
  and private UTF-8 pipe bytes; timeout, cancellation and malformed report.
- Windows 10/11 and supported Server versions, including nested-job runners:
  force supervisor termination immediately during launch and verify no suspended
  orphan; verify worker and grandchild cleanup after success, failure and timeout.
- Run through the installed wheel and frozen one-file entry points, including
  bootloader descendants. Verify exact-head permitted CI before review for main.
  Device, acoustic, release and telemetry gates remain independent.

Python's public subprocess startup interface does not document a job-list
attribute. A dedicated Win32 process launcher therefore needs a careful, reviewed
replacement for Popen's pipe, handle and wait semantics. This Linux environment
cannot validate those semantics. No implementation is proposed as ready or safe
until the Windows tests above pass; no full check or CI was triggered here.

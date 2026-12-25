# Native egress acceptance proposal

This is a review specification, not an authorization to repeat the held
snapshot probe, full check, or equivalent CI. The observed connection's source
and payload remain unknown.

Before any affected testing, an independent reviewer must approve an execution
path that denies external IPv4, IPv6 and DNS at the OS boundary from before
process initialization through shutdown, including native libraries and all
children. Enumerate permitted local IPC explicitly, and fail closed if the
boundary cannot be established. Review Windows and Linux separately; Python
audit hooks alone do not cover native code. Pin and record binaries, model and
dependency hashes, launch configuration and process ancestry. Review upstream
telemetry-free build options and pre-initialization settings for each binary;
do not assume an environment variable or an API call proves no egress.

In a separately authorized controlled verification, use inert generated input
and independently observe attempted and successful network operations at the OS
boundary, including DNS, child processes, startup, normal operation, failure
and shutdown. Confirm the observer itself works using a harmless local control;
record coverage gaps and failures. Do not collect or disclose payloads. A clean
observation applies only to the exact binaries, configuration and covered paths,
not every possible execution. Keep the held checks stopped until this plan and
its execution are explicitly reviewed and authorized without disclosure.

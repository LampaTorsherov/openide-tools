# Architecture

Status: P1 probes passed; P2a native gopls integration authored; first compile failed on legacy trust API, fix awaiting CI/runtime. Kotlin on Java 25; Gradle Kotlin DSL monorepo; independently versioned Go Tools and Remote Tools plugins. Proposed source modules `plugins/go` and `plugins/remote`. Development plugin IDs are `io.github.lampatorsherov.openide.tools.go` and `.remote`; Go version 0.1.0-dev.3; Remote 0.1.0-dev.1. P1 CI success reported; toolchain unchanged. Separate runtime installations, no required mutual dependency.

## Go Tools

Use native platform language/editor, project/SDK, run configuration, test and debug surfaces. gopls supplies semantics, go-codelens-ls augments interface/reference information, Delve supplies DAP. Prefer an existing LSP/DAP implementation rather than rewriting protocols. Native LSP is the leading choice after binary inventory. LSP4IJ is a fallback and a separate DAP candidate. Avoid multiple conflicting clients. Do not finalize dependency strategy until multiple servers, native navigation and DAP are verified.

Resolve toolchain, paths, OS and process context from the project. Prefer NIO/Eel over local File/ProcessBuilder; isolate any experimental platform API. Do not introduce a generic shared runtime before a working vertical slice establishes the contract. Go local must work when Remote Tools is absent.

P2a: use one native project-wide gopls client per eligible root set, lazy start on opening `.go` in a trusted local project. The explicit local executable path is an application preference, never a project-supplied executable. Existing editor/file-type mapping is left untouched for the probe. This is intentionally local-only; the execution-environment contract is not yet fixed. P2b adds the supplementary server after verifying its protocol.

## Remote Tools

Priority feasibility direction: Eel descriptor/provider and NIO/VFS-backed native project integration with remote process execution. Reuse the available agent if independently usable and licensed. SSH and WSL are different connection/bootstrap strategies for target environments. Prefer native split mode instead if the actual open distribution supplies an independently usable backend/frontend stack and it offers a better supported implementation. If platform-native options fail, report the boundary before designing a fallback. Local mirrors are not the product target.

Probe: remote project root, editor/save, externally changed file, real Linux process, native indexing/project model; then terminal/Git/LSP/DAP. Filesystem ownership stays remote. Agent choice, transport, credentials and deployment are gated by API/license evidence. No custom agent or broad IPC framework yet.

## Delivery

Use CI against the exact distribution with vendor checksum verification (pin digest after first acquisition), verified product-info/build, Java 25 and locked dependencies when resolvable. Build both plugin ZIPs independently; include required offline dependency bundle and license notices. Platform presence alone is not proof of public or working API. Unit, compile, package and IDE runtime verification remain separate.

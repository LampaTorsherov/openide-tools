# OpenIDE Tools

Go Tools adds Go project support, editing, builds, tests and debugging to open-source OpenIDE. Remote Tools is a separate experimental plugin. Go Tools works independently.

**[Source-available license](LICENSE.md) · © 2026 Roman Bakaldin.** Noncommercial use and forks are allowed under the same terms at every generation. Selling a fork requires a paid license from Roman Bakaldin for his code and the necessary rights to all retained changes. Anyone may train AI models subject to the Anthropic and Claude exclusion in Section 4. Commercial training remains subject to Section 3.

**Development build** `0.2.0-dev.108` targets OpenIDE 2026.3 `IC-263.7307.200.5` and Java 25. See [acceptance results and limits](docs/STATUS.md) for the tested revision and the [B9 matrix](docs/B9_MATRIX.md) for remaining checks on both products.

**IntelliJ IDEA OSS 263** is the only additional [compatibility target](docs/API_AUDIT.md#jetbrains-platform-263). Verification on a complete distribution and runtime acceptance are still open. Remote projects are outside this build.

## Install

1. Download the `go-tools` artifact from a successful Build for your revision. Extract the plugin ZIP from the artifact.
2. In the pinned IDE, choose **Settings → Plugins → Install Plugin from Disk** and select that inner ZIP. Restart when prompted.
3. Install Go and gopls locally. Check the detected executables in **Settings → Go** or set their paths there. Install Delve separately for local Debug. The plugin never installs it.

## Work with Go

- Open a Go project and inspect its SDK, modules, workspace, dependencies and build environment in **Go Project Structure**. Automatic dependency synchronization follows changes in trusted projects and can be disabled. Go uses its configured proxy, checksum, VCS and toolchain policies.
- Use the existing gopls session for completion, diagnostics, references, documentation, parameter hints and formatting. Go hint categories are in Go settings. Code Vision and Actions on Save use the platform settings.
- Open the affected Go files and choose **Refactor → Preview Go Refactoring…**. Select a range for an extraction or place the caret on a symbol for Rename. Choose an operation returned by gopls, compare each file and apply once. Undo reverses the command. A changed document requires a new preview. The preview handles versioned text edits only. Check native intentions separately for commands. **New → Go Test File** creates a template.
- Use **Settings → Go → Analyzers** for application defaults and **Go Project Structure → Analyzers** for project overrides. Search names and descriptions or filter by **Source** and **State**. Enabled and Disabled use the effective value. Overridden lists individual rules set at the current level.
- Use **Staticcheck** to control the group. Default keeps the server's selection. Inherit uses the application setting. Click **Override** on a row to choose On, Off or Inherit. Individual choices take priority over the group, even when a project inherits an application rule. **From** shows which setting wins. Apply or OK saves your changes.
- Select a row for its description. In a project, reopen the page or click **Refresh** to see severity levels reported for that analyzer during the current gopls session. A rule can report more than one level.
- Open **Settings → Go → gopls** or **Go Project Structure → gopls**. Filter by group, name or description. Select an option and press Enter or double-click. Use **Inherit** to remove one override. **Default** restores an Editor or Inlay hints control. **Reset options** resets the semantic draft at that level, including analyzer overrides. Apply or OK commits it.
- To run diagnostics on save, edit **diagnosticsTrigger** and choose **Save**. Use **diagnosticsDelay** for a duration such as `250ms` and **analysisProgressReporting** to control progress. The **annotations** entries select compiler details when optimization diagnostics are active. Edit lists one entry per line. Semantic token types and modifiers have separate tables of named overrides.
- **Effective JSON** previews the outgoing configuration including build flags. Options omitted from it use server defaults. **Export** shows the current level's portable settings, including individual analyses. Review the JSON before saving it to a new file. **Import** accepts pasted JSON or a local UTF-8 file up to 512 KiB. It validates names and types against the selected gopls and merges matching keys into the draft. Existing unrelated entries survive. Use Cancel to discard changes.
- Build flags, executable paths and process environment stay in Tools, Build and Environment. They are excluded from transfer. Vulnerability scans, their lenses and server file watching cannot be enabled through import. After changing the executable under Tools, use **Refresh** to read its catalog. **Advanced** and project **Environment** still support manual JSON if the catalog is unavailable. Unknown options belong in Advanced and cannot be transferred as validated settings.
- Use the gutter beside a runnable main, test or benchmark. The Run menu creates or reuses a matching configuration. The test tree supports declaration navigation, selected subtests and failed-test reruns. Test settings include a function chooser for observed packages, patterns, count and timeout.
- Open the **Go Modules** context menu on an applicable manifest for explicit maintenance or dependency version changes. Review the selected context before modifying dependencies.
- For `go.mod`, choose **Diagrams → Show Diagram** (default Ctrl+Alt+Shift+U). For `go.work`, choose **Diagrams → Show Workspace Diagram**. Search, zoom, fit, show direct requirements or refresh the diagram. Nodes retain distinct versions. Double-click navigation requires a current matching observation. In workspace mode a member diagram can show the active workspace.

## Check the active Go context

Use **Go Project Structure → Build** for build tags and **Environment** for GOOS, GOARCH and CGO_ENABLED. After Apply, wait for project synchronization. Go determines which files belong to the package. A file outside the active build may remain open in the editor.

For a GOPATH project, open the package directory below a GOPATH src directory. With GO111MODULE set to off, Go Tools lists packages from that project and retains Go's effective toolchain. The GOPATH directory and its src directory are outside the package scan. Module and workspace projects keep their normal resolution path.

Choose individual gopls categories in **Settings → Go → Inlay hints**. Usage and implementation counts have separate Code Vision settings.

## Edit Go code

- Choose **File → New → Go File** for an empty file or a simple application. **Go Test File** adds the test suffix once.
- Choose **File → New → Go Scratch File** for a temporary Go editor under Scratches. It uses the TextMate Go association and stays outside the gopls workspace.
- At the start of a line, after any indentation, type **gofn**, **goif** or **goerr** and press Tab with the default Live Templates keymap. These insert a function, a conditional or an error return. Use **Settings → Editor → Live Templates → Go Tools** to customize them. The snippets do not infer a function's return type.
- To try server postfix completion, turn on **experimentalPostfixCompletions** under Go → gopls if available. Invoke completion after a slice variable followed by a dot. Choose **len!** to wrap it in len or **last!** to access its last element. Check that the slice is nonempty before indexing it.

## Check a package with golangci-lint

1. Open **Settings → Go → golangci-lint**. Leave **Executable** empty for Auto or choose a local binary. Select **Check executable**, then **Enable golangci-lint**. The integration starts disabled. Go Tools never installs a linter or chooses a release for you.
2. Choose **Auto** to follow the CLI’s configuration search from the package directory, **Explicit file** for one absolute path or **No config** to ignore configuration files. Apply the settings. Changing the executable requires a fresh check.
3. In a trusted local Go project, right-click a Go file or package directory in the editor or Project view and choose **Run golangci-lint**. Save pending package changes when prompted. A file selection checks the whole package, including applicable tests.
4. For a whole module choose **Run golangci-lint on Module** on its go.mod, a file or a directory. Select several modules in Project view or use **Run golangci-lint on Workspace…** on an active go.work and select the members. Refresh Go dependencies first if the list is unavailable. Each module runs separately with its own working directory and configuration. The target selector shows the configuration, Go version, workspace and any failures.
5. Search the table or filter by module, file, rule and severity. Filters leave editor markers and Problems unchanged. Double-click or press Enter to navigate. Click a gutter icon to reveal its row. **Lines** marks a line or range. **Report only** means the source or position could not be verified.
6. Editing a checked file or changing its inputs makes the affected results **Stale** and removes their markers. **Rerun** checks the last selection. A successful check replaces results in its scope, including issues that disappeared. **Stop** cancels the current run. Closing the Results tab releases the results and markers.
7. To check packages automatically, enable **Check package after saving Go files** in the same settings page. This is off by default. Saves wait for IDE actions, including formatting and imports. A burst of saves queues one check per package. Packages with unsaved inputs are skipped. Results update without opening the window. A manual check takes priority.
8. Select a current result and choose **Preview Fix…** when available. Review both lines. **Apply and Recheck** changes one saved file, saves it and rechecks its package even when automatic checks are off. Use **Undo** once to revert the edit. Suggestions without a verified single replacement keep their normal navigation.

The executable must support the [required CLI options](docs/API_AUDIT.md#golangci-lint-l1). A missing or replaced executable disables only this integration. Check it again to opt back in. The adapter disables automatic fixes and separate output destinations. Opening a project and committing do not add lint checks. See [result limits](docs/API_AUDIT.md#golangci-lint-l2) and [save and edit safeguards](docs/API_AUDIT.md#golangci-lint-l3).

## Inspect escape analysis

1. In a trusted local Go project, right-click a Go source file in the editor or select one package directory in Project View. Choose **Analyze Go Optimizations**. Save pending package edits when prompted. Select an ordinary build input, since test files and files excluded by build constraints cannot be analyzed individually.
2. **Go Optimizations → Escape** shows the import path, toolchain, target and compiler decisions. The action builds one package with the configured project SDK, build tags and environment. It uses a temporary output and never starts the program or tests. Both libraries and main packages are supported.
3. Filter by file or search the message and flow text. Select a decision to see its explanation. Select a related step and choose **Go to Source**, or double-click the step. Positions in the tables are compiler lines and byte columns. Editor navigation accounts for UTF-8 and CRLF.
4. Use **Stop** to cancel and **Rerun** after edits. Each tab owns its build. **Compiler output** previews up to 65,536 characters locally. Output can include private paths and code. When the SDK produces no structured log, only matching text decisions are available. An empty table does not prove that the program allocates nothing.

**Escapes** describes a value leaving its current scope, **Moved to heap** is an explicit compiler placement decision, and **Parameter leak** can describe a pointer passed through to the result. A single value can appear in several rows. For measured allocations use [Go Profiles](#profile-go-tests-and-benchmarks).

Use a real package directory. Analysis refuses conflicting settings such as -gcflags, -o, -overlay, -trimpath, -modfile and -buildmode. Navigation is limited to verified local package sources. Generated or redirected positions can remain unavailable. [Limits and checks](docs/API_AUDIT.md#opt-o1).

## Inspect inlining

Choose **Inlining** in **Go Optimizations** after running **Analyze Go Optimizations**. Switching views reuses the captured build. Search for a function, decision or reason such as `go:noinline`. The file filter uses the location in the left table. Clear the search to see all decisions for that file.

- **Can inline** and **Cannot inline** describe a declaration. Select a row to inspect the compiler message, cost and budget when reported.
- **Inlined call** marks a specific compiler report at a call site. Only these rows contribute to the filtered call count. **Call refused** requires an explicit compiler diagnostic. Silence leaves the outcome unknown.
- Double-click a call to open its reported position. In the right table, double-click **Declaration** for a unique local match or an **Inline context** row for a related position. The compiler can report several calls at one outer position. Their order alone does not establish nesting.
- Names retain package qualifiers, receiver types and generic arguments as printed. Some printed names are ambiguous. In particular, a value method can look identical to an imported function. In packages with imports these calls retain their call-site navigation but omit uncertain declaration links.

After editing, choose **Rerun** to refresh both views. [Compiler formats and limits](docs/API_AUDIT.md#opt-o2).

## Inspect compiler assembly

1. Run **Analyze Go Optimizations**. Choose **Assembly** to request a separate package-scoped `go build` with `-S`. The plugin compares the selected SDK, target, package files and build settings with the original analysis. Use **Rerun** after changing them.
2. Select a symbol or **Instructions** for the whole package. Search by symbol, instruction, operand, offset or source. **Directives**, **Relocations** and **Data symbols** have separate entries in the same selector. Offsets are relative to the symbol. Relocations show a byte offset and width. The listing contains no live process addresses.
3. Double-click an instruction or choose **Go to Source** to open its verified source line. Place the caret on a line and choose **At caret** to see all matching instructions across symbols. **All lines** clears the line filter. Instructions without a verified location remain visible.
4. To inspect an inlined call, select it in **Inlining** and switch to **Assembly**. Where possible, the view filters by the call line or the local declaration line. Check the symbol column for the containing function. A single line can contribute to multiple functions. The compiler can omit both a separate body and an explicit call.

Switching back to a completed listing reuses the result. **Stop** cancels a pending build. Closing the tab discards its analysis. See [limits and mapping](docs/API_AUDIT.md#opt-o3).

## Trace Go execution

1. In a trusted local Go project, select **Go Test** for one package or selected test files. Choose Test or Benchmark and start **Trace Go**. Remove conflicting output and profiling flags from Go flags, test arguments and `GOFLAGS`. Recursive package sets, shards and active fuzzing are excluded.
2. For a runnable **Go Build**, use **Modify options → Go Tracing → Application trace flag**. Enter the flag your program already supports, such as `-record`. Trace Go supplies `-record=<private path>` as one argument. The application must start and stop `runtime/trace` and close its file before exit. Ordinary Run leaves the arguments alone.
3. Open an existing local file with **Run → Import Go Trace…**. The selected Go SDK decodes a temporary copy in the background. **Go Trace** opens the timeline. Choose **Summary** for elapsed nanoseconds and counts by event kind. A failing test can still produce a readable trace.
4. Choose **Save trace…** before closing the tab. It writes the original bytes to a new file, even if the SDK cannot read them. Input is limited to 16 MiB. Keep traces private as they can contain source paths and application messages. Readable recordings are also copied into project history.

### Explore a trace

- Read time from the first SDK sync. P rows show logical processor states. G rows show goroutines. GC, stop-the-world pauses, tasks and regions have separate rows. A question mark marks an unknown boundary. These intervals have no reported duration.
- Click a span for its start, duration and any wait reason. Left and Right step through the same row, including events too short to distinguish at the current scale. Up and Down switch lanes at the same time or the nearest interval. Drag across time or use **Shift+Left** and **Shift+Right** to measure a range. A plain arrow clears the measurement. Press **+** to zoom to the range, **−** to zoom out and **0** to fit the recording. Tab leaves the chart.
- Enter the goroutine number in **G** and press Enter. Clear the field and press Enter for all rows. Select a state such as **Waiting** to isolate waits. For a wakeup, the row identifies the target goroutine and the details identify the initiator when known.
- Choose a frame in the bottom selector and click **Go to Source**, or press Enter with the timeline focused. When the target and event stacks match, the selector lists them once. Source paths must resolve uniquely in the current Go model. Unsaved edits and known newer files block navigation. Trace files contain no source digest, so an exact revision cannot be guaranteed.

### Profile a trace

In **Go Trace → Profile…**, choose a kind. The selected Go SDK processes the **entire recording**, including events outside the visible range and filters. A selection on the timeline only measures elapsed time.

| Kind | What contributes to the profile |
|---|---|
| Network wait (`net`) | Time waiting for network I/O |
| Synchronization wait (`sync`) | Blocking on channels, select and synchronization primitives |
| System calls (`syscall`) | Time in system calls |
| Scheduler latency (`sched`) | Time runnable before execution |

**Go Profiles** opens with delay in nanoseconds. Switch to contention counts or use Hot Spots, Call Tree, Flame Graph and Summary. A valid profile can have zero samples. Concurrent waits can add up to more than the elapsed time. The short ID in the tab links the profile to its trace. **Save pprof…** exports the SDK bytes. The link and profile kind belong to IDE history and are not embedded into the exported file. Reimporting a standalone pprof cannot establish its origin.

### Manage traces

**Run → Go Trace History** lists IDE copies for the trusted project. **Open** decodes a copy using the current SDK. **Export** writes the original bytes to a new file without needing an SDK. **Delete** asks for confirmation and removes only the selected IDE copy. It leaves the original file, open tabs and derived profiles intact.

History holds 32 recordings or 128 MiB of trace data per project, separate from profile history. No automatic eviction occurs. If history is full or unavailable, use **Save trace…** before closing the tab. Unreadable inputs remain available only in the tab. Clearing IDE system data can erase both histories.

## Profile Go tests and benchmarks

1. In a trusted local Go project, create or select a **Go Test** configuration. Choose **Package** with one explicit target (for example `.`) or **Files** from one package. Select Test or Benchmark and set the pattern. Directory, recursive patterns, multi-package reruns and active fuzzing are excluded.
2. CPU is the default. To choose another profile, use **Modify options → Go Profiling → Profile type**. Choose memory and allocations, blocking or mutex contention. Launch **Profile Go** from the Run actions. Ordinary Run, Debug and Coverage keep their own behavior.
3. See **Go Profiles** for a tab per result. Use the first selector to switch views and the second to choose a metric. **Summary** shows all recorded totals in their original units. A short CPU run can have zero samples. Try a longer benchmark. Use **Save pprof…** to write the original bytes to a new file. Closing a tab leaves its history copy available.
4. Use **Run → Import Go pprof Profile…** for local gzip or raw binary pprof, including a goroutine snapshot written with debug level 0. Input is limited to 32 MiB and decoded data to 64 MiB with additional structural limits. Source paths and labels in profiles may be private.

Go Tools stages the binary and profile separately from configured output. Remove conflicting profiling, output or trace flags from the configuration and GOFLAGS. The test tree and exit code remain visible. A valid profile from a failing test is marked with its exit code. Closing a result releases its views.

### Explore a Go profile

- **Hot Spots** lists functions. Click a heading to sort. Flat is the weight attributed directly to a function. Cum includes callees, counting each sample once for that function even during recursion.
- **Call Tree** follows callers down to their callees. Expand a row to distinguish recursive calls, inline frames and different paths to the same function.
- **Flame Graph** shows callers below callees. Wider rectangles represent heavier stacks. Select a frame, then choose **Zoom to selection**, **Zoom out** or **Reset**. With the graph focused, use Up for the first callee, Down for the caller and Left or Right for adjacent frames at the same depth. Read the selected costs in the footer. Press **+** to zoom to the selection, **−** for its parent or **0** to reset. Tab leaves the graph. Signed profiles use absolute sample weights for widths and percentage denominators.
- For memory profiles choose alloc_space or alloc_objects for allocations, inuse_space or inuse_objects for live heap. Block and mutex profiles distinguish delay from event count. CPU and goroutine profiles retain their native units.

Select a function or frame and use **Go to Source** or Enter. Double-click also works in Hot Spots and Flame Graph. The preferred line comes from the heaviest direct sample, with a caller line or function start as fallback. Go Tools checks current project and dependency paths and absolute paths in the active Go SDK. Missing, ambiguous, unsaved or detectably newer files cannot be opened through a profile. A matching path and timestamp cannot establish that the source is identical to the profiled build.

### Profile a Go application

Select a runnable **Go Build** configuration for one package or a set of main package files. Under **Modify options → Go Profiling**, enter the application's own output flag, for example `-cpuprofile`. Use **Profile Go**. The executor prepends one `-flag=<private path>` argument to the program and reads binary pprof when it exits. Keep the same flag out of Program arguments. The configured build output stays untouched.

The application must already support this flag and finish writing its profile before exit. A plain Go binary has no built-in pprof output flag. Go Tools does not inject code, connect to HTTP endpoints or attach to a running process. For other writers, import their completed pprof file.

### Manage and compare profiles

**Run → Go Profile History** lists local captures and imports for the current trusted project. Use **Refresh** to reload, **Open** to inspect a copy, **Export** to write the original bytes to a new file, and **Delete** to remove only the history copy. Open tabs and the imported source file remain available.

Choose a row, **Set baseline**, select a second row and choose **Compare**. Select a metric shared by name and unit. For a trace profile, choose another trace profile of the same kind. Ordinary pprof imports and trace-derived entries cannot be compared to one another. The table shows flat and cumulative costs by function name with the baseline subtracted from the current values. Missing functions count as zero. Compare like workloads and sample periods. Totals are raw and the tool cannot infer equivalent workloads or distinguish two identically named functions from different builds.

Each completed profile is copied under the IDE system directory, including paths, labels and any sensitive data in the original profile. History holds up to 32 entries and 128 MiB of profile data per project. If full or unavailable, the new result stays in its tab with a warning. Save it before closing. Delete unwanted entries explicitly. Clearing the IDE system directory can remove history.

## Go source and test actions

- Choose **Switch Go Test / Source** in the editor to open the only active counterpart or choose among files in the current Go package. The matching stem appears first.
- Use the gutter for tests, benchmarks and executable examples identified by gopls. If no Example marker appears, use **Go Test → Package** with the exact pattern, such as `^Example_b8$`.
- In a trusted local project place the caret on a standalone `//go:generate` line and choose **Run Go Generate Directive…**. Check the file and command before confirming. Go can execute arbitrary project code. Duplicated lines, aliases, computed executable names and symlinks need a separate review in Go Tool. Opening the file never starts this action.

## Run Go with Coverage

- Select a Go Test or runnable Go Build configuration and choose **Run with Coverage** in Run or the Run widget. The gutter, editor and Project View also offer coverage actions. The console reports covered statements and the total for this execution. The active report is available in the editor, Project View and Coverage window. Each run with a usable profile adds a report to the project history.
- **Go Test** accepts Package, Directory or Files. Directory runs recursive tests and separates known member modules. Files includes active Go package sources and only the selected `_test.go` files in one directory. Select helper test files too, or use Package for the complete package. Run and Debug use the same file selection. The SM tree retains subtests and failed-test reruns.
- For **Fuzz**, choose a function name or one case such as `FuzzRead/seed#0`. Coverage replays corpus inputs. Use Run for mutation. For **Benchmark**, the usual pattern and Include tests setting apply.
- Set build tags and Race Detector in project settings. Auto uses `atomic` with race and `set` otherwise. Specify `-coverpkg=./a,./b` once in Go flags or GOFLAGS. Remove conflicting coverage flags, `-outputdir`, `-overlay` and `-n`. Go Build requires Go 1.20+ and a runnable host target.
- Coverage leaves configured output files untouched. An interrupted or failed run may produce partial or missing data. Only compatible, complete profiles contribute to a combined result.

### Read the active report

- Click a coverage stripe in the gutter to see how many Go blocks on the line ran. A line with both covered and missed blocks is Partial. Counts appear per block only for count and atomic profiles. The native popup includes Hide Coverage and Edit Coverage Colors.
- Use **Previous Uncovered Go Block** and **Next Uncovered Go Block** from the editor menu or Coverage toolbar. They visit individual offsets, including multiple misses on one line, and wrap across files.
- In **Coverage**, sort by statements, search, flatten packages or hide fully covered rows. Enable **Navigate with Single Click** and **Always Select Opened Element** to follow the selection. Function and method rows depend on the running gopls session. File totals remain available if symbol requests time out.
- Project View displays the statement percentage and fraction. Package directories can also show a separate package figure when subdirectories affect the total. The module manifest shows the module total. Enable the platform option to show coverage in Project View.
- The view checks project sources against the run or import snapshot. Editing a measured file removes its old data. Rerun to measure it again. Closing the Coverage tab clears the active decorations. To display saved results again, use **Run → Manage Coverage Reports** (Ctrl+Alt+F6).

### Manage Go coverage

- Open **Settings → Go → Coverage** to set Auto, Set, Count or Atomic. With `-race` use Auto or Atomic. Choose Go defaults, a single current package, the module, active workspace or comma-separated custom `-coverpkg` patterns. The scope controls instrumentation of reachable packages. It does not launch additional tests. When passing `-coverpkg` manually, leave scope at the default. Override mode and scope under **Modify options → Go Coverage** in a Go Test or Go Build configuration. Remove the option to inherit defaults again.
- Exclude generated files or enter semicolon-separated filename and module-relative globs such as `*.pb.go;mock/*.go`. The defaults include all measured project files. High starts at 80% and Low means below 50%. Filters and levels affect presentation only. The console, exports and comparisons retain the full measured scope.
- Under **Build, Execution, Deployment → Coverage**, choose ask, ignore, replace or add, and whether to activate the Coverage window. Use **Show Selected** to combine compatible runs. **No Coverage** hides the view. **Remove** forgets a report while preserving the saved file. History survives reopening a project as long as its workspace metadata and IDE system files remain available.
- Use **Run → Go Coverage Reports** or the Go Coverage toolbar to import a profile or a `GOCOVERDIR` directory. Refresh the Go package model first if necessary. Relative source names use the project base. Imported results are marked unverified because Go profiles contain no source revision. They can be displayed individually and exported in original form. **Delete Go Coverage Report from Disk** asks for confirmation and removes only the IDE copy.
- **Export Original Go Profile** preserves the exact bytes for a selected run or shard. For a raw directory the original text is the output of `go tool covdata textfmt`. Export the active compatible selection as a combined profile with local absolute paths or as HTML from `go tool cover`. Choose a new destination file.
- **Compare Go Coverage Runs** shows the change in percentage points and navigates to newly missed blocks. Comparison requires the same measured files, source revisions, counter mode and block layout. Stale, partial and unverified reports cannot be compared or combined.

## Debug Go with Delve

- In a trusted local project choose **Debug** beside main, a test or a benchmark, or use the standard Debug executor on a runnable Go Build or single-package Go Test configuration. Check **Settings → Go → Optional tools — Delve**. The local run override takes precedence over project and application settings. A missing or invalid tool fails Debug without blocking Run, tests or gopls.
- Debug uses a fresh temporary binary with optimizations and inlining disabled. It leaves the configured output untouched. Choose Package for all test files or Files for an explicit selection including any test helpers. Recursive directory tests, multi-package patterns, failed-test shards, fuzz mutation, build-only and Go Tool configurations use Run. Remove conflicting `-gcflags` and symbol stripping flags before debugging.
- Set Go line breakpoints and conditions in the editor. Use the Debug window for goroutines, frames, scopes, watches, expression evaluation, stepping, Run to Cursor, Pause, Resume and Stop. Test Debug uses the debugger console. Use ordinary Run for the SM test tree.
- **Run → Debug Go Binary or Attach…** opens a session-only form for a precompiled executable, core dump, local PID or an existing headless Delve server reached through a trusted loopback port. Use **Add mapping** for each local source root and its corresponding build or remote prefix. Create a secure tunnel separately for remote hosts. Use a multi-client server if the target must survive disconnection. A single-client server can terminate the program it launched. A paused multi-client target can remain paused.

### Debugger controls

- **pprof labels** in the debugger settings accepts comma-separated keys, or * alone for every key. Leave it blank to keep labels off. Delve may expose sensitive values in goroutine names. Changes apply on the next launch or attach.
- In **Settings → Go → Tools → Debugger**, choose Stop on entry, package globals, system goroutine filtering, registers, stack depth and the string byte limit. Changes take effect in the next session. Globals can make expanding scopes slower.
- For local executable and test launches, type a line in the Debug console and press Enter. This uses a pipe. Programs that require a terminal may behave differently. Attach leaves the process's existing input alone.
- When paused, hover over a Go name or a selector such as `request.ID` in the selected frame's source. Automatic selection excludes calls and indexing. Use Evaluate for longer expressions. With inline values enabled in the IDE, expand **Locals** to show matching locals on the paused line of a saved file. Source edits can invalidate the positions.
- In a **Go Test** configuration select **Package → Fuzz**. Set Pattern to a function name such as `FuzzRead` or a single case such as `FuzzRead/seed#0` or `FuzzRead/abc123`. **Debug** replays the seed corpus or selected input in the test binary. It ignores fuzz duration and starts no mutation workers. Use **Run** for generated cases. Broad fuzz patterns are unavailable in Debug.

### Attach and source paths

Choose **Run → Debug Go Binary or Attach…**. For a local process, enter its PID or use **Choose…** to search a snapshot by executable name or PID. Confirm the intended target before attaching. For headless Delve, enter the local end of a trusted tunnel to an existing target. No local dlv is required for this mode. Select **Stop on entry** to inspect before continuing. At an early program stop Go may have no stack yet. Set a breakpoint and resume.

Mappings are session-only. Add up to 16 pairs, with the most specific prefixes first on both sides. For example, map `C:\work\app` to `/src/app`. Use the exact prefix recorded in the binary, including a module prefix for a trimmed build. A dropped connection is never retried automatically. Check the server state before reconnecting.

### Advanced breakpoints and Set Value

- In **View Breakpoints**, use **+ → Go Function Breakpoints** for a name such as `main.worker`, or **+ → Go Instruction Breakpoints** for a decimal or hexadecimal address. Both accept conditions. Recheck persisted addresses after rebuilding or restarting a relocated binary.
- Toggle **Go Unrecovered Panic** and **Go Runtime Fatal Throw** independently in the same dialog. Both start enabled. Pause first to change filters immediately. Changes made while running take effect at the next suspension.
- While suspended, select a goroutine and frame, then **Run → Go Data Breakpoints…**. Enter an addressable expression such as `counter` and choose the access mode. Uncheck an existing item to remove it. The action requires an unmuted session and adapter support. Delve 1.27.2 advertises data breakpoints on Linux amd64 and omits them on Windows amd64. Hardware slots, value size, stack lifetime and allowed access modes depend on the target. For a stack local, use Write. Pause before changing Mute for active data breakpoints.
- In **Variables**, choose **Set Value** on a child, e.g. enter `60` for an integer. Delve checks the value and can reject unsupported assignments. String assignment can run code in the target. Scope headers and the root result of Evaluate have no assignable parent. Check the console for breakpoint errors.

### Registers, memory and disassembly

- While paused, select a frame and expand **Variables → Registers**. Values depend on the target architecture and the frame Delve can reconstruct.
- Expand **Memory** under a string or slice with a Delve memory reference. Each page shows up to 256 bytes in hex and ASCII. Expand the continuation for more. Only the range supplied by Delve is available. Register and memory rows are read-only.
- Choose **Run → Go Disassembly…** to see the selected frame's instruction pointer, machine bytes, instructions and source lines. Use **Previous**, **Next**, **Current PC** or enter an instruction address in decimal or hex. The action requires disassembly support and a frame with a PC.

### Inspect a core dump

Choose **Run → Debug Go Binary or Attach… → Core dump**. Select the matching executable with debug symbols and the trusted local dump. Supply source mapping if the binary was built at another path. The local Delve installation must support the dump format and target. The executable stays on disk and is never started. Select a goroutine and frame to inspect the snapshot. Watches can read expressions. Execution control, breakpoint installation, assignment and Delve commands are blocked. **Stop** closes the session. Dumps can contain secrets. Keep them out of the project and acceptance artifacts.

## Development

- [Handoff](docs/HANDOFF.md), [current plan](docs/PLAN.md) and [status](docs/STATUS.md)
- [Requirements](docs/REQUIREMENTS.md), [architecture](docs/ARCHITECTURE.md), [API contracts](docs/API.md) and [platform audit](docs/API_AUDIT.md)
- [Build and acceptance](docs/SMOKE_TEST.md), [runner](tools/acceptance/README.md) and [repository rules](AGENTS.md)
- [Changelog](CHANGELOG.md) and [historical records](docs/history/README.md)

Build and Host run on push and PR. Native and GUI workflows are manual. Release and merge require owner approval.

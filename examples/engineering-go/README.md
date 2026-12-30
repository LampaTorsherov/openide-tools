# Go editor and test fixture

Open this directory as a trusted Go project. It has no external module dependencies. Use the installed Go Tools plugin with local Go and gopls.

- In `probe.go`, navigate from `ProbeGreeter` to `ProbeEnglish` and `*ProbePointer`, then back to the interface.
- Find usages of `ProbeSay`. Inspect the two calls in `probe.go` and the calls in both subtests and the benchmark in `probe_test.go`. Verify file and offset for each result.
- Enable gofumpt in the Go editor settings and reformat `ProbeSpacing`. Check that the empty lines at the block edges disappear. Undo restores the input.
- Run `TestProbe` and inspect the `value` and `pointer` children. Run `BenchmarkProbe` separately.

See the [Go Tools guide](../../README.md#work-with-go) and [acceptance procedure](../../docs/SMOKE_TEST.md).

# Go navigation fixture

Open this directory as its own trusted Go project. It uses only the standard library.

- Navigate from either call of `Say` to the declaration. Find usages and check both call sites.
- In `main`, enter `g.Gr` on a new line and request completion. Look for `Greet`, then discard the temporary line.
- Replace one call with `Say(123)`, check the diagnostic and undo the edit.
- Navigate from `Greeter` or `Greet` to the implementation on `English`. Check documentation on `fmt.Println`.
- Run the original program and check for two lines containing `hello`.

See the [Go Tools guide](../../README.md#work-with-go).

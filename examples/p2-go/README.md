# Local Go probe fixture

Open this directory as its own project. Standard library only, no external module dependencies.

- Ctrl-click `Say` in `main` and verify navigation to its declaration.
- Ask for usages of `Say`: expect two calls.
- In `main`, type `g.Gr` on a new line and request completion; expect `Greet`.
- Temporarily replace `Say(g)` with `Say(123)` and check diagnostics, then undo.
- Try implementation navigation from `Greeter` or `Greet` to `English`.
- Try formatting and hover on `fmt.Println`. Record unavailable features rather than assuming success.

CodeLens supplement is not part of P2a. No build/debug actions expected.

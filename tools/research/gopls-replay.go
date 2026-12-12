// Standalone, standard-library-only research executable. Run only on a disposable go-dev36-acceptance fixture.
package main

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"time"
)

const limit = 8 << 20

type obj = map[string]any

type message struct {
	ID     json.RawMessage `json:"id"`
	Method string          `json:"method"`
	Params json.RawMessage `json:"params"`
	Result json.RawMessage `json:"result"`
	Error  json.RawMessage `json:"error"`
}

func readMessage(r *bufio.Reader) (message, error) {
	n := -1
	for i := 0; i < 32; i++ {
		raw, err := r.ReadSlice('\n')
		line := string(raw)
		if err != nil {
			return message{}, err
		}
		if len(line) > 1024 {
			return message{}, errors.New("oversized header")
		}
		line = strings.TrimSpace(line)
		if line == "" {
			if n < 0 || n > limit {
				return message{}, errors.New("invalid frame size")
			}
			b := make([]byte, n)
			if _, err = io.ReadFull(r, b); err != nil {
				return message{}, err
			}
			var m message
			err = json.Unmarshal(b, &m)
			return m, err
		}
		if k, v, ok := strings.Cut(line, ":"); ok && strings.EqualFold(k, "Content-Length") {
			n, err = strconv.Atoi(strings.TrimSpace(v))
			if err != nil {
				return message{}, err
			}
		}
	}
	return message{}, errors.New("too many headers")
}
func writeMessage(w io.Writer, m obj) error {
	m["jsonrpc"] = "2.0"
	b, err := json.Marshal(m)
	if err != nil {
		return err
	}
	if _, err = fmt.Fprintf(w, "Content-Length: %d\r\n\r\n", len(b)); err != nil {
		return err
	}
	_, err = w.Write(b)
	return err
}
func uri(p string) string {
	s := filepath.ToSlash(p)
	if runtime.GOOS == "windows" && len(s) >= 2 && s[1] == ':' {
		s = "/" + s
	}
	return (&url.URL{Scheme: "file", Path: s}).String()
}
func safeURI(raw, fixture string) string {
	u, e := url.Parse(raw)
	if e != nil || u.Scheme != "file" {
		return "invalid-or-nonfile"
	}
	p := u.Path
	if runtime.GOOS == "windows" && len(p) >= 3 && p[0] == '/' && p[2] == ':' {
		p = p[1:]
	}
	p = filepath.FromSlash(p)
	if !filepath.IsAbs(p) {
		return "drive-relative-or-nonabsolute"
	}
	rel, e := filepath.Rel(fixture, p)
	if e != nil || rel == ".." || strings.HasPrefix(rel, ".."+string(filepath.Separator)) {
		return "absolute-outside-fixture"
	}
	// Fixed names only; fixture paths are not printed as user absolute paths.
	switch filepath.ToSlash(rel) {
	case ".", "project", "project/a", "project/b", "outside", "outside/outside.go", "project/go.work":
		return filepath.ToSlash(rel)
	}
	return "absolute-fixture-other"
}

var rootRE = regexp.MustCompile(`root_dir="([^"\r\n]+)"`)
var dirRE = regexp.MustCompile(`directory=([^\r\n]+)`)
var pkgsRE = regexp.MustCompile(`packages=([0-9]+)`)
var viewRE = regexp.MustCompile(`view_id="([0-9]+)"`)
var loadRE = regexp.MustCompile(`go/packages\.Load #[0-9]+`)

func reportLog(raw, fixture string) {
	if match := rootRE.FindStringSubmatch(raw); len(match) == 2 {
		fmt.Printf("  view root=%s\n", safeURI(match[1], fixture))
	}
	if loadRE.MatchString(raw) {
		id, packages, dir := "?", "?", "?"
		if m := viewRE.FindStringSubmatch(raw); len(m) == 2 {
			id = m[1]
		}
		if m := pkgsRE.FindStringSubmatch(raw); len(m) == 2 {
			packages = m[1]
		}
		if m := dirRE.FindStringSubmatch(raw); len(m) == 2 {
			dir = safeURI(uri(strings.TrimSpace(m[1])), fixture)
		}
		fmt.Printf("  package-load view=%s dir=%s packages=%s driveRelativeQuery=%t\n", id, dir, packages, regexp.MustCompile(`\b[A-Za-z]:[^/\\\s]`).MatchString(strings.Join(regexp.MustCompile(`query=[^\r\n]+`).FindAllString(raw, -1), " ")))
	}
}

func replay(fixture, gopls, cwd string, folders []string) error {
	ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, gopls, "serve")
	cmd.Dir = cwd
	cmd.Env = append(cmd.Environ(), "GOENV=off", "GONOPROXY=none", "GOPRIVATE=", "GOVCS=*:off", "GOINSECURE=", "GOFLAGS=", "GOTELEMETRY=off")
	cmd.Stderr = io.Discard
	// Preserve the supplied fixture environment; no network discovery/installation.
	// Caller's env.cmd sets a local file proxy. Require explicit fixture GOWORK auto.
	in, e := cmd.StdinPipe()
	if e != nil {
		return e
	}
	out, e := cmd.StdoutPipe()
	if e != nil {
		return e
	}
	if e = cmd.Start(); e != nil {
		return errors.New("cannot start gopls")
	}
	defer func() {
		_ = in.Close()
		if cmd.Process != nil {
			_ = cmd.Process.Kill()
		}
		_ = cmd.Wait()
	}()
	msgs := make(chan message, 32)
	fail := make(chan error, 1)
	go func() {
		r := bufio.NewReader(out)
		for {
			m, e := readMessage(r)
			if e != nil {
				fail <- e
				return
			}
			select {
			case msgs <- m:
			case <-ctx.Done():
				return
			}
		}
	}()
	send := func(m obj) error { return writeMessage(in, m) }
	ws := []obj{}
	for _, p := range folders {
		ws = append(ws, obj{"uri": uri(p), "name": filepath.Base(p)})
	}
	settings := obj{"semanticTokens": true, "verboseOutput": true, "telemetryPrompt": false}
	var rootURI, rootPath any
	if len(folders) == 1 {
		rootURI = uri(folders[0])
		rootPath = folders[0]
	}
	if e = send(obj{"id": 1, "method": "initialize", "params": obj{"processId": os.Getpid(), "rootUri": rootURI, "rootPath": rootPath, "workspaceFolders": ws, "initializationOptions": settings, "capabilities": obj{"workspace": obj{"workspaceFolders": true, "configuration": true}}}}); e != nil {
		return e
	}
	logBudget := 400
	request := func(id string) (message, error) {
		for {
			select {
			case <-ctx.Done():
				return message{}, ctx.Err()
			case e := <-fail:
				return message{}, e
			case m := <-msgs:
				if m.Method == "window/logMessage" && logBudget > 0 {
					logBudget--
					var p struct{ Message string }
					if json.Unmarshal(m.Params, &p) == nil {
						reportLog(p.Message, fixture)
					}
				}
				if m.Method == "textDocument/publishDiagnostics" && logBudget > 0 {
					logBudget--
					var p struct {
						URI         string
						Diagnostics []json.RawMessage
					}
					if json.Unmarshal(m.Params, &p) == nil {
						fmt.Printf("  diagnostics file=%s count=%d\n", safeURI(p.URI, fixture), len(p.Diagnostics))
					}
				}
				if len(m.ID) > 0 && m.Method != "" {
					var result any
					switch m.Method {
					case "workspace/configuration":
						var p struct{ Items []struct{ Section string } }
						_ = json.Unmarshal(m.Params, &p)
						xs := make([]any, len(p.Items))
						for i, item := range p.Items {
							if item.Section == "gopls" || item.Section == "" {
								xs[i] = settings
							} else {
								xs[i] = obj{}
							}
						}
						result = xs
					case "workspace/workspaceFolders":
						result = ws
					case "workspace/applyEdit":
						result = obj{"applied": false}
					default:
						result = nil
					}
					if e := send(obj{"id": m.ID, "result": result}); e != nil {
						return message{}, e
					}
				}
				if m.Method == "" && string(m.ID) == id {
					return m, nil
				}
			}
		}
	}
	if m, e := request("1"); e != nil || len(m.Error) > 0 {
		return errors.New("initialize failed or timed out")
	}
	if e = send(obj{"method": "initialized", "params": obj{}}); e != nil {
		return e
	}
	outside := filepath.Join(fixture, "outside", "outside.go")
	b, e := os.ReadFile(outside)
	if e != nil || len(b) > 65536 {
		return errors.New("missing or oversized fixture outside.go")
	}
	if e = send(obj{"method": "textDocument/didOpen", "params": obj{"textDocument": obj{"uri": uri(outside), "languageId": "go", "version": 1, "text": string(b)}}}); e != nil {
		return e
	}
	// An actual request, not timed polling; ask for symbols then hover on the known package declaration.
	if e = send(obj{"id": 2, "method": "textDocument/documentSymbol", "params": obj{"textDocument": obj{"uri": uri(outside)}}}); e != nil {
		return e
	}
	if m, e := request("2"); e != nil {
		return errors.New("symbol request failed or timed out")
	} else {
		fmt.Printf("  outside documentSymbol success=%t nonempty=%t\n", len(m.Error) == 0, len(m.Result) > 0 && !bytes.Equal(m.Result, []byte("null")) && !bytes.Equal(m.Result, []byte("[]")))
	}
	// Request hover on Value at a known fixture offset.
	if e = send(obj{"id": 3, "method": "textDocument/hover", "params": obj{"textDocument": obj{"uri": uri(outside)}, "position": obj{"line": 2, "character": 6}}}); e != nil {
		return e
	}
	if m, e := request("3"); e != nil {
		return errors.New("hover request failed or timed out")
	} else {
		fmt.Printf("  outside hover success=%t nonnull=%t\n", len(m.Error) == 0, len(m.Result) > 0 && !bytes.Equal(m.Result, []byte("null")))
	}
	app := filepath.Join(fixture, "project", "a", "main.go")
	if ab, err := os.ReadFile(app); err == nil && len(ab) <= 65536 {
		for line, text := range strings.Split(string(ab), "\n") {
			column := strings.Index(text, "outside.Value")
			if column < 0 {
				continue
			}
			// Fixture prefix is ASCII; UTF-16 offsets are identical for this specific line.
			if e = send(obj{"method": "textDocument/didOpen", "params": obj{"textDocument": obj{"uri": uri(app), "languageId": "go", "version": 1, "text": string(ab)}}}); e != nil {
				return e
			}
			if e = send(obj{"id": 5, "method": "textDocument/definition", "params": obj{"textDocument": obj{"uri": uri(app)}, "position": obj{"line": line, "character": column + 8}}}); e != nil {
				return e
			}
			m, err := request("5")
			if err != nil {
				return errors.New("definition request failed or timed out")
			}
			var locations []struct {
				URI       string
				TargetURI string
			}
			if json.Unmarshal(m.Result, &locations) != nil {
				var one struct {
					URI       string
					TargetURI string
				}
				if json.Unmarshal(m.Result, &one) == nil {
					locations = append(locations, one)
				}
			}
			matches := false
			for _, l := range locations {
				if safeURI(l.URI, fixture) == "outside/outside.go" || safeURI(l.TargetURI, fixture) == "outside/outside.go" {
					matches = true
				}
			}
			fmt.Printf("  A -> outside definition success=%t matchesFixture=%t\n", len(m.Error) == 0, matches)
			break
		}
	}
	if e = send(obj{"id": 4, "method": "shutdown", "params": nil}); e != nil {
		return e
	}
	if _, e = request("4"); e != nil {
		return errors.New("shutdown failed or timed out")
	}
	_ = send(obj{"method": "exit", "params": nil})
	return nil
}

func main() {
	fixtureArg := flag.String("fixture", ".", "root of go-dev36-acceptance fixture")
	goplsArg := flag.String("gopls", "gopls", "installed gopls executable")
	flag.Parse()
	fixture, e := filepath.Abs(*fixtureArg)
	if e != nil {
		panic("invalid fixture path")
	}
	for _, p := range []string{"project/go.work", "project/a/go.mod", "project/b/go.mod", "outside/go.mod", "outside/outside.go"} {
		if s, e := os.Stat(filepath.Join(fixture, filepath.FromSlash(p))); e != nil || !s.Mode().IsRegular() {
			fmt.Fprintln(os.Stderr, "fixture missing required file:", p)
			os.Exit(2)
		}
	}
	if os.Getenv("GOWORK") != "" && os.Getenv("GOWORK") != "auto" {
		fmt.Fprintln(os.Stderr, "use unset or auto GOWORK for replay")
		os.Exit(2)
	}
	// Require local fixture proxy (or explicitly offline) so replay cannot unexpectedly fetch online.
	proxy := os.Getenv("GOPROXY")
	if proxy != "off" && (!strings.HasPrefix(proxy, "file:///") || strings.ContainsAny(proxy, ",|")) {
		fmt.Fprintln(os.Stderr, "set GOPROXY to fixture file proxy or off")
		os.Exit(2)
	}
	if os.Getenv("GOTOOLCHAIN") != "local" || os.Getenv("GOSUMDB") != "off" {
		fmt.Fprintln(os.Stderr, "set GOTOOLCHAIN=local and GOSUMDB=off for fixture replay")
		os.Exit(2)
	}
	gopls, e := exec.LookPath(*goplsArg)
	if e != nil {
		fmt.Fprintln(os.Stderr, "installed gopls not found")
		os.Exit(2)
	}
	gopls, e = filepath.Abs(gopls)
	if e != nil {
		os.Exit(2)
	}
	project := filepath.Join(fixture, "project")
	a := filepath.Join(project, "a")
	b := filepath.Join(project, "b")
	outside := filepath.Join(fixture, "outside")
	fmt.Printf("host=%s/%s\n", runtime.GOOS, runtime.GOARCH)
	if runtime.GOOS == "windows" {
		r := filepath.VolumeName(project) + string(filepath.Separator)
		trim := strings.TrimRight(r, string(filepath.Separator))
		next, _ := filepath.Split(trim)
		q := filepath.Join(trim, "go.work")
		_, err := os.Stat(q)
		fmt.Printf("drive root trimmed absolute=%t splitParentEmpty=%t joinedManifestAbsolute=%t existsAtCallerCwd=%t\n", filepath.IsAbs(trim), next == "", filepath.IsAbs(q), err == nil)
	}
	scenarios := []struct {
		name, cwd string
		folders   []string
	}{{"members/project-cwd", project, []string{a, b, outside}}, {"members/neutral-cwd", fixture, []string{a, b, outside}}, {"workspace/project-cwd", project, []string{project}}}
	failures := 0
	for _, s := range scenarios {
		fmt.Println(s.name)
		if e := replay(fixture, gopls, s.cwd, s.folders); e != nil {
			fmt.Printf("  INCONCLUSIVE: %T\n", e)
			failures++
		}
	}
	if failures > 0 {
		os.Exit(1)
	}
}

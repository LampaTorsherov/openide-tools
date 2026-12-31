"""Native navigation and hierarchies in one offline project. All editor coordinates are UTF-16."""
import hashlib
import refactoring_fixtures as b7

CASE = 'I20-editor-relation-navigation'
TRACE = f'execution-traces/{CASE}-b61.json'
FILES = {
    'navigation-probe/go.mod': '''module example.invalid/b61

go 1.23.0

require example.invalid/b61dep v0.0.0
replace example.invalid/b61dep => ../navigation-lib
''',
    'navigation-probe/main.go': '''package main

import (
	"example.invalid/b61/api"
	"example.invalid/b61dep"
)

type B61Worker struct{}

func (B61Worker) B61Read() int { return dep.B61Value() }

func B61Structure() int {
	var current api.B61Contract = B61Worker{}
	return current.B61Read()
}

func main() { /* Ж🚀 */ println(api.B61Once() + api.B61Once() + B61Structure()) }

func B62Caller() int { return B62Root(2) }
func B62Root(n int) int { return B62Branch(n) }
func B62Branch(n int) int {
	if n == 0 {
		return B62Leaf()
	}
	return B62Branch(n - 1)
}
func B62Leaf() int { return 7 }
func B62Target(n int) int { return n }
''',
    'navigation-probe/api/contract.go': '''package api

type B61Contract interface {
	B61Read() int
}

func B61LookupBeacon() int { return 5 }
func B61Once() int { return B61LookupBeacon() }
''',
    'navigation-lib/go.mod': 'module example.invalid/b61dep\n\ngo 1.23.0\n',
    'navigation-lib/value.go': 'package dep\n\nfunc B61Value() int { return 37 }\n',
}
MAIN, API, DEP = (key for key in FILES if key.endswith('.go'))
FILES.update({"navigation-probe/" + key: text for key, text in b7.FILES.items()})
SHOTS = ('structure', 'symbol', 'dependency', 'forward', 'reverse', 'first', 'second', 'switch')


CONTEXT = f'execution-traces/{CASE}-b64.json'
CONTEXT_DIR = 'navigation-probe/context/'
CONTEXT_STEPS = (
    ('base', 'normal.go', '!b64 && !windows && !386 && !cgo', 'int', '1'),
    ('tag', 'bytag.go', 'b64', 'string', '"tag"'),
    ('os', 'byos_windows.go', '!b64', 'bool', 'true'),
    ('arch', 'byarch_386.go', '!windows && !b64', 'int64', '3'),
    ('cgo', 'native.go', 'cgo && !windows && !386 && !b64', 'int', '4'),
)
FILES[CONTEXT_DIR + 'use.go'] = 'package contextprobe\n\nfunc B64Use() int { return B64Pick() }\n'
for _, name, constraint, result, value in CONTEXT_STEPS:
    FILES[CONTEXT_DIR + name] = (f'//go:build {constraint}\n\npackage contextprobe\n\n'
                                 f'func B64Pick() {result} {{ return {value} }}\n')


def context_shot(key):
    return f'screenshots/{CASE}-b64-{key}-observed.png'


CONTEXT_SHOTS = tuple(row[0] for row in CONTEXT_STEPS) + ('return',)


def context_expected():
    rows = []
    origin = FILES[CONTEXT_DIR + 'use.go'].index('B64Pick')
    for phase, name, _, kind, _ in (*CONTEXT_STEPS, ('return', *CONTEXT_STEPS[0][1:])):
        rows.append(dict(phase=phase, goos='windows' if phase == 'os' else 'linux',
                         arch='386' if phase == 'arch' else 'amd64', cgo='1' if phase == 'cgo' else '0',
                         flags=['-tags=b64'] if phase == 'tag' else [], files=sorted([name, 'use.go']),
                         openSources=['use.go'], diagnostic='' if kind == 'int' else kind, action='GotoDeclaration',
                         origin=origin, target=name, offset=FILES[CONTEXT_DIR + name].index('B64Pick'),
                         version='go1.27.5', policy='local', sameRoot=True, replaced=True, sameClient=True))
    return rows


def valid_context(data, root, run_id):
    from h_fixtures import same
    hashes = {}
    for key in CONTEXT_SHOTS:
        path = root / context_shot(key)
        if not path.is_file() or not path.stat().st_size:
            return False
        hashes[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    return same(data, dict(runId=run_id, steps=context_expected(), shots=hashes, restored=True))

def prepare(root):
    b7.prepare(root)
    for name, text in FILES.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open('x', encoding='utf-8', newline='\n') as stream:
            stream.write(text)
    return root / 'navigation-probe'


def verify(root):
    for name, text in FILES.items():
        path = root / name
        if path.is_symlink() or path.read_bytes() != text.encode():
            raise ValueError(f'Changed B6.1 input {name}')


def shot(key):
    return f'screenshots/{CASE}-b61-{key}-observed.png'


def expected():
    def offset(file, token, last=False):
        source = FILES[file]
        index = source.rindex(token) if last else source.index(token)
        return len(source[:index].encode('utf-16-le')) // 2

    worker = offset(MAIN, 'B61Worker')
    contract = offset(API, 'B61Contract')
    once = offset(API, 'B61Once')
    current = offset(MAIN, 'current.B61Read')
    steps = []

    def step(kind, origin, start, target, end, count=0):
        steps.append(dict(kind=kind, origin=origin, start=start, target=target, offset=end, rows=count))

    step('type', MAIN, current, API, contract)
    step('structure', MAIN, worker, MAIN, offset(MAIN, 'B61Structure'))
    step('symbol-cancel', MAIN, worker, MAIN, worker)
    step('symbol', MAIN, worker, API, offset(API, 'B61LookupBeacon'))
    step('dependency', MAIN, offset(MAIN, 'B61Value'), DEP, offset(DEP, 'B61Value'))
    step('forward', API, contract, MAIN, worker, 1)
    step('reverse', MAIN, worker, API, contract, 1)
    step('usage-cancel', API, once, API, once, 2)
    step('first', API, once, MAIN, offset(MAIN, 'B61Once'), 2)
    step('second', API, once, MAIN, offset(MAIN, 'B61Once', True), 2)
    step('switch', MAIN, offset(MAIN, 'B61Value'), API, contract)
    return steps


def valid(data, root, run_id):
    from h_fixtures import same
    hashes = {}
    for key in SHOTS:
        path = root / shot(key)
        if not path.is_file() or not path.stat().st_size:
            return False
        hashes[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    return same(data, dict(runId=run_id, steps=expected(), shots=hashes, switchedRequestCanceled=True,
                           sameClient=True, closed=True))


HIERARCHY = f'execution-traces/{CASE}-b62.json'
HIERARCHY_SHOTS = ('callers', 'callees', 'expanded', 'subtypes', 'supertypes', 'revised')


def hierarchy_shot(key):
    return f'screenshots/{CASE}-b62-{key}-observed.png'


def hierarchy_expected():
    def location(source, prefix, symbol):
        text = FILES[source]
        index = text.index(prefix + symbol) + len(prefix)
        return len(text[:index].encode('utf-16-le')) // 2

    def node(name, call=None):
        source = API if name == 'B61Contract' else MAIN
        prefix = 'type ' if name.startswith('B61') else 'func '
        target = dict(name=name, file=source, offset=location(source, prefix, name))
        if call:
            target['site'] = location(MAIN, 'return ', call)
        return target

    return dict(root=node('B62Root'), callers=[node('B62Caller', 'B62Root')],
                callees=[node('B62Branch', 'B62Branch')],
                expanded=[dict(node('B62Branch'), site=location(MAIN, 'return ', 'B62Branch(n - 1)')),
                          node('B62Leaf', 'B62Leaf')], leaf=[],
                contract=node('B61Contract'), subtypes=[node('B61Worker')],
                worker=node('B61Worker'), supertypes=[node('B61Contract')],
                preparedAgain=node('B62Root'),
                revised=[dict(node('B62Target'), site=location(MAIN, 'return ', 'B62Branch'))])


def valid_hierarchy(data, root, run_id):
    from h_fixtures import same
    revisions = data.get('revisions') if isinstance(data, dict) else None
    if not (isinstance(revisions, list) and len(revisions) == 3 and
            all(type(n) is int for n in revisions) and 0 <= revisions[0] < revisions[1] < revisions[2]):
        return False
    hashes = {}
    for key in HIERARCHY_SHOTS:
        path = root / hierarchy_shot(key)
        if not path.is_file() or not path.stat().st_size:
            return False
        hashes[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    return same(data, dict(runId=run_id, protocol=hierarchy_expected(), revisions=revisions, shots=hashes,
                           canceled=True, sameClient=True, restored=True))

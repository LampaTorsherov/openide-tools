"""Fixed offline editor fixture and expected outcomes for R28 evidence."""
FIXTURE_ID = 'single-module-editor-project-sdk-run-focus-v9'
EDITOR_FIXTURES = {
    'r28_completion.go': 'package main\n\nfunc r28CompletionProbe() int { return 0 }\n',
    'r28_format.go': 'package main\n\nfunc r28Format( )int{\n  return   42\n}\n',
    'r28_imports.go': 'package main\n\nimport (\n\t"fmt"\n\t"os"\n)\n\nfunc r28Imports() string {\n\treturn fmt.Sprint(os.Args)\n}\n',
    'r28_auto_imports.go': 'package main\n\nimport (\n\t"fmt"\n\t"os"\n)\n\nfunc r28AutoImports() string {\n\treturn fmt.Sprint(os.Args)\n}\n',
    'r28_colors.go': """package main

const r28ColorConstant = 12345

func r28ColorProbe() int {
	r28ColorVariable := r28ColorConstant
	if true && !false {
		return r28ColorVariable
	}
	return 0
}
""",
    'r28_hover.go': 'package main\n\nfunc r28HoverTarget() int { return 73 }\nfunc r28HoverProbe() int { return r28HoverTarget() }\nvar _ = [...]func() int{r28HoverProbe, r28HoverProbe}\n',
    'r28_import_completion.go': 'package main\n\nfunc r28ImportCompletion() int { return 0 }\n',
    'r28_hints.go': """package main

func r28HintPair(left int, right int) int { return left + right }

func r28HintProbe() int {
	return r28HintPair(17, 29) +
		r28HintPair(31, 43)
}
""",
    'r28_relations.go': '''package main

type r28CompletionRecord struct { R28Alpha, R28Alpine int }
func r28CompletionValue() r28CompletionRecord { return r28CompletionRecord{42, 43} }

type R28Contract interface {
	R28Unique() int
}
type R28Implementation struct{}
func (R28Implementation) R28Unique() int { return 7 }
var _ R28Contract = R28Implementation{}

func r28Used() int { return 1 }
func r28UseTwice() int { return r28Used() + r28Used() }
''',
}

COMPLETION_BEFORE = EDITOR_FIXTURES['r28_completion.go'].replace('return 0', 'return r28CompletionValue().R28Al')
COMPLETION_AFTER = COMPLETION_BEFORE.replace('R28Al', 'R28Alpha')
FORMAT_BEFORE = EDITOR_FIXTURES['r28_format.go']
FORMAT_AFTER = 'package main\n\nfunc r28Format() int {\n\treturn 42\n}\n'
RELATIONS = (
    ('func r28Used', 'openide.go.usages', '2 usages', ''),
    ('type R28Contract', 'openide.go.implementations', '1 implementation', 'Go implementations (1)'),
    ('type R28Implementation', 'openide.go.implementations', '1 interface', 'Implemented Go interfaces (1)'),
)


def import_expected(automatic):
    name = 'r28_auto_imports.go' if automatic else 'r28_imports.go'
    before = EDITOR_FIXTURES[name].replace('os.Args', '42')
    # Native gopls may retain or collapse a single-member import group.
    grouped = before.replace('\t"os"\n', '')
    single = grouped.replace('import (\n\t"fmt"\n)', 'import "fmt"')
    return before, (grouped, single)


def relation_expected():
    text = EDITOR_FIXTURES['r28_relations.go']
    return [dict(anchor=anchor, provider=provider, title=title, gutter=gutter,
                 offset=text.index(anchor) + anchor.index(' ') + 1,
                 line=text.count('\n', 0, text.index(anchor)))
            for anchor, provider, title, gutter in RELATIONS]



IMPORT_COMPLETION_BEFORE = EDITOR_FIXTURES['r28_import_completion.go'].replace('return 0', 'return http.StatusTe')
IMPORT_COMPLETION_AFTER = tuple(IMPORT_COMPLETION_BEFORE.replace('http.StatusTe', 'http.StatusTeapot')
                                .replace('package main\n', 'package main\n\n' + block + '\n')
                                for block in ('import "net/http"', 'import (\n\t"net/http"\n)'))


def color_expected():
    text = EDITOR_FIXTURES['r28_colors.go']
    return [dict(symbol=symbol, start=offset, end=offset + len(symbol), key='OPENIDE_GO_' + kind, source=source)
            for symbol, kind, source, offset in (
                ('r28ColorConstant', 'CONSTANT', 'installed-markup', text.index('r28ColorConstant')),
                ('r28ColorVariable', 'VARIABLE', 'installed-markup', text.index('r28ColorVariable')),
                ('12345', 'NUMBER', 'lexer', text.index('12345')),
                ('true', 'PREDECLARED_CONSTANT', 'lexer', text.index('true')),
                ('false', 'PREDECLARED_CONSTANT', 'lexer', text.index('false')),
                ('r28ColorConstant', 'CONSTANT', 'installed-markup', text.rindex('r28ColorConstant')),
                ('r28ColorVariable', 'VARIABLE', 'installed-markup', text.rindex('r28ColorVariable')))]


def hint_expected():
    original = EDITOR_FIXTURES['r28_hints.go']
    reduced = original.replace('r28HintPair(17, 29)', '0')
    empty = reduced.replace('r28HintPair(31, 43)', '0')
    return [dict(phase=name, source=text, offsets=sorted(text.index(v) for v in values))
            for name, text, values in (
                ('initial', original, ('17', '29', '31', '43')),
                ('one-removed', reduced, ('31', '43')),
                ('all-removed', empty, ()),
                ('restored', original, ('17', '29', '31', '43')))]


def navigation_expected():
    text = EDITOR_FIXTURES['r28_relations.go']
    return [(kind, text.index(anchor) + anchor.index(' ') + 1, starts, length)
            for kind, anchor, starts, length in (
                ('usages', 'func r28Used', (text.index('return r28Used()') + len('return '),
                                           text.rindex('r28Used()')), len('r28Used')),
                ('forward', 'type R28Contract', (text.index('type R28Implementation') + len('type '),), len('R28Implementation')),
                ('reverse', 'type R28Implementation', (text.index('type R28Contract') + len('type '),), len('R28Contract')))]


def valid_color_evidence(data):
    observations = data.get('observations')
    expected = color_expected()
    if not isinstance(data.get('scheme'), str) or not data['scheme'] or not isinstance(observations, list) or len(observations) != len(expected):
        return False
    for observation, target in zip(observations, expected):
        if not isinstance(observation, dict) or any(observation.get(k) != v for k, v in target.items()):
            return False
        font = observation.get('fontType')
        rgb = observation.get('foreground')
        if type(font) is not int or font not in (0, 1) or type(rgb) is not int or not -(1 << 24) <= rgb <= -1 or rgb != observation.get('schemeForeground'):
            return False
    return True


def valid_navigation_evidence(data):
    observations = data.get('observations')
    expected = navigation_expected()
    if not isinstance(observations, list) or len(observations) != len(expected):
        return False
    for observation, (kind, source, starts, length) in zip(observations, expected):
        if not isinstance(observation, dict):
            return False
        actual = observation.get('actualOffset')
        if (observation.get('kind') != kind or observation.get('sourceOffset') != source
                or observation.get('rows') != len(starts) or observation.get('file') != 'r28_relations.go'
                or type(actual) is not int or not any(start <= actual < start + length for start in starts)):
            return False
    return True

def valid_field_completion(data, before, after):
    if not isinstance(data, dict):
        return False
    items = data.get('items')
    return (data.get('action') == 'CodeCompletion' and isinstance(items, list)
            and all(isinstance(item, str) for item in items)
            and {'R28Alpha', 'R28Alpine'}.issubset(items)
            and data.get('before') == before and data.get('after') == after)


def valid_modifier_hover(data, text, symbol):
    if not isinstance(data, dict):
        return False
    start = text.rindex(symbol)
    keys = data.get('keys')
    signature = data.get('signature')
    return (data.get('start') == start and data.get('end') == start + len(symbol)
            and isinstance(keys, list) and bool(keys) and all(type(k) is int and k in (16, 17, 18, 157, 65406) for k in keys)
            and len(set(keys)) == len(keys)
            and data.get('usageLensesBeforeHover') == ['1 usage', '2 usages']
            and isinstance(signature, str) and f'func {symbol}() int' in signature
            and type(data.get('remainingHyperlinks')) is int and data['remainingHyperlinks'] == 0
            and type(data.get('remainingDefinitions')) is int and data['remainingDefinitions'] == 0)


def valid_editor_evidence(case, data):
    if case == 'I11-editor-completion':
        return valid_field_completion(data, COMPLETION_BEFORE, COMPLETION_AFTER)
    if case == 'I12-editor-formatting':
        if not (data.get('action') == 'ReformatCode' and data.get('before') == FORMAT_BEFORE
                and data.get('after') == FORMAT_AFTER and data.get('undo') == FORMAT_BEFORE):
            return False
        fresh_before, fresh_after, before, after, controls = (data.get(key) for key in (
            'freshBeforeRedo', 'freshAfterRedo', 'controlBeforeRedo', 'controlAfterRedo', 'controls'))
        if not all(isinstance(item, dict) for item in (fresh_before, fresh_after, before, after, controls)):
            return False
        def state(item, phase, text):
            return (item.get('phase') == phase and item.get('text') == text
                    and item.get('selected') is True and item.get('focused') is True
                    and isinstance(item.get('redoAvailable'), bool))
        fresh_text = data.get('redo')
        if not (state(fresh_before, 'beforeRedo', FORMAT_BEFORE)
                and state(fresh_after, 'afterRedo', fresh_text)
                and fresh_text in (FORMAT_BEFORE, FORMAT_AFTER)):
            return False
        typed, formatted = FORMAT_BEFORE.replace('42', '142'), FORMAT_AFTER.replace('42', '142')
        undone, restored = controls.get('controlFormatUndo'), controls.get('controlFormatRedo')
        grouped = undone == FORMAT_BEFORE
        return (controls.get('controlTyped') == typed and controls.get('controlTypedUndo') == FORMAT_BEFORE
                and controls.get('controlTypedRedo') == typed and controls.get('controlFormat') == formatted
                and undone in (FORMAT_BEFORE, typed)
                and state(before, 'controlBeforeRedo', undone) and state(after, 'controlAfterRedo', restored)
                and (not grouped or before['redoAvailable'] is True)
                and ((restored == formatted and data.get('redoBehavior') == 'WITH_FORMATTING')
                     or (restored == typed and data.get('redoBehavior') == 'WITHOUT_FORMATTING'))
                and controls.get('controlFinal') == formatted)
    if case in ('I13-editor-imports', 'I14-editor-auto-imports'):
        automatic = case == 'I14-editor-auto-imports'
        before, after = import_expected(automatic)
        return (data.get('action') == ('automatic-unused-imports' if automatic else 'OptimizeImports')
                and data.get('before') == before and data.get('after') in after and data.get('undo') == before)
    if case == 'I15-editor-relations':
        return data.get('observations') == relation_expected()
    if case == 'I16-editor-semantic-colors':
        return valid_color_evidence(data)
    if case == 'I17-editor-hover':
        return valid_modifier_hover(data, EDITOR_FIXTURES['r28_hover.go'], 'r28HoverTarget')
    if case == 'I18-editor-import-completion':
        items = data.get('items')
        return (data.get('action') == 'CodeCompletion' and isinstance(items, list)
                and all(isinstance(item, str) for item in items)
                and {'StatusTeapot', 'StatusTemporaryRedirect'}.issubset(items)
                and data.get('before') == IMPORT_COMPLETION_BEFORE and data.get('after') in IMPORT_COMPLETION_AFTER)
    if case == 'I19-editor-inlay-lifecycle':
        return data.get('phases') == hint_expected()
    if case == 'I20-editor-relation-navigation':
        return valid_navigation_evidence(data)
    return False


EDIT_CASE = 'I11-editor-completion'
EDIT_TRACE = f'execution-traces/{EDIT_CASE}-b63.json'
EDIT_SHOTS = ('comments', 'block', 'raw', 'scratch', 'scope', 'postfix', 'inserted')


def edit_shot(key):
    return f'screenshots/{EDIT_CASE}-b63-{key}-observed.png'


def editing_expected():
    return dict(line='\t// return 63', wrapped='\t/*return 63*/', pairs=['()', '[]'],
                expansions=dict(goif='if true {\n\t\n}', goerr='if err != nil {\n\treturn err\n}\n'),
                block='func b63() {\n\t\n}', raw='var s = `a{\nb`',
                scratch='func name() {\n\t\n}', scratchRouted=False, scratchRemoved=True,
                fold=True, selection='values', symbol='b63Probe', scrolled=True,
                postfix=[dict(enabled=enabled, items=['B63Control', 'last!', 'len!'] if enabled else ['B63Control'])
                         for enabled in (False, True)],
                insertion='return len(values)', settingsRestored=True)


def valid_editing(data, root, run_id):
    import hashlib
    from h_fixtures import same
    hashes = {}
    for key in EDIT_SHOTS:
        path = root / edit_shot(key)
        if not path.is_file() or not path.stat().st_size:
            return False
        hashes[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    expected = editing_expected()
    if not isinstance(data, dict):
        return False
    # Native comment settings can add a space inside the delimiters.
    if data.get('line') == '\t//return 63':
        expected['line'] = data['line']
    if data.get('wrapped') == '\t/* return 63 */':
        expected['wrapped'] = data['wrapped']
    return same(data, dict(runId=run_id, shots=hashes, **expected))


HINT_CASE = 'I19-editor-inlay-lifecycle'
HINT_TRACE = f'execution-traces/{HINT_CASE}-b64.json'
HINT_SOURCE = """package main

type b64Pair struct{ Count int }
const b64Limit = 6 * 7
func b64Generic[T any](T) {}
func b64Err() error { return nil }
func b64Named(amount int) {}
func b64Hints() {
\tassigned := 12
\t_ = assigned
\t_ = b64Pair{13}
\t_ = []b64Pair{{Count: 14}}
\tb64Generic(15)
\tb64Err()
\tb64Named(16)
\tfor index := range []int{17} { _ = index }
}
"""
HINT_MARKS = {
    'assignVariableTypes': ('assigned| :=', 'int'),
    'compositeLiteralFields': ('b64Pair{|13', 'Count:'),
    'compositeLiteralTypes': ('[]b64Pair{|{Count', 'b64Pair'),
    'constantValues': ('6 * 7|', '= 42'),
    'functionTypeParameters': ('b64Generic|(15', '[int]'),
    'ignoredError': ('\tb64Err()|', '// ignore error'),
    'parameterNames': ('b64Named(|16', 'amount:'),
    'rangeVariableTypes': ('index| := range', 'int'),
}
HINT_SHOTS = ('all', 'scheme', 'restored', 'control', 'cleared')


def hint_shot(key):
    return f'screenshots/{HINT_CASE}-b64-{key}-observed.png'


def categories_expected():
    def entry(key):
        token, label = HINT_MARKS[key]
        start = HINT_SOURCE.index(token.replace('|', '')) + token.index('|')
        return dict(offset=len(HINT_SOURCE[:start].encode('utf-16-le')) // 2, label=label)

    phases = []
    for phase in HINT_SHOTS:
        keys = ['parameterNames'] if phase in ('control', 'cleared') else sorted(HINT_MARKS)
        hints = [] if phase == 'cleared' else sorted((entry(k) for k in keys), key=lambda item: item['offset'])
        phases.append(dict(phase=phase, enabled=keys, protocol=hints, rendered=[h['offset'] for h in hints],
                           custom=phase == 'scheme'))
    return phases


def valid_categories(data, root, run_id):
    import hashlib
    from h_fixtures import same
    hashes = {}
    for key in HINT_SHOTS:
        path = root / hint_shot(key)
        if not path.is_file() or not path.stat().st_size:
            return False
        hashes[key] = hashlib.sha256(path.read_bytes()).hexdigest()
    return same(data, dict(runId=run_id, source=HINT_SOURCE, phases=categories_expected(), shots=hashes,
                           restored=True, sameClientAcrossSchemes=True))

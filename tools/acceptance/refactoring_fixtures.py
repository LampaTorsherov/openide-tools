"""One anonymous module shared by Host and the I20 editor probe."""
import hashlib
import json
import re

MENUS = ['Refactorings.QuickListPopupAction', 'Generate', 'ShowIntentionActions']
TRACE = 'execution-traces/I20-editor-relation-navigation-b7.json'
SHOT = 'screenshots/I20-editor-relation-navigation-b7-preview-observed.png'
CODE = 'calc/calc.go'
USE = 'caller/use.go'
TEST = 'calc/calc_test.go'
SOURCE = '''// No refactoring here 🚀
package calc

type Data struct {
	SomeValue int
	Label     string `json:"label"`
}

type Mode int

const (
	Cold Mode = iota
	Hot
)

// Combine keeps both arguments.
func Combine(first int, second string) int { return first + len(second) }

func Unused(n int, spare string) int { return n }

func Double(n int) int { return n * 2 }

func (d Data) Value(n int) int {
	// Keep this comment.
	x := n + d.SomeValue
	y := x * 3
	return y
}

func Local(n int) int {
	item := Double(n)
	return item + 1
}

func Show(m Mode) string {
	switch m {
	case Cold:
		return "cold"
	}
	if m == Hot {
		return "warm"
	} else {
		return "other"
	}
}

var Empty = Data{}
var One = []int{1, 2, 3}
var Many = []int{
	4,
	5,
}
'''
FILES = {
    CODE: SOURCE,
    USE: '''package caller

import "example.invalid/b61/calc"

// Keep the import and this comment.
func Use() int { return calc.Combine(7, "xyz") + calc.Unused(5, "unused") }
''',
    'caller/use_test.go': '''package caller

import "testing"

func TestUse(t *testing.T) {
	if Use() != 15 { t.Fatal("call changed") }
}
''',
    'calc/keep.go': 'package calc\n\nconst Occupied = 17\n',
}
# Each marker occurs once. The CLI consumes bytes, the IDE consumes UTF-16.
CASES = {
    'function': ('refactor.extract.function', 'item := Double(n)'),
    'method': ('refactor.extract.method', 'x := n + d.SomeValue'),
    'variable': ('refactor.extract.variable', 'n + d.SomeValue'),
    'newFile': ('refactor.extract.toNewFile', 'func Double(n int) int { return n * 2 }'),
    'move': ('refactor.move.moveDeclaration', 'func Double(n int) int { return n * 2 }'),
    'inlineCall': ('refactor.inline.call', 'Double(n)'),
    'inlineVariable': ('refactor.inline.variable', 'item'),
    'left': ('refactor.rewrite.moveParamLeft', 'second'),
    'right': ('refactor.rewrite.moveParamRight', 'first'),
    'remove': ('refactor.rewrite.removeUnusedParam', 'spare'),
    'struct': ('refactor.rewrite.fillStruct', 'Data{}'),
    'switch': ('refactor.rewrite.fillSwitch', 'switch m {\n\tcase Cold:\n\t\treturn "cold"\n\t}'),
    'invert': ('refactor.rewrite.invertIf', 'if m == Hot'),
    'quote': ('refactor.rewrite.changeQuote', '"warm"'),
    'split': ('refactor.rewrite.splitLines', '[]int{1, 2, 3}'),
    'join': ('refactor.rewrite.joinLines', '[]int{\n\t4,\n\t5,\n}'),
    'addTest': ('source.addTest', 'Double'),
    'methodTest': ('source.addTest', 'Value'),
    'interface': ('refactor.rewrite.implementInterface', 'Data'),
    'addTags': ('refactor.rewrite.addTags', 'SomeValue int'),
    'removeTags': ('refactor.rewrite.removeTags', 'Label     string'),
}
ANCHORS = {'inlineVariable': 'item :=', 'left': 'second string', 'right': 'first int',
           'addTest': 'Double(n int)', 'methodTest': 'Value(n int)', 'interface': 'Data struct'}


def span(key):
    token = CASES[key][1]
    anchor = ANCHORS.get(key, token)
    assert SOURCE.count(anchor) == 1 and anchor.startswith(token)
    start = SOURCE.index(anchor)
    return start, start + len(token)


def positions():
    def pos(index):
        prefix = SOURCE[:index]
        return [prefix.count('\n'), len(prefix.split('\n')[-1].encode('utf-16-le')) // 2]
    return [dict(id=key, kind=kind, start=pos(a), end=pos(b))
            for key, (kind, _) in CASES.items() for a, b in [span(key)]]


def prepare(root):
    (root / 'b7.json').write_text(json.dumps(positions()), encoding='utf-8')


def expected():
    return {CODE: SOURCE.replace('first int, second string', 'second string, first int'),
            USE: FILES[USE].replace('7, "xyz"', '"xyz", 7')}


def valid(data, root, run_id):
    from h_fixtures import same
    shot = root / SHOT
    if not shot.is_file() or not shot.stat().st_size:
        return False
    rows = data.get('actions')
    if not isinstance(rows, list) or len(rows) != len(CASES):
        return False
    for row, spec in zip(rows, positions()):
        if not isinstance(row, dict) or not same(row.get('query'), spec) or row.get('invalid') != []:
            return False
        if set(row) != {'query', 'invalid', 'offers'} or not isinstance(row['offers'], list):
            return False
        for item in row['offers']:
            if not isinstance(item, dict) or set(item) != {'route', 'resolved', 'command', 'title'}:
                return False
            if not isinstance(item['title'], str) or not 0 < len(item['title']) <= 240:
                return False
            if not isinstance(item['command'], str) or not re.fullmatch(r'(?:gopls\.[\w.]+)?', item['command']):
                return False
            route = item['route']
            if route not in ('COMMAND', 'DIRECT', 'RESOLVE', 'DISABLED', 'UNSUPPORTED'):
                return False
            if route == 'COMMAND' and not item['command']:
                return False
            if route in ('DIRECT', 'RESOLVE') and item['command']:
                return False
            if item['resolved'] != ('DIRECT' if route == 'RESOLVE' else 'NOT_REQUESTED'):
                return False
        if spec['id'] in ('right', 'quote') and not any(
                item['route'] in ('DIRECT', 'RESOLVE') for item in row['offers']):
            return False
    renames = data.get('renames')
    if not isinstance(renames, dict) or set(renames) != {'symbol', 'package'}:
        return False
    if not same(renames['symbol'], dict(result='EDIT', source=True, caller=True,
                                        resources=[], documents=2, unversioned=0)):
        return False
    package = renames['package']
    # As in the Host probe, gopls can move calc/ or move its two source files
    # and optionally remove the old directory. The IDE only observes these kinds.
    moves = (['rename'], ['rename', 'rename'], ['rename', 'rename', 'delete'])
    if not same(package, dict(result='NO_RESULT')) and not any(
            same(package, dict(result='EDIT', source=True, caller=True, resources=ops, documents=3, unversioned=0))
            for ops in moves):
        return False
    menus = data.get('menus')
    if not isinstance(menus, list) or len(menus) != len(MENUS):
        return False
    titles = {item['title'] for row in rows for item in row['offers']}
    for menu, action in zip(menus, MENUS):
        if not isinstance(menu, dict) or set(menu) != {'id', 'state', 'rows', 'matches'} or menu['id'] != action:
            return False
        if menu['state'] not in ('LIST', 'NO_SHORTCUT', 'NOT_OBSERVED') or type(menu['rows']) is not int:
            return False
        if menu['rows'] < 0 or (menu['rows'] > 0) != (menu['state'] == 'LIST'):
            return False
        matches = menu['matches']
        if not isinstance(matches, list) or not all(isinstance(x, str) and x in titles for x in matches):
            return False
        if len(set(matches)) != len(matches) or (matches and menu['rows'] == 0):
            return False
    return same(data, dict(runId=run_id, actions=rows, menus=menus, renames=renames, preview=hashlib.sha256(shot.read_bytes()).hexdigest(),
                           files=expected(), canceled=True, staleRejected=True, undo=True, sameClient=True,
                           goTest=True, action='OpenIDETools.GoPreviewRefactoring'))

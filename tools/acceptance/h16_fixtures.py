"""Independent contracts for Editor & Visual acceptance; screenshots are not V approval."""
from editor_fixtures import EDITOR_FIXTURES
from h_fixtures import same

USAGES = 'I58-same-line-usages'
SCHEME = 'I59-custom-semantic-scheme'
SDK = 'I60-sdk-library-editor'
THEME = 'U38-live-theme-switch'
CUSTOM_RGB = 0x6792B7 - 0x1000000
SCREENSHOTS = {
    USAGES: ('row-0-chooser', 'row-0-target', 'row-1-chooser', 'row-1-target'),
    SCHEME: ('baseline', 'custom', 'restored'),
    SDK: ('editor', 'library-tree'),
    THEME: ('light', 'dark', 'restored'),
}


def usage_targets():
    text = EDITOR_FIXTURES['r28_relations.go']
    offsets = [text.index('return r28Used()') + len('return '), text.rindex('r28Used()')]
    return [(pos, f"r28_relations.go:{text.count(chr(10), 0, pos) + 1}:{pos - text.rfind(chr(10), 0, pos)}") for pos in offsets]


def color_phase(phase, font, rgb):
    return dict(phase=phase, font=font, rgb=rgb, schemeFont=font, schemeRgb=rgb)


def theme_phase(phase, dark, id, bg, editor):
    return dict(phase=phase, dark=dark, id=id, background=bg, editorBackground=editor, iconInk=10)


def fixture(case):
    if case == USAGES:
        targets = usage_targets()
        labels = [label for _, label in targets]
        return dict(rows=[dict(labels=labels, selected=i, caret=pos) for i, (pos, _) in enumerate(targets)])
    if case == SCHEME:
        return dict(phases=[color_phase('baseline', 0, -123), color_phase('custom', 2, CUSTOM_RGB), color_phase('restored', 0, -123)])
    if case == SDK:
        return dict(target='src/fmt/print.go', declaration=100, caret=100, librarySource=True, projectContent=False,
                    lexerScopes=['keyword.function.go', 'source.go'], treePath=['Project', 'External Libraries', 'Go SDK', 'fmt', 'print.go'], unchanged=True)
    if case == THEME:
        light = theme_phase('light', False, 'Islands Light', -1, -1)
        dark = theme_phase('dark', True, 'Islands Dark', -16777216, -16777216)
        return dict(phases=[light, dark, dict(dark, phase='restored')], originalDark=True)
    raise ValueError(case)


def rgb(value):
    return type(value) is int and -16777216 <= value <= -1


def valid_evidence(case, data):
    if not isinstance(data, dict):
        return False
    data = {k: v for k, v in data.items() if k != 'runId'}
    if case == USAGES:
        rows = data.get('rows')
        targets = usage_targets()
        if set(data) != {'rows'} or not isinstance(rows, list) or len(rows) != 2:
            return False
        for row, (offset, label) in zip(rows, targets):
            if not isinstance(row, dict) or set(row) != {'labels', 'selected', 'caret'}:
                return False
            labels, index = row['labels'], row['selected']
            if (not isinstance(labels, list) or len(labels) != 2 or not all(isinstance(s, str) for s in labels)
                    or len(set(labels)) != 2 or type(index) is not int or index not in (0, 1)
                    or not all(sum(s.startswith(want) and (len(s) == len(want) or s[len(want)] == ' ') for s in labels) == 1 for _, want in targets)
                    or not labels[index].startswith(label) or not same(row['caret'], offset)):
                return False
        return True
    if case == SCHEME:
        rows = data.get('phases')
        if set(data) != {'phases'} or not isinstance(rows, list) or len(rows) != 3 or not all(isinstance(r, dict) for r in rows):
            return False
        font, color = rows[0].get('font'), rows[0].get('rgb')
        return type(font) is int and font in (0, 1) and rgb(color) and same(rows, [color_phase('baseline', font, color), color_phase('custom', 2, CUSTOM_RGB), color_phase('restored', font, color)])
    if case == SDK:
        expected = fixture(case)
        declaration, caret, token, tree = (data.get(k) for k in ('declaration', 'caret', 'lexerScopes', 'treePath'))
        if (type(declaration) is not int or declaration < 5 or type(caret) is not int or not declaration <= caret < declaration + 7
                or not isinstance(token, list) or not all(isinstance(s, str) for s in token)
                or 'source.go' not in token or not any(s.startswith(('keyword.', 'storage.')) for s in token) or not isinstance(tree, list) or len(tree) < 3
                or not all(isinstance(s, str) and s for s in tree) or not any('External Libraries' in s for s in tree[:-1])
                or 'print.go' not in tree[-1]):
            return False
        expected.update(declaration=declaration, caret=caret, lexerScopes=token, treePath=tree)
        return same(data, expected)
    if case == THEME:
        rows, original = data.get('phases'), data.get('originalDark')
        if set(data) != {'phases', 'originalDark'} or type(original) is not bool or not isinstance(rows, list) or len(rows) != 3:
            return False
        for row, phase, dark in zip(rows, ('light', 'dark', 'restored'), (False, True, original)):
            if (not isinstance(row, dict) or set(row) != {'phase', 'dark', 'id', 'background', 'editorBackground', 'iconInk'}
                    or row['phase'] != phase or row['dark'] is not dark or not isinstance(row['id'], str) or not row['id']
                    or not rgb(row['background']) or not rgb(row['editorBackground']) or type(row['iconInk']) is not int or row['iconInk'] <= 0):
                return False
        return (rows[0]['id'] != rows[1]['id'] and rows[0]['background'] != rows[1]['background']
                and rows[0]['editorBackground'] != rows[1]['editorBackground']
                and rows[2]['id'] == rows[int(original)]['id'] and rows[2]['background'] == rows[int(original)]['background']
                and rows[2]['editorBackground'] == rows[int(original)]['editorBackground'])
    return False

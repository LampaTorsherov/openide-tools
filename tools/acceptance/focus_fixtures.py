"""Independent verification of R28-E keyboard and measurable visual evidence."""
import math

GROUPS = {
    'U20-project-keyboard': ('Project', 'Build', 'Environment'),
    'U21-global-keyboard': ('Build', 'Editor', 'Inlay hints'),
    'U22-run-keyboard': ('BUILD', 'TEST', 'TOOL'),
}
SCREENSHOTS = {case: tuple(f'{group.replace(" ", "-")}-{direction}' for group in groups
                           for direction in ('forward', 'backward')) for case, groups in GROUPS.items()}


def _int(value, minimum=0):
    return type(value) is int and value >= minimum


def contrast_ratio(fg, bg):
    def lum(rgb):
        def channel(value):
            value /= 255
            return value / 12.92 if value <= 0.04045 else ((value + 0.055) / 1.055) ** 2.4
        return sum(weight * channel((rgb >> shift) & 255) for shift, weight in ((16, .2126), (8, .7152), (0, .0722)))
    a, b = lum(fg), lum(bg)
    return (max(a, b) + .05) / (min(a, b) + .05)


def valid_visual(value):
    if not isinstance(value, dict) or value.get('violations') != [] or not _int(value.get('skippedContrast')):
        return False
    colors, alignment, density = value.get('contrast'), value.get('alignment'), value.get('density')
    if not isinstance(colors, list) or not colors or not isinstance(alignment, list) or not isinstance(density, list):
        return False
    for row in colors:
        if not isinstance(row, dict) or not isinstance(row.get('type'), str) or not row['type']:
            return False
        fg, bg, ratio = row.get('foreground'), row.get('background'), row.get('ratio')
        if any(type(x) is not int or not -(2**31) <= x < 2**31 or (x & 0xff000000) != 0xff000000 for x in (fg, bg)):
            return False
        if type(ratio) not in (int, float) or not math.isfinite(ratio) or not math.isclose(ratio, contrast_ratio(fg, bg), rel_tol=1e-8) or ratio < 4.5:
            return False
    for row in alignment:
        if (not isinstance(row, dict) or not _int(row.get('labels'), 2) or not _int(row.get('spread'))
                or not _int(row.get('tolerance'), 2) or row['tolerance'] > 4 or row['spread'] > row['tolerance']):
            return False
    for row in density:
        if (not isinstance(row, dict) or not _int(row.get('rows'), 2) or not _int(row.get('expectedGap'), 6)
                or row['expectedGap'] > 12 or not isinstance(row.get('gaps'), list) or len(row['gaps']) != row['rows'] - 1
                or any(not _int(gap) or abs(gap - row['expectedGap']) > 1 for gap in row['gaps'])):
            return False
    return True


def valid_focus_evidence(case, data):
    groups = data.get('groups')
    if not isinstance(groups, dict) or case not in GROUPS:
        return False
    expected = set(GROUPS[case])
    if case == 'U20-project-keyboard':
        expected.add('navigation')
        if groups.get('navigation') != [0, 7, 0]:
            return False
    if set(groups) != expected:
        return False
    for name in GROUPS[case]:
        row = groups[name]
        if not isinstance(row, dict):
            return False
        targets, excluded, anchor = row.get('targets'), row.get('nonFocusable'), row.get('anchor')
        if (not isinstance(targets, list) or not 2 <= len(targets) <= 256 or not all(isinstance(t, str) and t for t in targets)
                or not isinstance(excluded, list) or not all(isinstance(t, str) and t for t in excluded)
                or not _int(anchor) or anchor >= len(targets)):
            return False
        shortcuts = row.get('browseShortcuts')
        if not isinstance(shortcuts, list) or not _int(row.get('semanticTargetCount')) or row['semanticTargetCount'] != len(targets) + len(excluded) + len(shortcuts):
            return False
        if case == 'U22-run-keyboard' and not shortcuts:
            return False
        seen = set()
        for delegate in shortcuts:
            if not isinstance(delegate, dict):
                return False
            index = delegate.get('fieldIndex')
            if (not _int(index) or index >= len(targets) or index in seen
                    or not isinstance(delegate.get('button'), str) or not delegate['button'].endswith('(Shift+Enter)')
                    or delegate.get('shortcut') != 'Shift+Enter'
                    or any(delegate.get(key) is not True for key in ('opened', 'cancelled', 'unchanged'))):
                return False
            seen.add(index)
        forward, backward = row.get('forward'), row.get('backward')
        if (not isinstance(forward, list) or not isinstance(backward, list)
                or not all(type(x) is int for x in forward + backward)
                or sorted(forward) != list(range(len(targets))) or forward[0] != anchor
                or backward != [anchor] + forward[1:][::-1] or not valid_visual(row.get('visual'))):
            return False
    return True

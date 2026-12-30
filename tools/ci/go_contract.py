"""Release requirements independent of the descriptor inside the candidate ZIP."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

GO_ID = 'io.github.lampatorsherov.go.tools'
SINCE = '263.7307.200.5'
UNTIL = '263.*'
REQUIRED = frozenset({'com.intellij.modules.platform', 'com.intellij.modules.xdebugger',
                      'com.intellij.modules.coverage', 'com.intellij.modules.lsp', 'com.intellij.platform.testRunner'})
JAVA = 'com.intellij.java'
TEXTMATE = 'org.jetbrains.plugins.textmate'
PROBLEMS = 'com.intellij.problemsView'
OPTIONAL = {JAVA: 'go-java-actions.xml', TEXTMATE: 'go-textmate.xml', PROBLEMS: 'go-lint-problems.xml'}
GO = 'io.github.lampatorsherov.openide.tools.go.'
GUARDS = {'CompileDirty', 'NewModule', 'NewModuleInGroup', 'ShowProjectStructureSettings', 'OpenModuleSettings'}
EXTENSIONS = {
    JAVA: ('newProjectWizard.languageGenerator', dict(implementation=GO + 'GoNewProjectWizard')),
    TEXTMATE: ('lang.syntaxHighlighterFactory', dict(language='textmate', order='first',
                                                    implementationClass=GO + 'GoTextMateLiteralHighlighter')),
    PROBLEMS: ('projectService', dict(serviceInterface=GO + 'GoLintProblemSink',
                                      serviceImplementation=GO + 'GoLintProblems')),
}


def candidate_version():
    script = Path(__file__).resolve().parents[2] / 'plugins/go/build.gradle.kts'
    versions = re.findall(r'^version\s*=\s*"([0-9][A-Za-z0-9.+_-]*)"[ \t]*$', script.read_text(encoding='utf-8'), re.M)
    if len(versions) != 1:
        raise ValueError('Expected one literal Go Tools version in ' + str(script))
    return versions[0]


def descriptor(plugin):
    if plugin.tag != 'idea-plugin':
        raise ValueError('Wrong Go Tools descriptor root')
    for key, expected in [('id', GO_ID), ('version', candidate_version())]:
        nodes = plugin.findall(key)
        if len(nodes) != 1 or len(nodes[0]) or nodes[0].text != expected:
            raise ValueError(f'Expected a single Go Tools {key} matching {expected}')
    bounds = plugin.findall('idea-version')
    if len(bounds) != 1 or bounds[0].attrib != {'since-build': SINCE, 'until-build': UNTIL}:
        raise ValueError(f'Expected one idea-version from {SINCE} through {UNTIL}')
    seen = set()
    for dep in plugin.findall('depends'):
        name = (dep.text or '').strip()
        if name in seen or len(dep):
            raise ValueError('Duplicate or malformed dependency: ' + name)
        seen.add(name)
        if name in REQUIRED:
            if dep.attrib not in ({}, {'optional': 'false'}):
                raise ValueError('Expected mandatory dependency: ' + name)
        elif name not in OPTIONAL or dep.attrib != {'optional': 'true', 'config-file': OPTIONAL[name]}:
            raise ValueError('Unexpected dependency or optional binding: ' + name)
    missing = (REQUIRED | OPTIONAL.keys()) - seen
    if missing or plugin.find('dependencies') is not None:
        raise ValueError(f'Missing dependencies or unexpected additional dependency block: {sorted(missing)}')


def check_classes(root, classes, source):
    for node in root.iter():
        for value in node.attrib.values():
            if value.startswith(GO) and value.replace('.', '/') + '.class' not in classes:
                raise ValueError(f'{source}: missing registered class {value}')


def check_optional(jar, dependency, classes):
    path = 'META-INF/' + OPTIONAL[dependency]
    try:
        root = ET.fromstring(jar.read(path))
    except (KeyError, ET.ParseError, LookupError) as error:
        raise ValueError(f'Missing or malformed {path}: {error}') from error
    # These small fragments each own one extension. Only Java owns action overrides.
    expected = ['extensions', 'actions'] if dependency == JAVA else ['extensions']
    if (root.tag != 'idea-plugin' or root.attrib or sorted(n.tag for n in root) != sorted(expected)
            or any((n.text or '').strip() or (n.tail or '').strip() for n in root.iter())):
        raise ValueError(f'{path}: unexpected conditional descriptor structure')
    section = root.find('extensions')
    tag, attributes = EXTENSIONS[dependency]
    if (section.attrib != {'defaultExtensionNs': 'com.intellij'} or len(section) != 1
            or section[0].tag != tag or section[0].attrib != attributes or len(section[0])):
        raise ValueError(f'{path}: expected one {tag} registration with {attributes}')
    if dependency == JAVA:
        actions = root.find('actions')
        if (actions.attrib or len(actions) != len(GUARDS) or {a.get('id') for a in actions} != GUARDS
                or any(a.tag != 'action' or len(a) or a.attrib != {
                    'class': GO + 'GoNewModuleGuard', 'overrides': 'true', 'id': a.get('id')} for a in actions)):
            raise ValueError(f'{path}: invalid Java action overrides')
    check_classes(root, classes, path)


def check_jar(plugin, jar, classes):
    descriptor(plugin)
    classes = {path for path in classes if jar.getinfo(path).file_size}
    conditional = {v for _, attrs in EXTENSIONS.values() for v in attrs.values() if v.startswith(GO)}
    conditional.add(GO + 'GoNewModuleGuard')
    for node in plugin.iter():
        if (conditional.intersection(node.attrib.values()) or node.tag == 'newProjectWizard.languageGenerator'
                or node.tag == 'action' and node.get('id') in GUARDS):
            raise ValueError('Conditional registration in main plugin.xml: ' + node.tag)
    for namespace, tag, name in [
            ('com.intellij.platform.lsp', 'integrationProvider', 'GoLspIntegrationProvider'),
            ('com.intellij', 'coverageEngine', 'GoCoverageEngine'),
            ('com.intellij', 'coverageRunner', 'GoCoverageDataRunner'),
            ('com.intellij', 'programRunner', 'GoCoverageRunner'),
            ('com.intellij', 'configurationType', 'GoTestType')]:
        entries = [n for group in plugin.findall('extensions') if group.get('defaultExtensionNs') == namespace
                   for n in group.findall(tag) if n.get('implementation') == GO + name]
        if len(entries) != 1:
            raise ValueError('Missing or duplicate Go registration: ' + name)
    check_classes(plugin, classes, 'plugin.xml')
    for dependency in OPTIONAL:
        check_optional(jar, dependency, classes)

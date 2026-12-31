"""Host-only package Rename probe. Review real gopls edits before materializing the fixture."""
import json
from pathlib import Path
import subprocess
import tempfile
import threading
from urllib.parse import unquote, urlsplit

import refactoring_fixtures as f


def request(root, gopls, target):
    """Use a disposable stdio session outside the IDE. No server-initiated writes."""
    with tempfile.TemporaryFile() as log, subprocess.Popen(
            [gopls, 'serve'], cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log) as proc:
        def send(**fields):
            data = json.dumps(dict(jsonrpc='2.0', **fields)).encode()
            proc.stdin.write(f'Content-Length: {len(data)}\r\n\r\n'.encode() + data)
            proc.stdin.flush()

        def call(number, method, params):
            send(id=number, method=method, params=params)
            while True:
                size = 0
                while True:
                    line = proc.stdout.readline(4096)
                    if not line:
                        raise ValueError('gopls closed the LSP stream')
                    if not line.strip():
                        break
                    if line.lower().startswith(b'content-length:'):
                        size = int(line.split(b':', 1)[1])
                if not 0 < size <= 4_000_000:
                    raise ValueError('Invalid LSP message length')
                msg = json.loads(proc.stdout.read(size))
                if 'method' in msg:
                    if 'id' in msg:
                        send(id=msg['id'], error={'code': -32601, 'message': 'Unexpected client request'})
                    continue
                if msg.get('id') != number:
                    raise ValueError('Wrong LSP response ID')
                return msg

        timer = threading.Timer(60, proc.kill)
        timer.start()
        try:
            uri = (root / f.CODE).as_uri()
            workspace = {'workspaceEdit': {'documentChanges': True, 'resourceOperations': ['rename', 'delete', 'create']}}
            init = call(1, 'initialize', dict(processId=None, rootUri=root.as_uri(),
                        workspaceFolders=[dict(uri=root.as_uri(), name='b7')], capabilities={'workspace': workspace}))
            if 'result' not in init:
                raise ValueError('gopls initialization failed: ' + str(init.get('error')))
            send(method='initialized', params={})
            send(method='textDocument/didOpen', params=dict(textDocument=dict(
                uri=uri, languageId='go', version=1, text=f.SOURCE)))
            response = call(2, 'textDocument/rename', dict(textDocument=dict(uri=uri),
                            position=dict(line=1, character=8), newName=target))
            if 'error' in call(3, 'shutdown', None):
                raise ValueError('gopls shutdown failed')
            send(method='exit')
            proc.stdin.close()
            if proc.wait(timeout=10):
                raise ValueError('gopls exited abnormally')
            return response
        except (ValueError, OSError, subprocess.TimeoutExpired) as error:
            log.seek(0)
            raise ValueError(f'{error}: {log.read(1800).decode(errors="replace")}') from error
        finally:
            timer.cancel()
            if proc.poll() is None:
                proc.kill()


def rename_plan(root, before, edit, target):
    """Allow only the three text documents and the exact directory or two-file move."""
    def local(uri):
        u = urlsplit(uri)
        if u.scheme != 'file' or u.netloc or u.query or u.fragment:
            raise ValueError('Unexpected resource URI')
        path = unquote(u.path)
        if root.drive and path.startswith('/'):
            path = path[1:]
        return Path(path).relative_to(root).as_posix()

    sources = {f.CODE, 'calc/keep.go'}
    edits = {}
    moves = []
    deletes = []
    if edit.get('changes'):
        raise ValueError('Ambiguous package edits')
    for change in edit['documentChanges']:
        kind = change.get('kind')
        if kind == 'rename':
            moves.append((local(change['oldUri']), local(change['newUri'])))
        elif kind == 'delete':
            deletes.append(local(change['uri']))
        elif kind is None and 'textDocument' in change:
            name = local(change['textDocument']['uri'])
            if name in edits or name not in sources | {f.USE}:
                raise ValueError('Unexpected package edit')
            text = before[name]
            lines = text.splitlines(keepends=True)

            def offset(pos):
                line, col = pos['line'], pos['character']
                if not (0 <= line < len(lines) and 0 <= col <= len(lines[line].rstrip('\r\n'))):
                    raise ValueError('Invalid edit position')
                # All changed lines in this fixed module are ASCII. An earlier line contains an emoji.
                if not lines[line].isascii():
                    raise ValueError('Unexpected edit in fixture comment')
                return sum(map(len, lines[:line])) + col

            spans = [(offset(e['range']['start']), offset(e['range']['end']), e['newText'])
                     for e in change['edits']]
            limit = len(text)
            for start, end, replacement in sorted(spans, reverse=True):
                if not 0 <= start <= end <= limit:
                    raise ValueError('Overlapping package edits')
                text = text[:start] + replacement + text[end:]
                limit = start
            edits[name] = text
        else:
            raise ValueError('Unexpected resource operation')
        if any(change.get('options', {}).values()):
            raise ValueError('Unsafe resource options')
    pairs = {name: target + '/' + Path(name).name for name in sources}
    if not ((moves == [('calc', target)] and not deletes) or
            (sorted(moves) == sorted(pairs.items()) and deletes in ([], ['calc']))):
        raise ValueError('Missing or unexpected package move')
    expected = {name: before[name].replace('package calc', 'package ' + target) for name in sources}
    expected[f.USE] = before[f.USE].replace('/calc"', '/' + target + '"').replace('calc.', target + '.')
    if edits != expected:
        raise ValueError('Incomplete package declarations, imports or callers')
    return {pairs.get(name, name): edits.get(name, text) for name, text in before.items()}

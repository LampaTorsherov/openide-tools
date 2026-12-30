#!/usr/bin/env python3
"""Disposable Linux GUI fixture. Hold one real link completion or gopls startup."""
import fcntl
import os
from pathlib import Path
import subprocess
import sys


def hold(directory):
    # Only the first invocation is held. A replacement must be able to start
    # independently. The IDE owns the record lock, which dies with the JVM.
    try:
        with (directory / 'claim').open('x') as stream:
            stream.write(str(os.getpid()))
    except FileExistsError:
        return
    with (directory / 'lock').open('r+') as lock:
        (directory / 'ready.tmp').write_text(str(os.getpid()))
        (directory / 'ready.tmp').rename(directory / 'ready')
        fcntl.lockf(lock, fcntl.LOCK_EX)


def main():
    directory = Path(__file__).resolve().parent
    args = sys.argv[1:]
    server = directory / 'server'
    if server.is_symlink():
        executable = server.resolve(strict=True)
        if args == ['serve']:
            hold(directory)
        os.execv(executable, [str(executable), *args])
    # Never hold -V=full, preflight or a failed link. Forward the real tool's
    # output and status. A successful link is still private to the Go command.
    if Path(args[0]).name != 'link' or '-o' not in args:
        os.execv(args[0], args)
    status = subprocess.call(args)
    if status == 0:
        hold(directory)
    sys.exit(status)


if __name__ == '__main__':
    main()

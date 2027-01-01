"""Linux process controls for the acceptance helper, independent of any IDE."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest


@unittest.skipUnless(sys.platform == 'linux', 'Linux GUI fixture')
class GateTests(unittest.TestCase):
    def setUp(self):
        import fcntl
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.gate = self.root / 'gate'
        self.ready = self.root / 'ready'
        shutil.copyfile(Path(__file__).with_name('trust_gate.py'), self.gate)
        self.gate.chmod(0o700)
        self.lock = (self.root / 'lock').open('x+')
        self.addCleanup(self.lock.close)
        fcntl.lockf(self.lock, fcntl.LOCK_EX)

    def held(self, *args):
        process = subprocess.Popen([self.gate, *args], stdout=subprocess.DEVNULL)
        self.addCleanup(process.wait, timeout=5)
        self.addCleanup(process.kill)
        until = time.monotonic() + 5
        while not self.ready.exists() and process.poll() is None and time.monotonic() < until:
            time.sleep(.01)
        self.assertEqual(str(process.pid), self.ready.read_text())
        self.assertIsNone(process.poll())
        return process

    def test_link_held_only_on_success_and_released(self):
        link = self.root / 'link'
        link.symlink_to('/bin/false')
        self.assertEqual(subprocess.call([self.gate, link, '-o', 'unused'], timeout=5), 1)
        link.unlink()
        link.symlink_to('/bin/true')
        subprocess.run([self.gate, link, '-V=full'], check=True, timeout=5)
        self.assertFalse(self.ready.exists())
        child = self.held(link, '-o', 'unused')
        self.lock.close()
        self.assertEqual(child.wait(timeout=5), 0)

    def test_stop_requested_before_unlock_prevents_successful_link_return(self):
        link = self.root / 'link'
        link.symlink_to('/bin/true')
        child = self.held(link, '-o', 'unused')
        child.kill()
        # Release immediately, before waiting for termination, as in I57.
        self.lock.close()
        self.assertLess(child.wait(timeout=5), 0)

    def test_replacement_can_start_while_first_serve_is_held(self):
        (self.root / 'server').symlink_to('/bin/echo')
        self.assertEqual(subprocess.check_output([self.gate, 'version'], timeout=5), b'version\n')
        self.assertFalse(self.ready.exists())
        child = self.held('serve')
        self.assertEqual(subprocess.check_output([self.gate, 'serve'], timeout=5), b'serve\n')
        self.assertIsNone(child.poll())
        child.terminate()
        self.assertLess(child.wait(timeout=5), 0)

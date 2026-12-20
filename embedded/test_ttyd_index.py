"""ttyd page copy for Terminal. No Android device or network needed."""
import gzip
import hashlib
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

from embedded import ttyd_index

# ttyd 1.7.x as shipped in Android 16 Terminal's Debian image, shortened.
CLOSE = ('onSocketClose(e){console.log(`[ttyd] websocket connection closed with code: ${e.code}`);'
         'const{refreshToken:t,connect:i,doReconnect:s,overlayAddon:r}=this;'
         'if(r.showOverlay("Connection Closed"),this.dispose(),1e3!==e.code&&s)'
         'r.showOverlay("Reconnecting..."),t().then(i);else{r.showOverlay("Press ⏎ to Reconnect")}}')
PAGE = '<!DOCTYPE html><html><head><title>ttyd</title></head><body><script>class X{' + CLOSE + '}</script></body></html>'
UNIT = """[Unit]
Description=TTYD
After=syslog.target
[Service]
ExecStart=/usr/local/bin/ttyd --ssl --ssl-cert /etc/ttyd/server.crt --ssl-key /etc/ttyd/server.key --ssl-ca /mnt/internal/ca.crt -t disableLeaveAlert=true -W login -f droid
Restart=always
User=root
"""


def binary_with(page: str) -> bytes:
    # Another gzip stream first, as ttyd also embeds other data.
    return b'\x7fELF' + gzip.compress(b'not the page') + b'\0' * 64 + gzip.compress(page.encode()) + b'\0' * 16


class Page(unittest.TestCase):
    def test_finds_the_page_among_embedded_streams(self):
        self.assertEqual(ttyd_index.embedded_page(binary_with(PAGE)), PAGE)

    def test_binary_without_the_page_is_refused(self):
        with self.assertRaises(ValueError):
            ttyd_index.embedded_page(b'\x7fELF' + gzip.compress(b'<html>other</html>'))

    def test_watched_line_is_logged_only_for_a_normal_close(self):
        patched = ttyd_index.patch(PAGE)
        self.assertEqual(patched.count(ttyd_index.HOOKED), 1)
        self.assertIn('console.log(1e3===e.code?`[ttyd] websocket connection closed with code: ${e.code}`'
                      ':`[ttyd] websocket connection lost with code: ${e.code}`)', patched)
        # Everything else, including ttyd's own reconnect, is unchanged.
        rest = PAGE.replace(PAGE[PAGE.index('console.log('):PAGE.index(');const') + 1], '')
        self.assertEqual(patched.replace(patched[patched.index('console.log('):patched.index(');const') + 1], ''), rest)

    def test_page_with_no_or_two_close_logs_is_refused(self):
        with self.assertRaises(ValueError):
            ttyd_index.patch(PAGE.replace('connection closed', 'connection ended'))
        with self.assertRaises(ValueError):
            ttyd_index.patch(PAGE + PAGE)

    @unittest.skipUnless(subprocess.run(['sh', '-c', 'command -v node'], capture_output=True).returncode == 0,
                         'node not installed')
    def test_terminal_closes_the_tab_only_after_a_normal_close(self):
        # Terminal's terminal_disconnect.js against both pages, for a normal and a dropped close.
        hook = ('let closed=0;const TerminalApp={closeTab(){closed++}};'
                'const orig=console.log;console.log=function(){if(typeof arguments[0]==="string"&&'
                'arguments[0].startsWith("[ttyd] websocket connection closed with code: "))TerminalApp.closeTab()};')
        run = ('const x=new X();x.dispose=()=>{};x.doReconnect=true;'
               'x.overlayAddon={showOverlay(){}};x.refreshToken=()=>({then(){}});'
               'x.onSocketClose({code:CODE});process.stdout.write(String(closed));')
        for page, code, closed in [(PAGE, 1006, '1'), (PAGE, 1000, '1'),
                                   (ttyd_index.patch(PAGE), 1006, '0'), (ttyd_index.patch(PAGE), 1000, '1')]:
            script = page.split('<script>')[1].split('</script>')[0]
            out = subprocess.run(['node', '-e', hook + script + run.replace('CODE', str(code))],
                                 capture_output=True, text=True, check=True).stdout
            self.assertEqual(out, closed, (code, page is PAGE))


class Unit(unittest.TestCase):
    def test_vendor_command_is_kept_verbatim(self):
        self.assertEqual(ttyd_index.vendor_command(UNIT),
                         '/usr/local/bin/ttyd --ssl --ssl-cert /etc/ttyd/server.crt --ssl-key /etc/ttyd/server.key '
                         '--ssl-ca /mnt/internal/ca.crt -t disableLeaveAlert=true -W login -f droid')

    def test_unexpected_units_are_refused(self):
        for unit in [UNIT.replace('ExecStart=', 'ExecStartPre=/bin/true\nExecStart='
                                  '/usr/local/bin/ttyd -W login\nExecStart='),
                     UNIT.replace('/usr/local/bin/ttyd', '/usr/bin/login'),
                     UNIT.replace('--ssl ', '-I /tmp/index.html --ssl '),
                     '[Service]\nRestart=always\n']:
            with self.assertRaises(ValueError):
                ttyd_index.vendor_command(unit)

    def test_dropin_replaces_the_command_through_the_wrapper(self):
        text = ttyd_index.dropin('/usr/local/lib/poco/poco-ttyd', '/usr/local/bin/ttyd -W login -f droid')
        self.assertTrue(text.endswith('[Service]\nExecStart=\n'
                                      'ExecStart=/usr/local/lib/poco/poco-ttyd /usr/local/bin/ttyd -W login -f droid\n'))


class Install(unittest.TestCase):
    def test_writes_page_source_and_dropin(self):
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            (t / 'ttyd').write_bytes(binary_with(PAGE))
            (t / 'ttyd.service').write_text(UNIT)
            self.assertEqual(ttyd_index.main(['--binary', str(t / 'ttyd'), '--unit', str(t / 'ttyd.service'),
                                              '--out', str(t / 'out'), '--wrapper', '/w',
                                              '--dropin', str(t / 'd' / '50.conf')]), 0)
            self.assertEqual((t / 'out/index.html').read_text(), ttyd_index.patch(PAGE))
            self.assertEqual((t / 'out/index.html.source').read_text().strip(),
                             hashlib.sha256((t / 'ttyd').read_bytes()).hexdigest())
            self.assertIn('ExecStart=/w /usr/local/bin/ttyd --ssl', (t / 'd/50.conf').read_text())
            self.assertEqual(oct((t / 'out/index.html').stat().st_mode & 0o777), '0o644')

    def test_wrapper_serves_the_copy_only_for_its_own_binary(self):
        wrapper = Path(__file__).parent / 'guest-system' / 'ttyd' / 'poco-ttyd'
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            fake = t / 'ttyd'
            fake.write_text('#!/bin/sh\necho "$@"\n')
            fake.chmod(0o755)
            page = t / 'index.html'
            page.write_text('page')
            script = wrapper.read_text().replace('/var/lib/poco/ttyd/index.html', str(page))
            (t / 'w').write_text(script)
            run = lambda: subprocess.run(['sh', str(t / 'w'), str(fake), '-W', 'login'],
                                         capture_output=True, text=True, check=True).stdout.strip()
            self.assertEqual(run(), '-W login')
            (t / 'index.html.source').write_text(hashlib.sha256(fake.read_bytes()).hexdigest() + '\n')
            self.assertEqual(run(), f'-I {page} -W login')
            fake.write_text('#!/bin/sh\necho changed "$@"\n')
            self.assertEqual(run(), 'changed -W login')


if __name__ == '__main__':
    unittest.main()

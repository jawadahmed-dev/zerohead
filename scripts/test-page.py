"""Run the shipping helper with only a pipe, the display and a temporary profile root."""
import gzip
import io
import os
from pathlib import Path
import socketserver
import subprocess
import tempfile
import threading
import time
import psutil
from PIL import Image

program = Path('target/release/zerohead-page' + ('.exe' if os.name == 'nt' else '')).resolve()
out = Path('pictures')
out.mkdir(exist_ok=True)
print('Helper bytes, raw and gzip:', program.stat().st_size, len(gzip.compress(program.read_bytes())))
timeline = '''<style>article{margin:18px;border-left:3px solid var(--accent);padding-left:18px}
small{color:var(--muted)}h3{margin:4px 0 18px}</style><article>
<small>Monday · 8 June</small><h3>Confirm the order</h3>
<small>Wednesday · 10 June</small><h3>Pack the samples</h3>
<small>Friday · 12 June</small><h3>Deliver to the shop</h3></article>'''
calculator = '''<input id="n" value="3"><output id="total"></output>
<script>const n=document.getElementById('n');function sum(){document.getElementById('total').textContent='Total: '+n.value*5}
n.oninput=sum;sum();document.getElementById('total').style.display='block';document.getElementById('total').style.height='150px'</script>'''
seen = []
connections = set()


class Denied(socketserver.BaseRequestHandler):
    def handle(self):
        seen.append(self.client_address)


def draw(name, source, dark=0, printed=0, required=True, scale=1, cancel=False):
    raw = source.encode()
    request = f'440 {440*scale} 15 {dark} {printed} {len(raw)}\n'.encode() + raw
    with tempfile.TemporaryDirectory() as folder:
        env = {k: os.environ[k] for k in ['SystemRoot', 'WINDIR', 'LOCALAPPDATA', 'USERPROFILE', 'ProgramFiles(x86)',
                                         'DISPLAY', 'XAUTHORITY', 'XDG_RUNTIME_DIR', 'WAYLAND_DISPLAY'] if k in os.environ}
        env.update(TEMP=folder, TMP=folder, TMPDIR=folder)
        start = time.monotonic()
        with subprocess.Popen([program], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as p:
            root = psutil.Process(p.pid)
            children, peak, cpu = {}, [0], {}

            def sample():
                try:
                    processes = [root] + root.children(recursive=True)
                    children.update({proc.pid: proc for proc in processes})
                    peak[0] = max(peak[0], sum(proc.memory_info().rss for proc in processes))
                    for proc in processes:
                        times = proc.cpu_times()
                        cpu[proc.pid] = times.user + times.system
                        if os.name == 'nt':
                            for conn in proc.net_connections(kind='inet'):
                                if conn.raddr:
                                    connections.add((proc.name(), conn.raddr.port))
                except psutil.Error:
                    pass
                if p.poll() is None:
                    threading.Timer(.1, sample).start()

            sample()
            p.stdin.write(request)
            p.stdin.flush()
            if cancel:
                p.stdin.close()
            deadline = threading.Timer(11, p.kill)
            deadline.start()
            try:
                result = p.stdout.read(16777217)
                assert p.wait(timeout=2) == 0
            finally:
                deadline.cancel()
            elapsed = time.monotonic() - start
            print(name, 'seconds', round(elapsed, 3), 'peak MiB', peak[0] // 1048576, 'CPU seconds', round(sum(cpu.values()), 3), flush=True)
            assert elapsed < 10.5
            _, alive = psutil.wait_procs(list(children.values()), timeout=2)
            assert not [proc for proc in alive if proc.status() != psutil.STATUS_ZOMBIE], alive
        assert not list(Path(folder).glob('zerohead-page-*'))
    if not result:
        assert not required, name
        return
    assert required and not cancel, name
    image = Image.open(io.BytesIO(result)).convert('RGBA')
    assert image.width == 440 * scale and 1 <= image.height <= 4000 * scale
    if name == 'tall':
        assert image.height == 4000
    if name == 'calculator':
        assert image.height >= 150
    if required:
        assert any(lo != hi for lo, hi in image.getextrema()), 'blank image'
    (out / (name + '.png')).write_bytes(result)


for style in range(2):
    for theme in range(2):
        draw(f'timeline-{style}-{theme}', timeline, theme, style, scale=2)
draw('calculator', calculator)
draw('tall', '<div style="height:4000px">Start</div>')
draw('empty', '<div></div>', required=False)
draw('broken', '<script>throw Error()</script>', required=False)
draw('loop', '<script>for(;;){}</script>', required=False)
draw('memory', '<script>let a=[];for(;;)a.push(new Uint8Array(1048576).fill(7))</script>', required=False)
draw('closed', timeline, required=False, cancel=True)
with socketserver.TCPServer(('127.0.0.1', 0), Denied) as http, socketserver.UDPServer(('127.0.0.1', 0), Denied) as udp:
    for server in [http, udp]:
        threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f'http://127.0.0.1:{http.server_address[1]}/'
    draw('offline', f'''<p>Local content</p><script src="{url}script"></script><link rel="stylesheet" href="{url}style">
      <style>@import url({url}import);@font-face{{font-family:remote;src:url({url}font)}}p{{font-family:remote;background:url({url}background)}}</style>
      <img src="{url}image"><iframe src="{url}frame"></iframe><form action="{url}form"></form>
      <meta http-equiv="refresh" content="0;url={url}redirect"><link rel="dns-prefetch" href="{url}">
      <script>try{{fetch('{url}fetch')}}catch{{}}try{{new WebSocket('ws://127.0.0.1:{http.server_address[1]}')}}catch{{}}
      try{{document.forms[0].submit()}}catch{{}}try{{let pc=new RTCPeerConnection({{iceServers:[{{urls:'stun:127.0.0.1:{udp.server_address[1]}'}}]}});pc.createDataChannel('a');pc.createOffer().then(x=>pc.setLocalDescription(x))}}catch{{}}</script>''')
    http.shutdown()
    udp.shutdown()
    assert not seen, seen
if os.name == 'nt':
    print('Remote sockets sampled during WebView2 startup and capture (process and port):', sorted(connections))


# The window that stands in for the app while an update is put in place. It goes when the new app is there.
from PIL import ImageGrab
with tempfile.TemporaryDirectory() as folder:
    mark = Path(folder) / 'app-update.loader'
    mark.touch()
    with subprocess.Popen([program, '--updating', mark]) as p:
        ended = threading.Timer(30, p.kill)
        ended.start()
        try:
            share = 0
            until = time.monotonic() + 20
            while share < .4 and time.monotonic() < until:
                time.sleep(.5)
                screen = ImageGrab.grab().convert('RGB')
                x, y = screen.width // 2, screen.height // 2
                middle = screen.crop((x - 100, y - 100, x + 100, y + 100))
                near = sum(all(abs(a - b) < 14 for a, b in zip(pixel, (0x15, 0x14, 0x13))) for pixel in middle.getdata())
                share = near / 40000
            time.sleep(1)
            screen = ImageGrab.grab().convert('RGB')
            screen.save(out / 'loader.png')
            assert share >= .4, f'the loader is not on the screen: {share}'
            assert p.poll() is None, 'the loader did not stay'
            mark.unlink()
            assert p.wait(timeout=3) == 0
        finally:
            ended.cancel()
            if p.poll() is None:
                p.kill()
print('The loader came and went')

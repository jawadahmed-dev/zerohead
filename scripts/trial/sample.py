"""Make the Mac trial's paused example on a fresh GitHub runner, without a model or a browser."""
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

assert os.environ.get('GITHUB_ACTIONS') == 'true'
# In the order of the chat, so the last one is the first that is seen.
pages = [(str(uuid.uuid4()), *page) for page in (
    ('A page that hangs', 'It never finishes, on purpose. The app has to stay usable.',
     '<h1>This page hangs</h1><p>Its script never ends.</p><script>for(;;){}</script>'),
    ('Bread calculator', 'Change the number of loaves to see the price.',
     '''<main><h1>Bread calculator</h1><p>One loaf is 5 euros.</p>
        <label for="loaves">Loaves</label> <input id="loaves" type="number" value="3"> <button id="more">One more</button>
        <h2 id="total">15 euros</h2></main>
        <script>const loaves=document.getElementById('loaves'),total=document.getElementById('total');
        function sum(){total.textContent=loaves.value*5+' euros'}
        loaves.addEventListener('input',sum);
        document.getElementById('more').addEventListener('click',()=>{loaves.value=Number(loaves.value)+1;sum()});sum()</script>'''),
    ('The morning orders', 'A sample page. Open it to see what sold.',
     '''<main>
        <p>THE SAMPLE SHOP</p><h1>Morning orders</h1><p>24 loaves sold before noon</p>
        <h2>15 sourdough</h2><p>9 rye</p><hr><p>4 more loaves than yesterday.</p>
        <p>Sample figures from Ada. No order was placed.</p></main>'''),
)]
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp) / 'data'
    subprocess.run([Path(sys.argv[1]).resolve(), '--home', root, 'company', 'import', 'personal-voice-notes',
                    '--name', 'The sample shop', '--yes'], cwd=tmp, check=True,
                   env={'HOME': tmp, 'PATH': '/usr/bin:/bin', 'ZEROHEAD_TELEMETRY': '0'})
    instance = root / 'instance.sqlite'
    with sqlite3.connect(instance) as db:
        company, = db.execute('SELECT id FROM companies').fetchone()
        db.execute('DELETE FROM server_identity')  # Each installation makes its own.
        assert not db.execute('SELECT 1 FROM account').fetchone()
    db.close()
    folder = root / 'companies' / company
    data = folder / 'company.sqlite'
    with sqlite3.connect(data) as db:
        agent, = db.execute("SELECT id FROM agents WHERE name='Ada' AND status='paused'").fetchone()
        now = int(time.time() * 1000)
        main = db.execute('SELECT task_id FROM bot_chats WHERE is_main=1 AND agent_id=?', (agent,)).fetchone()
        chat = main[0] if main else str(uuid.uuid4())
        if not main:
            db.execute("""INSERT INTO tasks(id,number,title,status,kind,priority,assignee_agent_id,created_by,created_at,updated_at,last_message_at)
                VALUES (?,(SELECT coalesce(max(number),0)+1 FROM tasks),'Ada','in_progress','chat','medium',?,'user',?,?,?)""",
                       (chat, agent, now, now, now))
        for later, (card, title, about, _) in enumerate(pages):
            payload = dict(kind='page', title=title, about=about, pictures=[])
            db.execute("""INSERT INTO ui_blocks(id,company_id,run_id,assistant_thread_id,agent_id,kind,status,payload_json,entity_hashes_json,created_at)
                       VALUES (?,?,?,?,?,'page','active',?,'{}',?)""", (card, company, str(uuid.uuid4()), chat, agent, json.dumps(payload), now + later))
            assert db.execute("SELECT 1 FROM bot_chat_entries WHERE kind='card' AND ref_id=?", (card,)).fetchone()
        assert not db.execute('SELECT 1 FROM runs').fetchone()
    db.close()
    with zipfile.ZipFile(sys.argv[2], 'x', compression=zipfile.ZIP_DEFLATED) as sample:
        for dbfile in (instance, data):
            assert not Path(str(dbfile) + '-wal').exists()
            sample.write(dbfile, dbfile.relative_to(root))
        for card, _, _, source in pages:
            sample.writestr(f'companies/{company}/attachments/pages/{card}/source', source)

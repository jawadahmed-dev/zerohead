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
    card = str(uuid.uuid4())
    with sqlite3.connect(data) as db:
        agent, = db.execute("SELECT id FROM agents WHERE name='Ada' AND status='paused'").fetchone()
        now = int(time.time() * 1000)
        main = db.execute('SELECT task_id FROM bot_chats WHERE is_main=1 AND agent_id=?', (agent,)).fetchone()
        chat = main[0] if main else str(uuid.uuid4())
        if not main:
            db.execute("""INSERT INTO tasks(id,number,title,status,kind,priority,assignee_agent_id,created_by,created_at,updated_at,last_message_at)
                VALUES (?,(SELECT coalesce(max(number),0)+1 FROM tasks),'Ada','in_progress','chat','medium',?,'user',?,?,?)""",
                       (chat, agent, now, now, now))
        payload = dict(kind='page', title='The morning orders', about='A sample page. Open it to see what sold.', pictures=[])
        db.execute("""INSERT INTO ui_blocks(id,company_id,run_id,assistant_thread_id,agent_id,kind,status,payload_json,entity_hashes_json,created_at)
                   VALUES (?,?,?,?,?,'page','active',?,'{}',?)""", (card, company, str(uuid.uuid4()), chat, agent, json.dumps(payload), now))
        assert db.execute("SELECT 1 FROM bot_chat_entries WHERE kind='card' AND ref_id=?", (card,)).fetchone()
        assert not db.execute('SELECT 1 FROM runs').fetchone()
    db.close()
    with zipfile.ZipFile(sys.argv[2], 'x', compression=zipfile.ZIP_DEFLATED) as sample:
        for dbfile in (instance, data):
            assert not Path(str(dbfile) + '-wal').exists()
            sample.write(dbfile, dbfile.relative_to(root))
        sample.writestr(f'companies/{company}/attachments/pages/{card}/source', '''<main>
        <p>THE SAMPLE SHOP</p><h1>Morning orders</h1><p>24 loaves sold before noon</p>
        <h2>15 sourdough</h2><p>9 rye</p><hr><p>4 more loaves than yesterday.</p>
        <p>Sample figures from Ada. No order was placed.</p></main>''')

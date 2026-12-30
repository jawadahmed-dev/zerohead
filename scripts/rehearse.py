"""The two stand-ins become healthy at the measured offsets from dispatch."""
import datetime as dt
import os
import sys

from release_deploy import wait
from release_stage import api, timestamp

run = 'actions/runs/' + os.environ['GITHUB_RUN_ID']
start = timestamp(api(run)['created_at'])
seconds = {'connect': 100, 'site': 98}

if sys.argv[1] == 'wait':
    def ready(service, head):
        return (dt.datetime.now(dt.timezone.utc) - start).total_seconds() >= seconds[service]
    wait(seconds, os.environ['GITHUB_SHA'], probe=ready)
else:
    jobs = api(run + '/jobs?filter=latest&per_page=100')['jobs']
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a') as f:
        def say(line):
            print(line)
            print(line, file=f)
        say('| Job | Start (s) | Finish (s) | Duration (s) | Result |')
        say('|---|---:|---:|---:|---|')
        for service, duration in seconds.items():
            say(f'| {service} stand-in | 0 | {duration} | {duration} | simulated |')
        end = []
        for job in jobs:
            if not job['completed_at'] or not job['started_at'] or job['conclusion'] == 'skipped':
                continue
            a, b = [round((timestamp(job[k]) - start).total_seconds()) for k in ('started_at', 'completed_at')]
            name = job['name'].split(' / ')[-1]
            say(f"| {name} | {a} | {b} | {b-a} | {job['conclusion']} |")
            if name.startswith('Upload ') and job['conclusion'] == 'success':
                end.append(b)
        say(f'\n{len(end)}/7 uploads. Last finished at +{max(end, default=0)}s. Local bucket; add real network time per upload wave.')
        if len(end) != 7:
            sys.exit('Incomplete rehearsal')

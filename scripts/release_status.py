"""Public pointers and readiness for a remote branch, including its Android build."""
import argparse
import base64
from concurrent.futures import ThreadPoolExecutor
import json
import re
import sys
import time
from urllib.parse import quote
from urllib.request import Request, urlopen

from release_stage import ERRORS, SYSTEMS, api, require, select, versions


def public(item):
    host = 'https://zerohead.app/'
    url = {'Connect': 'https://connect.zerohead.app/health', 'Website': host}.get(item, host + 'download/latest/' + item)
    # Cloudflare turns the name away that Python sends by itself (error 1010).
    try:
        request = Request(url + '?check=' + str(time.time_ns()), headers={'x-zerohead-check': '1', 'User-Agent': 'zerohead-release'})
        with urlopen(request, timeout=10) as response:
            if item == 'Website':
                return 'build ' + response.headers['X-Zerohead-Build']
            data = response.read(65536).decode()
        if item == 'Connect':
            require(json.loads(data)['ok'] is True, 'unhealthy')
            return 'ok'
        if item.endswith('.json'):
            doc = json.loads(data)
            target = item[8:-5].replace('macos', 'darwin')
            update = doc['platforms'][target]
            require(update['signature'] and '/releases/' + doc['zerohead'] + '/' in update['url'], 'missing bridge')
            return doc['zerohead'] + ' (app ' + doc['version'] + ')'
        values = re.findall(r'^version=([0-9]+\.[0-9]+\.[0-9]+)$', data, re.M)
        require(len(values) == 1, 'missing version')
        return values[0]
    except ERRORS as error:
        return 'unknown: ' + str(error)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('branch')
    parser.add_argument('stage', nargs='?', default='')
    args = parser.parse_args()
    head = api('git/ref/heads/' + quote(args.branch))['object']['sha']

    def read(path):
        return base64.b64decode(api(f'contents/{path}?ref={head}')['content']).decode()
    expected = versions(read)
    items = ['Connect', 'Website', 'android']
    for system in SYSTEMS:
        items.extend([system, 'desktop-' + system, 'desktop-' + system + '.json'])
    print(f'{args.branch} @ {head}')
    print(f'{"Service or latest/":<32} {"Public now":<36} Branch')
    with ThreadPoolExecutor(max_workers=6) as pool:
        for item, value in zip(items, pool.map(public, items)):
            wanted = expected[1] + ' build ' + expected[2] if item == 'android' else expected[0]
            print(f'{item:<32} {value:<36} {wanted if item not in items[:2] else ""}')
    try:
        run, _ = select(head, expected, args.stage)
    except ERRORS as error:
        print(f'{"Stage " + args.stage:<32} {"NOT READY":<36} {error}')
        sys.exit(1)
    print(f'{"Stage " + str(run):<32} {"7/7 ready":<36} fits')


if __name__ == '__main__':
    main()

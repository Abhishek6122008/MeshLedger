"""Black-box checks against the isolated smoke container."""
import json
import sys
import time
import urllib.error
import urllib.request

base, origin = sys.argv[1:]


def post(body, expected=200, source=origin):
    time.sleep(.55)
    request = urllib.request.Request(base + '/play', body.encode(),
                                     {'Origin': source, 'Content-Type': 'text/plain'})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            assert expected == response.status
            assert response.headers['Access-Control-Allow-Origin'] == origin
            assert response.headers['Cache-Control'] == 'no-store'
            return response.read().decode()
    except urllib.error.HTTPError as error:
        assert error.code == expected, (error.code, expected)


post('- bad', 403, 'https://evil.example')
post('x' * 161, 400)
post('- PAY 251', 400)
post('- PAY 0', 400)
post('unknown SYNC', 410)
session = json.loads(post('- PAY 80'))
token = session['token']
packet = session['view']['id']


def run(command):
    return json.loads(post(token + ' ' + command))['view']


assert run('SYNC')['journal'] == []
assert sum(run('GOSSIP')['devices'].values()) == 4
view = run('SYNC')
assert view['balanced'] and view['alice'] == 920 and view['bob'] == 80
assert [entry['id'] for entry in view['journal']] == [packet, packet]
assert view['journal'][0]['debit'] == view['journal'][1]['credit'] == 80
again = run('REPLAY')
assert again['event'].startswith('DUPLICATE') and again['journal'] == view['journal']
assert again['balanced'] and again['alice'] == 920
assert json.loads(post('- REPLAY'))['view']['journal'] == []
assert 'isolated conflicts: 0 · after exchange: 1' in run('ATTACK')['event']

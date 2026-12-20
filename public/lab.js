'use strict';
const $ = selector => document.querySelector(selector);
const statusLine = $('#status');
const input = $('input');
let token = '-', busy = false;
function logEvent(line) {
    const log = $('#log');
    if (!log.children.length) log.replaceChildren();
    const event = document.createElement('div');
    const time = document.createElement('time');
    time.textContent = new Date().toTimeString().slice(0, 8);
    event.append(time, line);
    log.prepend(event);
    if (log.children.length > 60) log.lastChild.remove();
    log.scrollTop = 0;
}

async function send(command, signal) {
    if (busy) return;
    busy = true;
    const started = performance.now();
    const enabled = [...document.querySelectorAll('#lab button:enabled')];
    enabled.forEach(b => b.disabled = true);
    statusLine.textContent = 'Sending…';
    const waking = setTimeout(() => {
        statusLine.textContent = 'Waiting for Render · waking can take two minutes…';
    }, 1500);
    let result;
    try {
        const response = await fetch(api + '/play', {
            method: 'POST', body: token + ' ' + command, credentials: 'omit',
            signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(120000)]) : AbortSignal.timeout(120000), redirect: 'error'
        });
        if (!response.ok) {
            statusLine.textContent = ({
                400: 'Check command, limits and arguments.',
                403: 'Origin blocked by the demo.',
                410: 'Session expired or capacity reached. Start a new session later.',
                429: 'Shared rate limit · wait a second and try again.'
            })[response.status] || 'Service unavailable · check state before repeating a write.';
            return;
        }
        result = await response.text();
        statusLine.textContent = 'HTTP round trip · ' + Math.round(performance.now() - started) + ' ms including server work';
        // Never retry an ambiguous write on a sleeping or disconnected service.
    } catch {
        statusLine.textContent = 'Connection interrupted or waking · outcome unknown. Check before repeating a write.';
    } finally {
        clearTimeout(waking);
        enabled.forEach(b => b.disabled = false);
        busy = false;
    }
    if (result) {
        try { render(result, command); return result; }
        catch { statusLine.textContent = "Unexpected reply. Check service version before repeating."; }
    }
}

function render(result, command) {
    const data = JSON.parse(result);
    token = data.token;
    const v = data.view;
    const duplicate = v.event.startsWith('DUPLICATE');
    const outcome = $('#outcome');
    outcome.classList.toggle('warning', duplicate);
    outcome.textContent = duplicate ? 'Replay blocked · no new entries' : ({
        Offline: 'Encrypted · awaiting gossip',
        Relayed: 'Bridge ready · awaiting sync',
        Posted: 'Settled · fingerprint claimed'
    })[v.stage] || 'No packet sealed';
    $('#check').classList.toggle('warning', !v.balanced);
    $('#mesh').classList.toggle('sending', command === 'GOSSIP' && v.stage === 'Relayed');
    $('#stage').textContent = v.stage;
    $('#packet').textContent = v.id ? 'Packet · ' + v.id : 'No payment in flight';
    logEvent(v.event + (v.id && command !== 'ATTACK' ? ' · ' + v.id.slice(0, 8) : ''));
    $('#balances').children[0].textContent = 'Alice ₹' + v.alice;
    $('#balances').children[1].textContent = 'Bob ₹' + v.bob;
    $('#check').textContent = (v.balanced ? 'Balanced' : 'Mismatch') + ' · ₹' + (v.alice + v.bob);
    $('tbody').replaceChildren();
    if (!v.journal.length) {
        const empty = $('tbody').insertRow().insertCell();
        empty.colSpan = 4;
        empty.textContent = 'Sync a packet to post both entries.';
    }
    for (const entry of v.journal.slice().reverse()) {
        const row = $('tbody').insertRow();
        row.title = entry.id;
        for (const field of [entry.id.slice(0, 8), entry.account, entry.debit || '–', entry.credit || '–'])
            row.insertCell().textContent = field;
    }
    $('form button').disabled = ['Offline', 'Relayed'].includes(v.stage);
    const next = {Offline: 'GOSSIP', Relayed: 'SYNC', Posted: 'REPLAY'}[v.stage];
    document.querySelectorAll('#actions button').forEach(b => {
        b.disabled = next !== b.dataset.op;
        b.classList.toggle('primary', !b.disabled);
    });
    $('#mesh').classList.toggle('active', !!v.devices['phone-bridge']);
    document.querySelectorAll('#mesh button').forEach((node, i) => {
        const has = v.devices['phone-' + ['alice','stranger1','stranger2','bridge'][i]];
        node.removeAttribute('aria-pressed');
        node.classList.toggle('held', !!has);
        node.textContent = ['Alice','Relay 1','Relay 2','Bridge'][i] + (has ? ' • 1' : '');
    });
}
$('form').onsubmit = event => {
    event.preventDefault();
    send('PAY ' + input.valueAsNumber);
};
document.querySelectorAll('[data-op]').forEach(b => b.onclick = () => send(b.dataset.op));

document.querySelectorAll('#mesh button').forEach((node, index) => {
    node.onclick = () => {
        document.querySelectorAll('#mesh button').forEach(b => b.setAttribute('aria-pressed', b === node));
        const role = [
            'Alice · offline origin · seals a packet with hop limit 5',
            'Relay 1 · offline peer · carries ciphertext without decrypting it',
            'Relay 2 · offline peer · ignores previously seen packet IDs',
            'Bridge · internet access · uploads on Sync'
        ][index];
        const held = node.classList.contains('held');
        $('#packet').textContent = role + (held ? (index ? ' · 1 copy, TTL 4' : ' · 1 original, TTL 5') : ' · empty');
    };
});

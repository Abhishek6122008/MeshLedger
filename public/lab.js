'use strict';
const $ = selector => document.querySelector(selector);
const statusLine = $('#status');
const input = $('input');
let token = '-', busy = false;
function logEvent(line) {
    const log = $('#log');
    if (!log.querySelector('.event')) log.replaceChildren();
    const event = document.createElement('div');
    const time = document.createElement('time');
    time.textContent = new Date().toTimeString().slice(0, 8);
    event.className = 'event';
    time.className = 'stamp';
    const icon = document.createElement('span');
    icon.className = 'icon';
    icon.textContent = '•';
    const description = document.createElement('span');
    description.textContent = line;
    event.append(icon, description, time);
    log.prepend(event);
    if (log.children.length > 60) log.lastChild.remove();
    log.scrollTop = 0;
}

async function send(command, signal) {
    if (busy) return;
    busy = true;
    const started = performance.now();
    const enabled = [...document.querySelectorAll('#lab button:enabled, #attack:enabled')];
    enabled.forEach(b => b.disabled = true);
    statusLine.removeAttribute?.('data-error');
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
            statusLine.setAttribute?.('data-error', '');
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
        statusLine.setAttribute?.('data-error', '');
        statusLine.textContent = 'Connection interrupted or waking · outcome unknown. Check before repeating a write.';
    } finally {
        clearTimeout(waking);
        enabled.forEach(b => b.disabled = false);
        busy = false;
    }
    if (result === undefined) return;
    try {
        render(result, command);
        return result;
    } catch {
        statusLine.setAttribute?.('data-error', '');
        statusLine.textContent = 'Unexpected reply. Check service version before repeating.';
    }
}

function render(result, command) {
    const data = JSON.parse(result);
    const v = data.view;
    if (!data.token || typeof v?.event !== 'string' || !v.devices || !Array.isArray(v.journal)
        || !Number.isInteger(v.alice) || !Number.isInteger(v.bob)) throw Error('Invalid response');
    token = data.token;
    const duplicate = v.event.startsWith('DUPLICATE');
    $('#stage').textContent = duplicate ? 'Replay blocked' : ({
        Offline: 'Sealed offline', Relayed: 'Bridge ready', Posted: 'Settled'
    })[v.stage] || 'Awaiting payment';
    $('#stage').classList.toggle('good', v.stage === 'Posted');
    $('#check').classList.toggle('good', v.balanced);
    $('#packet').textContent = v.id ? 'Packet ' + v.id : 'No packet sealed';
    logEvent(v.event + (v.id && command !== 'ATTACK' ? ' · ' + v.id.slice(0, 8) : ''));
    $('#alice').textContent = '₹' + v.alice.toLocaleString('en-IN');
    $('#bob').textContent = '₹' + v.bob.toLocaleString('en-IN');
    $('#check').textContent = (v.balanced ? 'Balanced' : 'Mismatch') + ' · ₹' + (v.alice + v.bob).toLocaleString('en-IN');
    $('#entries').replaceChildren();
    if (!v.journal.length) {
        const empty = $('#entries').insertRow().insertCell();
        empty.colSpan = 4;
        empty.textContent = 'Sync a packet to post both entries.';
    }
    for (const entry of v.journal.slice().reverse()) {
        const row = $('#entries').insertRow();
        row.title = entry.id;
        for (const field of [entry.id.slice(0, 8), entry.account, entry.debit || '–', entry.credit || '–'])
            row.insertCell().textContent = field;
    }
    $('form button').disabled = ['Offline', 'Relayed'].includes(v.stage);
    const next = {Offline: 'GOSSIP', Relayed: 'SYNC', Posted: 'REPLAY'}[v.stage];
    document.querySelectorAll('#actions [data-op]').forEach(b => {
        b.disabled = next !== b.dataset.op;
        b.classList.toggle('primary', !b.disabled);
        b.classList.toggle('secondary', b.disabled);
    });
    showNetwork(v.devices, v.stage, duplicate);
    if (command === 'ATTACK' && !$('#tour').open) {
        $('#conflict p').textContent = v.event;
        $('#conflict').showModal();
    }
}

$('form').onsubmit = event => {
    event.preventDefault();
    send('PAY ' + input.valueAsNumber);
};
document.querySelectorAll('[data-op]').forEach(b => b.onclick = () => send(b.dataset.op));

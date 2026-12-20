const devices = [...document.querySelectorAll('.device')];
const queues = ['alice', 'stranger1', 'stranger2', 'bridge'];

function inspectDevice(node) {
    devices.forEach(device => {
        device.classList.toggle('selected', node === device);
        device.setAttribute('aria-pressed', String(node === device));
    });
    const role = [
        'Offline sender · seals the payment',
        'Forwards encrypted copies without reading them',
        'Ignores packet IDs it has seen before',
        'Internet access · uploads on Sync'
    ][node.dataset.device];
    $('#insname').textContent = node.querySelector('strong').textContent + ' · Queue';
    $('.inspect small').textContent = role;
    const badge = node.querySelector('.packet');
    $('#insqueue').textContent = badge.hidden ? 'Empty' :
        node === devices[0] ? '1 original · TTL 5' : badge.textContent + ' copy · TTL 4';
}

function showNetwork(counts, stage, duplicate) {
    const phase = duplicate ? 4 : ['Ready','Offline','Relayed','Posted'].indexOf(stage);
    document.querySelectorAll('.flowstep').forEach((step, index) => {
        step.classList.toggle('done', index < phase);
        step.classList.toggle('active', index === phase);
        step.querySelector('.num').textContent = index < phase ? '✓' : index + 1;
        if (index === phase) step.setAttribute('aria-current', 'step');
        else step.removeAttribute('aria-current');
    });
    let total = 0;
    devices.forEach((node,i) => {
        const count = counts['phone-' + queues[i]] || 0;
        total += count;
        const badge = node.querySelector('.packet');
        badge.hidden = !count;
        badge.textContent = count;
        node.classList.toggle('active', count > 0);
        node.classList.toggle('done', count > 0 && phase >= 3);
    });
    $('#copies').textContent = total + (total === 1 ? ' packet' : ' copies') + ' in mesh';
    inspectDevice($('.device.selected'));
}
devices.forEach(node => node.onclick = () => inspectDevice(node));
$('#conflict button').onclick = () => $('#conflict').close();

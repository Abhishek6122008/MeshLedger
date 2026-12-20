(() => {
    // Pace tour commands against the shared two-per-second admission limit.
    let last = 0;
    async function request(command, signal, status) {
        await new Promise(resolve => setTimeout(resolve, Math.max(0, last + 600 - Date.now())));
        signal.throwIfAborted();
        status(command + ' · The first request may take up to two minutes.');
        const result = await send(command, signal);
        last = Date.now();
        signal.throwIfAborted();
        if (!result) throw Error(statusLine.textContent + ' Restart for a fresh session if needed.');
        return result;
    }

    function verify(ok) {
        if (!ok) throw Error('The result differs from the example. Restart to try with fresh data.');
    }
    const initial = ["#stage","#outcome","#check","#packet","#log","#balances","tbody"].map(selector => {
        const node = $(selector), snapshot = node.cloneNode(true);
        return () => node.replaceChildren(...snapshot.cloneNode(true).childNodes);
    });
    let packet;
    function reset() {
        token = '-';
        packet = null;
        initial.forEach(restore => restore());
        statusLine.textContent = 'Tour · Fresh session';
        input.value = '80';
        $('form button').disabled = false;
        $('#mesh').classList.remove('active', 'sending');
        $('#outcome').classList.remove('warning');
        document.querySelectorAll('#actions button').forEach(button => {
            button.disabled = true;
            button.classList.remove('primary');
        });
        document.querySelectorAll('#mesh button').forEach(button => {
            button.classList.remove('held');
            button.removeAttribute('aria-pressed');
            button.textContent = button.textContent.split(' •')[0];
        });
    }
    function perform(command, check, summary) {
        return async (signal, status) => {
            const {view} = JSON.parse(await request(command, signal, status));
            verify(view.balanced && view.id && (command === 'PAY 80' || view.id === packet) && check(view));
            packet = view.id;
            return summary;
        };
    }
    const posted = v => v.stage === 'Posted' && v.alice === 920 && v.bob === 80 &&
        v.journal.length === 2 && v.journal.every(e => e.id === v.id) &&
        v.journal.some(e => e.account === 'Alice' && e.debit === 80) &&
        v.journal.some(e => e.account === 'Bob' && e.credit === 80);

    window.guide = {reset, steps: [
        {title:'Can Alice pay without a signal?', target:'#mesh',
         text:'Usually a bank must check the balance and approve a payment online. Here, Alice can send instructions now and settle later. Next starts a fresh session.',
         detail:'This website needs internet to simulate offline phones. The demo uses a fresh, temporary ledger. No real money moves.'},
        {title:'Seal ₹80 for Bob', target:'form', resultTarget:'#mesh',
         text:'Only the payment service can open Alice’s sealed envelope. Your first payment may take a minute or two while Render wakes up the demo server.',
         detail:'The server creates an encrypted packet on behalf of the simulated phone.',
         action:'Create ₹80 payment', run:perform('PAY 80', v => v.stage === 'Offline' && v.devices['phone-alice'] && v.alice === 1000 && !v.journal.length,
            'Alice has a sealed payment. Her ₹1,000 is still untouched.')},
        {title:'Pass the envelope along', target:'#mesh',
         text:'Nearby phones copy the sealed payment without reading it. This way of sharing is called gossip.',
         detail:'In this four-device model all three neighbors are in range. Packet IDs and a hop limit keep copies from circulating forever.',
         action:'Forward to nearby phones', run:perform('GOSSIP', v => v.stage === 'Relayed' &&
            ['stranger1','stranger2','bridge'].every(n => v.devices['phone-' + n]),
            'Both relays and the bridge now hold copies of the same payment.')},
        {title:'One phone has internet', target:'#mesh button:last-child',
         text:'The bridge is a phone that can reach the payment service. It can upload Alice’s envelope even while her own phone stays offline.',
         detail:'Receiving a copy is separate from uploading it. The service still needs to check for earlier uploads.'},
        {title:'Move the money once', target:'[data-op="SYNC"]', resultTarget:'.journal',
         text:'Sync sends the payment to the service. Look for two matching entries in the ledger, the record of money moving.',
         detail:'This session posts to memory. The full system uses a database.',
         action:'Sync and settle', run:perform('SYNC', v => posted(v) && v.event.startsWith('FIRST'),
            'Alice’s ₹80 debit leaves ₹920. Bob’s ₹80 credit brings him to ₹80. Together they still have ₹1,000.')},
        {title:'What if another copy arrives?', target:'[data-op="REPLAY"]', resultTarget:'#outcome',
         text:'Upload the exact same envelope again. Watch whether Alice pays twice.',
         detail:'The service claims a fingerprint of the encrypted bytes. It recognizes the same bytes while that claim is retained.',
         action:'Resubmit payment', run:perform('REPLAY', v => posted(v) && v.event.startsWith('DUPLICATE'),
            'The service recognized the copy. Alice still has ₹920 and there are still just two entries.')},
        {title:'Two promises, only ₹100', target:'#log',
         text:'In a separate test, a device promises ₹80 each to Bob and Carol from the same ₹100. Compare their signed receipts.',
         detail:'Two different payments reuse the same device key and sequence number. Each group sees only one until they exchange signed records.',
         action:'Create and compare receipts', run:perform('ATTACK', v => posted(v) && v.event.includes('isolated conflicts: 0 · after exchange: 1'),
            'Alone, neither group saw a problem. Together they found one conflict. Detection can come too late to prevent a loss.')},
        {title:'What held up in testing?', target:'#results table',
         text:'Across three servers, each recorded run caught all 1,000 repeat deliveries. In separate simulations, blocking known offenders cut losses 85–86%. First-time fraud still got through.',
         detail:'Each run sent 500 payments three times. Some originals were rejected. The loss study used 5,000 simulated users over seven days. Real behavior and mistaken blocks could change the results.'}
    ]};
})();

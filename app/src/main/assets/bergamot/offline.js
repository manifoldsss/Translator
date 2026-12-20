'use strict';

// Only the local Android message port supplies text. It is data, never markup or script.
window.addEventListener('message', event => {
    const port = event.ports[0];
    let worker, direction;
    let serial = 0;

    function call(name, args, transfer = []) {
        const id = ++serial;
        return new Promise((resolve, reject) => {
            worker.onerror = () => reject(new Error('runtime'));
            worker.onmessage = event => {
                const reply = event.data;
                if (reply.id !== id || reply.error) reject(new Error(name));
                else resolve(reply.result);
            };
            worker.postMessage({id, name, args}, transfer);
        });
    }

    async function bytes(file) {
        const response = await fetch(file);
        if (!response.ok) throw new Error('asset');
        return response.arrayBuffer();
    }

    async function prepare(pair) {
        const key = pair.from + pair.to;
        if (direction === key) return;
        if (worker) worker.terminate();
        direction = null;
        worker = new Worker('translator-worker.js');
        await call('initialize', [{useNativeIntGemm: false, cacheSize: 0}]);
        const files = ['model.' + key + '.intgemm.alphas.bin', 'lex.50.50.' + key + '.s2t.bin'];
        if (key === 'enzh') files.push('srcvocab.enzh.spm', 'trgvocab.enzh.spm');
        else files.push('vocab.zhen.spm');
        const buffers = await Promise.all(files.map(bytes));
        await call('loadTranslationModel', [pair, {
            model: buffers[0], shortlist: buffers[1], vocabs: buffers.slice(2)
        }], buffers);
        direction = key;
    }

    port.onmessage = async event => {
        try {
            const {from, text} = JSON.parse(event.data);
            const pair = {from, to: from === 'zh' ? 'en' : 'zh'};
            await prepare(pair);
            const lines = text.split(/(\r\n|\r|\n)/);
            const texts = lines.filter(line => line.trim()).map(text => ({text, html: false, qualityScores: false}));
            const translated = await call('translate', [{models: [pair], texts}]);
            let i = 0;
            const answer = lines.map(line => {
                if (!line.trim()) return line;
                const value = translated[i++].target.text.trim();
                if (!value) throw new Error('empty');
                return value;
            }).join('');
            port.postMessage(JSON.stringify({answer}));
        } catch (error) {
            port.postMessage(JSON.stringify({failed: true}));
        }
    };
}, {once: true});

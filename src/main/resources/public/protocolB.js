// Protocol B transport: HTTP REST (send/auth/ping) + Server-Sent Events (receive)
// Shared transport interface:
//   connect(creds, lastSeq), send(message), close(), abort()
//   callbacks: onFrame(msg), onOpen(), onDown()

function generateSid() {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
        return crypto.randomUUID();
    }
    // Plain-HTTP fallback (crypto.randomUUID requires secure context on mobile browsers)
    return 'sid-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 12)
        + '-' + Math.random().toString(36).slice(2, 10);
}

// One stable sid per page load, per contract Section 8.2 / GUI-CP3
const PAGE_SID = generateSid();

export function createProtocolBTransport({ onFrame, onOpen, onDown }) {
    let es = null;
    let pingTimer = null;
    let token = null;
    let gen = 0;
    let closedByUser = false;
    let downFired = false;

    function stopTimersAndStream() {
        if (pingTimer) {
            clearInterval(pingTimer);
            pingTimer = null;
        }
        if (es) {
            const old = es;
            es = null;
            old.onopen = old.onerror = null;
            try { old.close(); } catch (_) {}
        }
    }

    function fireDown(myGen) {
        if (myGen !== gen || closedByUser || downFired) return;
        downFired = true;
        stopTimersAndStream();
        if (onDown) onDown();
    }

    function startPingTimer(myGen) {
        if (pingTimer) {
            clearInterval(pingTimer);
        }
        // Keepalive ping every 3 s once stream is open; 404 means server evicted sid -> reopen stream,
        // 401 means token is no longer valid -> notify app via ERROR and stop reconnecting.
        pingTimer = setInterval(async () => {
            if (myGen !== gen || closedByUser || !token) return;
            if (!es || es.readyState !== EventSource.OPEN) return;
            try {
                const res = await fetch('/api/b/ping', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json; charset=utf-8' },
                    body: JSON.stringify({ type: 'PONG', token, sid: PAGE_SID })
                });
                if (myGen !== gen) return;
                if (res.status === 401) {
                    closedByUser = true;
                    stopTimersAndStream();
                    if (onFrame) onFrame({ type: 'ERROR', error: 'invalid token' });
                    return;
                }
                if (res.status === 404) {
                    fireDown(myGen);
                }
            } catch (_) {
                fireDown(myGen);
            }
        }, 3000);
    }

    async function connect(creds, lastSeq = 0) {
        gen++;
        stopTimersAndStream();
        closedByUser = false;
        downFired = false;
        const myGen = gen;

        try {
            if (creds.token) {
                token = creds.token;
                // On initial auto-login (not reconnect), verify token via /api/b/login to get LOGIN_OK
                if (!creds.isReconnect) {
                    const res = await fetch('/api/b/login', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json; charset=utf-8' },
                        body: JSON.stringify({ type: 'LOGIN', token })
                    });
                    if (myGen !== gen) return;
                    const reply = await res.json();
                    if (reply.type === 'ERROR' || !res.ok) {
                        if (onFrame) onFrame(reply);
                        return;
                    }
                    token = reply.token || token;
                    if (onFrame) onFrame(reply);
                }
            } else {
                const path = creds.register ? '/api/b/register' : '/api/b/login';
                const payload = {
                    type: creds.register ? 'REGISTER' : 'LOGIN',
                    username: creds.username,
                    password: creds.password
                };
                const res = await fetch(path, {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json; charset=utf-8' },
                    body: JSON.stringify(payload)
                });
                if (myGen !== gen) return;
                const reply = await res.json();
                if (reply.type === 'ERROR' || !res.ok) {
                    if (onFrame) onFrame(reply);
                    return;
                }
                token = reply.token;
                if (onFrame) onFrame(reply);
            }
        } catch (_) {
            fireDown(myGen);
            return;
        }

        if (myGen !== gen || closedByUser) return;
        openStream(myGen, lastSeq);
    }

    function openStream(myGen, lastSeq) {
        stopTimersAndStream();
        const url = '/api/b/stream?token=' + encodeURIComponent(token)
            + '&sid=' + encodeURIComponent(PAGE_SID)
            + '&lastSeq=' + encodeURIComponent(lastSeq);

        const source = new EventSource(url);
        es = source;

        source.onopen = () => {
            if (myGen !== gen) {
                try { source.close(); } catch (_) {}
                return;
            }
            startPingTimer(myGen);
            if (onOpen) onOpen();
        };

        source.addEventListener('message', (ev) => {
            if (myGen !== gen) return;
            let msg;
            try {
                msg = JSON.parse(ev.data);
            } catch (_) {
                return;
            }
            if (onFrame) onFrame(msg);
        });

        source.onerror = () => {
            fireDown(myGen);
        };
    }

    function send(message) {
        if (!token || !es || es.readyState !== EventSource.OPEN) return false;
        const myGen = gen;
        const payload = { ...message, token, sid: PAGE_SID };
        fetch('/api/b/send', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json; charset=utf-8' },
            body: JSON.stringify(payload)
        })
            .then((res) => res.json())
            .then((reply) => {
                if (myGen !== gen) return;
                if (onFrame) onFrame(reply);
            })
            .catch(() => {
                fireDown(myGen);
            });
        return true;
    }

    function close() {
        closedByUser = true;
        gen++;
        stopTimersAndStream();
        token = null;
    }

    function abort() {
        const myGen = gen;
        fireDown(myGen);
    }

    return { connect, send, close, abort };
}

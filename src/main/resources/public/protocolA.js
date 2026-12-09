// Protocol A transport: JSON over WebSocket (/ws)
// Shared transport interface:
//   connect(creds, lastSeq), send(message), close(), abort()
//   callbacks: onFrame(msg), onOpen(), onDown()

export function createProtocolATransport({ onFrame, onOpen, onDown }) {
    let ws = null;
    let gen = 0;
    let closedByUser = false;
    let downFired = false;

    function fireDown(myGen) {
        if (myGen !== gen || closedByUser || downFired) return;
        downFired = true;
        ws = null;
        if (onDown) onDown();
    }

    function connect(creds, lastSeq = 0) {
        cleanupSocket();
        closedByUser = false;
        downFired = false;
        const myGen = ++gen;

        const scheme = location.protocol === 'https:' ? 'wss://' : 'ws://';
        const url = scheme + location.host + '/ws';
        const socket = new WebSocket(url);
        ws = socket;

        socket.onopen = () => {
            if (myGen !== gen) {
                try { socket.close(); } catch (_) {}
                return;
            }
            const firstFrame = creds.token
                ? { type: 'LOGIN', token: creds.token, lastSeq }
                : {
                    type: creds.register ? 'REGISTER' : 'LOGIN',
                    username: creds.username,
                    password: creds.password,
                    lastSeq
                };
            try {
                socket.send(JSON.stringify(firstFrame));
                if (onOpen) onOpen();
            } catch (_) {
                fireDown(myGen);
            }
        };

        socket.onmessage = (ev) => {
            if (myGen !== gen) return;
            let msg;
            try {
                msg = JSON.parse(ev.data);
            } catch (_) {
                return;
            }
            if (msg.type === 'PING') {
                try {
                    socket.send(JSON.stringify({ type: 'PONG', timestampMs: Date.now() }));
                } catch (_) {
                    fireDown(myGen);
                }
                return;
            }
            if (onFrame) onFrame(msg);
        };

        socket.onerror = () => {
            fireDown(myGen);
        };

        socket.onclose = () => {
            fireDown(myGen);
        };
    }

    function send(message) {
        if (!ws || ws.readyState !== WebSocket.OPEN) return false;
        try {
            ws.send(JSON.stringify(message));
            return true;
        } catch (_) {
            fireDown(gen);
            return false;
        }
    }

    function cleanupSocket() {
        gen++;
        const old = ws;
        ws = null;
        if (old) {
            old.onopen = old.onmessage = old.onerror = old.onclose = null;
            try { old.close(); } catch (_) {}
        }
    }

    function close() {
        closedByUser = true;
        cleanupSocket();
    }

    function abort() {
        const myGen = gen;
        const old = ws;
        ws = null;
        if (old) {
            old.onopen = old.onmessage = old.onerror = old.onclose = null;
            try { old.close(); } catch (_) {}
        }
        fireDown(myGen);
    }

    return { connect, send, close, abort };
}

// Minimal monochrome client application (GUI-CP1, GUI-CP4, GUI-CP5)
// Strictly uses textContent + CSS pre-wrap for all user/message text (never innerHTML).

import { createProtocolATransport } from './protocolA.js';
import { createProtocolBTransport } from './protocolB.js';

const STORAGE_TOKEN = 'chat_token';
const STORAGE_USER = 'chat_username';
const STORAGE_PROTO = 'chat_protocol';

const BACKOFF_MS = [1000, 2000, 3000];

const state = {
    username: null,
    token: null,
    protocol: 'A',
    availableProtocols: ['A', 'B'],
    defaultProtocol: 'A',
    transport: null,
    connected: false,
    synced: false,
    loggedIn: false,

    // Reliability & sequencing
    startMillis: Date.now(),
    counter: 0,
    lastSeq: 0,
    outbox: new Map(),        // msgId -> Message (not yet ACKed)
    ackedPending: new Map(),  // msgId -> Message (ACKed on HTTP/WS, awaiting echoed CHAT frame)
    seen: new Map(),          // msgId -> Message (stored CHAT / GROUP_INFO)
    pendingCreatedGroups: new Set(), // groupIds created by us awaiting GROUP_INFO

    // Conversations
    users: [],                // sorted usernames excluding me
    groups: new Map(),        // groupId -> string[] members
    conversations: new Map(), // convKey ('u:bob' or 'g:team') -> Message[]
    unread: new Map(),        // convKey -> number
    activeConv: null,
    searchQuery: '',

    // Timers
    retryTimer: null,
    usersTimer: null,
    reconnectTimer: null,
    backoffIdx: 0,
    errorToastTimer: null
};

// ---------- DOM refs ----------
const $ = (id) => document.getElementById(id);

const authScreen = $('auth-screen');
const authForm = $('auth-form');
const authUsername = $('auth-username');
const authPassword = $('auth-password');
const authProtocol = $('auth-protocol');
const authError = $('auth-error');
const btnLogin = $('btn-login');
const btnRegister = $('btn-register');

const chatScreen = $('chat-screen');
const meUsername = $('me-username');
const protoBadge = $('proto-badge');
const statusDot = $('status-dot');
const statusText = $('status-text');
const btnLogout = $('btn-logout');
const btnNewGroup = $('btn-new-group');
const searchInput = $('search-input');
const avatarStrip = $('avatar-strip');
const groupsBlock = $('groups-block');
const groupList = $('group-list');
const usersLabel = $('users-label');
const userList = $('user-list');
const convEmpty = $('conv-empty');

const emptyChat = $('empty-chat');
const activeChat = $('active-chat');
const btnBack = $('btn-back');
const chatAvatar = $('chat-avatar');
const chatTitle = $('chat-title');
const chatSubtitle = $('chat-subtitle');
const chatStatusDot = $('chat-status-dot');
const chatStatusLabel = $('chat-status-label');
const chatError = $('chat-error');
const messagesList = $('messages-list');
const composerForm = $('composer-form');
const composerInput = $('composer-input');

const groupModal = $('group-modal');
const groupForm = $('group-form');
const groupNameInput = $('group-name-input');
const groupMembersList = $('group-members-list');
const groupError = $('group-error');
const btnCloseModal = $('btn-close-modal');
const btnCancelGroup = $('btn-cancel-group');

// ---------- Helpers ----------
function avatarClass(name) {
    let h = 0;
    const s = String(name || '');
    for (let i = 0; i < s.length; i++) {
        h = ((h << 5) - h + s.charCodeAt(i)) | 0;
    }
    return 'av-' + (Math.abs(h) % 8);
}

function initials(name, isGroup) {
    const s = String(name || '').trim();
    if (!s) return '?';
    return isGroup ? '#' + s.slice(0, 1).toUpperCase() : s.slice(0, 2).toUpperCase();
}

function formatTime(ms) {
    if (!ms) return '';
    return new Date(ms).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
}

function lastSeqKey(user) {
    return 'lastSeq:' + user;
}

function cacheKey(user) {
    return 'messages:' + user;
}

function loadLastSeq(user) {
    const raw = localStorage.getItem(lastSeqKey(user));
    const n = raw ? Number(raw) : 0;
    return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
}

function saveLastSeq(user, seq) {
    if (!user) return;
    localStorage.setItem(lastSeqKey(user), String(seq));
}

function loadCachedMessages(user) {
    if (!user) return;
    try {
        const raw = localStorage.getItem(cacheKey(user));
        if (!raw) return;
        const arr = JSON.parse(raw);
        if (!Array.isArray(arr)) return;
        for (const m of arr) {
            recordStoredMessage(m, false);
        }
    } catch (_) {
        // ignore corrupted cache
    }
}

function persistCachedMessages() {
    if (!state.username) return;
    try {
        const arr = Array.from(state.seen.values());
        localStorage.setItem(cacheKey(state.username), JSON.stringify(arr));
    } catch (_) {
        // storage quota exceeded — server still holds SQLite history
    }
}

function resetInMemorySession() {
    state.username = null;
    state.token = null;
    state.loggedIn = false;
    state.connected = false;
    state.synced = false;
    state.lastSeq = 0;
    state.counter = 0;
    state.outbox.clear();
    state.ackedPending.clear();
    state.seen.clear();
    state.pendingCreatedGroups.clear();
    state.users = [];
    state.groups.clear();
    state.conversations.clear();
    state.unread.clear();
    state.activeConv = null;
    state.searchQuery = '';
    searchInput.value = '';
}

function nextMsgId() {
    return state.username + '-' + state.startMillis + '-' + (++state.counter);
}

function convKeyFor(m) {
    if (m.groupId) {
        return 'g:' + m.groupId;
    }
    const other = m.from === state.username ? m.to : m.from;
    return other ? 'u:' + other : null;
}

function setStatus(mode, text) {
    const cls = mode === 'connected'
        ? 'status-connected'
        : mode === 'offline' ? 'status-offline' : 'status-connecting';
    statusDot.className = 'status-dot ' + cls;
    chatStatusDot.className = 'status-dot ' + cls;
    statusText.textContent = text;
    chatStatusLabel.textContent = text;
}

function showAuthError(msg) {
    if (!msg) {
        authError.classList.add('hidden');
        authError.textContent = '';
    } else {
        authError.textContent = msg;
        authError.classList.remove('hidden');
    }
}

function showChatToast(msg) {
    chatError.textContent = msg;
    chatError.classList.remove('hidden');
    clearTimeout(state.errorToastTimer);
    state.errorToastTimer = setTimeout(() => {
        chatError.classList.add('hidden');
    }, 4500);
}

// ---------- Transport lifecycle ----------
function createTransport(proto) {
    const callbacks = {
        onFrame: handleFrame,
        onOpen: () => {
            if (state.loggedIn) {
                setStatus('connecting', 'Syncing…');
            }
        },
        onDown: handleDown
    };
    return proto === 'B'
        ? createProtocolBTransport(callbacks)
        : createProtocolATransport(callbacks);
}

function startSession(creds, proto) {
    stopAllTimers();
    if (state.transport) {
        state.transport.close();
        state.transport = null;
    }

    // Clear all previous in-memory chat state before starting a fresh auth attempt
    resetInMemorySession();
    state.protocol = proto;
    state.backoffIdx = 0;

    // New registrations always start at lastSeq = 0; logins resume from saved lastSeq:<username>
    state.lastSeq = creds.register ? 0 : (creds.username ? loadLastSeq(creds.username) : 0);

    state.transport = createTransport(proto);
    setAuthBusy(true);
    showAuthError('');
    state.transport.connect(creds, state.lastSeq);
}

function setAuthBusy(busy) {
    btnLogin.disabled = busy;
    btnRegister.disabled = busy;
}

function handleFrame(m) {
    if (!m || !m.type) return;

    switch (m.type) {
        case 'LOGIN_OK': {
            const wasLoggedIn = state.loggedIn;
            state.username = m.username;
            state.token = m.token;
            state.loggedIn = true;
            localStorage.setItem(STORAGE_TOKEN, m.token);
            localStorage.setItem(STORAGE_USER, m.username);
            localStorage.setItem(STORAGE_PROTO, state.protocol);

            // Restore cached messages ONLY after state.username is confirmed, so convKeyFor() files DMs accurately
            if (!wasLoggedIn && state.lastSeq > 0) {
                loadCachedMessages(m.username);
            }

            setAuthBusy(false);
            enterChatScreen();
            break;
        }
        case 'SYNC_BATCH': {
            const list = Array.isArray(m.messages) ? m.messages : [];
            const isFirstSync = !state.synced && state.seen.size === 0;
            for (const item of list) {
                recordStoredMessage(item, !isFirstSync);
            }
            if (list.length > 0) {
                persistCachedMessages();
            }
            state.connected = true;
            state.synced = true;
            state.backoffIdx = 0;
            setStatus('connected', 'Connected');
            flushOutbox();
            renderSidebar();
            renderActiveChat(true);
            fetchUsers();
            break;
        }
        case 'CHAT':
        case 'GROUP_INFO': {
            const added = recordStoredMessage(m, true);
            if (m.type === 'GROUP_INFO' && m.groupId && state.pendingCreatedGroups.has(m.groupId)) {
                state.pendingCreatedGroups.delete(m.groupId);
                persistCachedMessages();
                openConversation('g:' + m.groupId);
                break;
            }
            if (added) {
                persistCachedMessages();
                renderSidebar();
                renderActiveChat(true);
            }
            break;
        }
        case 'ACK': {
            if (m.msgId && state.outbox.has(m.msgId)) {
                const orig = state.outbox.get(m.msgId);
                state.outbox.delete(m.msgId);
                // Keep ACKed CHAT visible (without touching lastSeq/seen) until the streamed CHAT arrives,
                // preventing flicker on Protocol B when HTTP 200 ACK arrives ahead of SSE delivery.
                if (orig && orig.type === 'CHAT' && !state.seen.has(m.msgId)) {
                    state.ackedPending.set(m.msgId, { ...orig, from: state.username, serverSeq: m.serverSeq || 0 });
                }
                renderActiveChat(false);
            }
            break;
        }
        case 'ERROR': {
            if (m.msgId && state.outbox.has(m.msgId)) {
                const orig = state.outbox.get(m.msgId);
                state.outbox.delete(m.msgId);
                if (orig && orig.type === 'GROUP_CREATE' && orig.groupId) {
                    state.pendingCreatedGroups.delete(orig.groupId);
                }
                showChatToast(m.error || 'Message rejected');
                renderActiveChat(false);
            } else if (!state.loggedIn) {
                setAuthBusy(false);
                state.username = null;
                state.token = null;
                if (localStorage.getItem(STORAGE_TOKEN)) {
                    clearAuthStorage();
                }
                showAuthError(m.error || 'Authentication failed');
                if (state.transport) {
                    state.transport.close();
                    state.transport = null;
                }
            } else if (/invalid token/i.test(m.error || '')) {
                // Server invalidated token (e.g. restart with --store memory) -> return cleanly to login
                logout('Session expired. Please log in again.');
            } else {
                showChatToast(m.error || 'Server error');
            }
            break;
        }
        default:
            break;
    }
}

function recordStoredMessage(m, countUnread) {
    if (!m || !m.msgId) return false;
    if (typeof m.serverSeq === 'number' && m.serverSeq > state.lastSeq) {
        state.lastSeq = m.serverSeq;
        saveLastSeq(state.username, state.lastSeq);
    }
    if (state.seen.has(m.msgId)) {
        state.ackedPending.delete(m.msgId);
        return false;
    }
    state.seen.set(m.msgId, m);

    state.outbox.delete(m.msgId);
    state.ackedPending.delete(m.msgId);

    if (m.type === 'GROUP_INFO' && m.groupId) {
        state.groups.set(m.groupId, Array.isArray(m.members) ? m.members : []);
    }

    const key = convKeyFor(m);
    if (!key) return true;
    if (!state.conversations.has(key)) {
        state.conversations.set(key, []);
    }
    const list = state.conversations.get(key);
    list.push(m);
    list.sort((a, b) => (a.serverSeq || 0) - (b.serverSeq || 0));

    if (key.startsWith('u:')) {
        const other = key.slice(2);
        if (other && other !== state.username && !state.users.includes(other)) {
            state.users.push(other);
            state.users.sort();
        }
    }

    if (countUnread && state.activeConv !== key && m.from !== state.username) {
        state.unread.set(key, (state.unread.get(key) || 0) + 1);
    }
    return true;
}

function handleDown() {
    state.connected = false;
    if (!state.loggedIn) {
        setAuthBusy(false);
        showAuthError('Could not connect to server');
        return;
    }
    if (!navigator.onLine) {
        setStatus('offline', 'Offline');
    } else {
        setStatus('connecting', 'Reconnecting…');
    }
    renderActiveChat(false);
    scheduleReconnect();
}

function scheduleReconnect(immediate = false) {
    if (!state.loggedIn || !state.token) return;
    clearTimeout(state.reconnectTimer);
    const delay = immediate
        ? 0
        : BACKOFF_MS[Math.min(state.backoffIdx, BACKOFF_MS.length - 1)];
    if (!immediate) {
        state.backoffIdx = Math.min(state.backoffIdx + 1, BACKOFF_MS.length - 1);
    }
    state.reconnectTimer = setTimeout(() => {
        if (!state.loggedIn || state.connected || !state.token) return;
        setStatus('connecting', 'Reconnecting…');
        if (state.transport) {
            state.transport.close();
        }
        state.transport = createTransport(state.protocol);
        state.transport.connect({ token: state.token, isReconnect: true }, state.lastSeq);
    }, delay);
}

// ---------- Outbox & Sending ----------
function submitMessage(msg) {
    state.outbox.set(msg.msgId, msg);
    if (state.connected && state.transport) {
        state.transport.send(msg);
    }
    renderActiveChat(true);
}

function flushOutbox() {
    if (!state.connected || !state.transport) return;
    for (const msg of state.outbox.values()) {
        state.transport.send(msg);
    }
}

function startBackgroundTimers() {
    stopBackgroundTimers();
    state.retryTimer = setInterval(() => {
        if (state.connected && state.outbox.size > 0) {
            flushOutbox();
        }
    }, 2000);
    state.usersTimer = setInterval(fetchUsers, 10000);
}

function stopBackgroundTimers() {
    clearInterval(state.retryTimer);
    clearInterval(state.usersTimer);
    state.retryTimer = null;
    state.usersTimer = null;
}

function stopAllTimers() {
    stopBackgroundTimers();
    clearTimeout(state.reconnectTimer);
    state.reconnectTimer = null;
}

async function fetchUsers() {
    if (!state.loggedIn) return;
    const myUser = state.username;
    try {
        const res = await fetch('/api/users');
        if (!res.ok) return;
        const all = await res.json();
        if (!state.loggedIn || state.username !== myUser || !Array.isArray(all)) return;
        state.users = all.filter((u) => u !== myUser).sort();
        renderSidebar();
    } catch (_) {
        // offline — keep existing list
    }
}

// ---------- Screen & UI Rendering ----------
function enterChatScreen() {
    authScreen.classList.add('hidden');
    chatScreen.classList.remove('hidden');

    meUsername.textContent = state.username;
    protoBadge.textContent = state.protocol === 'A' ? 'WS · A' : 'SSE · B';

    setStatus('connecting', 'Syncing…');
    startBackgroundTimers();
    fetchUsers();
    renderSidebar();
    renderActiveChat(false);
}

function clearAuthStorage() {
    const prevUser = state.username || localStorage.getItem(STORAGE_USER);
    localStorage.removeItem(STORAGE_TOKEN);
    localStorage.removeItem(STORAGE_USER);
    localStorage.removeItem(STORAGE_PROTO);
    if (prevUser) {
        localStorage.removeItem(lastSeqKey(prevUser));
        localStorage.removeItem(cacheKey(prevUser));
    }
}

function logout(reasonMessage = '') {
    stopAllTimers();
    if (state.transport) {
        state.transport.close();
        state.transport = null;
    }
    clearAuthStorage();
    resetInMemorySession();

    chatScreen.classList.add('hidden');
    chatScreen.classList.remove('mobile-chat-open');
    authScreen.classList.remove('hidden');
    authPassword.value = '';
    setAuthBusy(false);
    showAuthError(typeof reasonMessage === 'string' ? reasonMessage : '');
}

function renderSidebar() {
    const q = state.searchQuery.trim().toLowerCase();

    // Quick circular avatar strip (all users + groups)
    avatarStrip.textContent = '';
    const stripEntries = [
        ...state.users.map((u) => ({ key: 'u:' + u, label: u, raw: u, isGroup: false })),
        ...Array.from(state.groups.keys()).sort().map((g) => ({ key: 'g:' + g, label: '#' + g, raw: g, isGroup: true }))
    ];
    avatarStrip.classList.toggle('hidden', stripEntries.length === 0);
    for (const item of stripEntries) {
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'strip-item' + (state.activeConv === item.key ? ' active' : '');

        const ring = document.createElement('div');
        ring.className = 'strip-ring';
        const av = document.createElement('div');
        av.className = 'avatar ' + avatarClass(item.raw);
        av.textContent = initials(item.raw, item.isGroup);
        ring.appendChild(av);

        const lbl = document.createElement('span');
        lbl.className = 'strip-name';
        lbl.textContent = item.label;

        btn.appendChild(ring);
        btn.appendChild(lbl);
        btn.addEventListener('click', () => openConversation(item.key));
        avatarStrip.appendChild(btn);
    }

    // Filtered Groups
    groupList.textContent = '';
    const sortedGroups = Array.from(state.groups.keys())
        .sort()
        .filter((gid) => !q || gid.toLowerCase().includes(q));
    groupsBlock.classList.toggle('hidden', sortedGroups.length === 0);
    for (const gid of sortedGroups) {
        groupList.appendChild(buildConvItem('g:' + gid, '#' + gid, gid, true));
    }

    // Filtered Direct Messages
    userList.textContent = '';
    const filteredUsers = state.users.filter((u) => !q || u.toLowerCase().includes(q));
    usersLabel.classList.toggle('hidden', !(sortedGroups.length > 0 && filteredUsers.length > 0));
    for (const u of filteredUsers) {
        userList.appendChild(buildConvItem('u:' + u, u, u, false));
    }

    const totalVisible = sortedGroups.length + filteredUsers.length;
    convEmpty.classList.toggle('hidden', totalVisible > 0);
    convEmpty.textContent = q
        ? 'No chats matching "' + state.searchQuery.trim() + '"'
        : 'No conversations yet. Register another user or create a group.';
}

function buildConvItem(key, displayName, rawName, isGroup) {
    const unreadCount = state.unread.get(key) || 0;
    const li = document.createElement('li');
    li.className = 'conv-item'
        + (state.activeConv === key ? ' active' : '')
        + (unreadCount > 0 ? ' has-unread' : '');
    li.setAttribute('role', 'button');
    li.tabIndex = 0;

    const av = document.createElement('div');
    av.className = 'avatar ' + avatarClass(rawName);
    av.textContent = initials(rawName, isGroup);

    const body = document.createElement('div');
    body.className = 'conv-body';

    const msgs = state.conversations.get(key);
    const last = msgs && msgs.length > 0 ? msgs[msgs.length - 1] : null;

    const top = document.createElement('div');
    top.className = 'conv-top';

    const nameEl = document.createElement('span');
    nameEl.className = 'conv-name';
    nameEl.textContent = displayName;
    top.appendChild(nameEl);

    if (last && last.timestampMs) {
        const timeEl = document.createElement('span');
        timeEl.className = 'conv-time';
        timeEl.textContent = formatTime(last.timestampMs);
        top.appendChild(timeEl);
    }

    const bottom = document.createElement('div');
    bottom.className = 'conv-bottom';

    const preview = document.createElement('div');
    preview.className = 'conv-preview';
    if (last) {
        if (last.type === 'GROUP_INFO') {
            preview.textContent = last.from + ' created the group';
        } else {
            const prefix = last.from === state.username ? 'You: ' : (isGroup ? last.from + ': ' : '');
            preview.textContent = prefix + (last.body || '');
        }
    } else if (isGroup) {
        const members = state.groups.get(rawName) || [];
        preview.textContent = members.join(', ');
    } else {
        preview.textContent = 'Start a conversation';
    }
    bottom.appendChild(preview);

    if (unreadCount > 0) {
        const badge = document.createElement('span');
        badge.className = 'unread-badge';
        badge.textContent = unreadCount > 99 ? '99+' : String(unreadCount);
        bottom.appendChild(badge);
    }

    body.appendChild(top);
    body.appendChild(bottom);

    li.appendChild(av);
    li.appendChild(body);

    const open = () => openConversation(key);
    li.addEventListener('click', open);
    li.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            open();
        }
    });
    return li;
}

function openConversation(key) {
    state.activeConv = key;
    state.unread.set(key, 0);
    chatScreen.classList.add('mobile-chat-open');
    renderSidebar();
    renderActiveChat(true);
    composerInput.focus();
}

function renderActiveChat(scrollToBottom) {
    const key = state.activeConv;
    if (!key) {
        emptyChat.classList.remove('hidden');
        activeChat.classList.add('hidden');
        return;
    }

    emptyChat.classList.add('hidden');
    activeChat.classList.remove('hidden');

    const isGroup = key.startsWith('g:');
    const rawName = key.slice(2);

    chatAvatar.textContent = initials(rawName, isGroup);
    chatAvatar.className = 'avatar avatar-sm ' + avatarClass(rawName);
    chatTitle.textContent = isGroup ? '#' + rawName : rawName;
    composerInput.placeholder = 'Message ' + (isGroup ? '#' + rawName : rawName) + '…';

    if (isGroup) {
        const members = state.groups.get(rawName) || [];
        chatSubtitle.textContent = members.length > 0
            ? members.length + ' members · ' + members.join(', ')
            : 'Group';
    } else {
        chatSubtitle.textContent = state.connected ? 'Active now' : 'Offline';
    }

    // Confirmed messages (streamed + ACKed awaiting SSE echo) sorted by serverSeq
    const confirmed = (state.conversations.get(key) || []).slice();
    for (const msg of state.ackedPending.values()) {
        const pKey = msg.groupId ? 'g:' + msg.groupId : 'u:' + msg.to;
        if (pKey === key && !state.seen.has(msg.msgId)) {
            confirmed.push(msg);
        }
    }
    confirmed.sort((a, b) => (a.serverSeq || 0) - (b.serverSeq || 0));

    // Un-ACKed outbox messages for this conversation come LAST
    const pending = [];
    for (const msg of state.outbox.values()) {
        if (msg.type !== 'CHAT') continue;
        const pKey = msg.groupId ? 'g:' + msg.groupId : 'u:' + msg.to;
        if (pKey === key) {
            pending.push(msg);
        }
    }

    messagesList.textContent = '';

    if (confirmed.length > 0 || pending.length > 0) {
        const divider = document.createElement('div');
        divider.className = 'day-divider';
        divider.textContent = 'Today';
        messagesList.appendChild(divider);
    }

    for (const m of confirmed) {
        messagesList.appendChild(buildMessageNode(m, isGroup, false));
    }
    for (const m of pending) {
        messagesList.appendChild(buildMessageNode(m, isGroup, true));
    }

    if (scrollToBottom) {
        messagesList.scrollTop = messagesList.scrollHeight;
    }
}

function buildMessageNode(m, isGroup, isPending) {
    if (m.type === 'GROUP_INFO') {
        const chip = document.createElement('div');
        chip.className = 'msg-system';
        const members = Array.isArray(m.members) ? m.members.join(', ') : '';
        chip.textContent = m.from + ' created #' + m.groupId + ' · ' + members;
        return chip;
    }

    const mine = isPending || m.from === state.username;
    const row = document.createElement('div');
    row.className = 'msg-row ' + (mine ? 'mine' : 'theirs') + (isPending ? ' pending' : '');

    if (!mine && isGroup) {
        const sender = document.createElement('div');
        sender.className = 'msg-sender';
        sender.textContent = m.from || '';
        row.appendChild(sender);
    }

    const bubble = document.createElement('div');
    bubble.className = 'msg-bubble';

    const textEl = document.createElement('div');
    textEl.className = 'msg-text';
    // CRITICAL: textContent + CSS pre-wrap displays special characters, spaces, and newlines verbatim
    textEl.textContent = m.body ?? '';
    bubble.appendChild(textEl);
    row.appendChild(bubble);

    const meta = document.createElement('div');
    meta.className = 'msg-meta';
    const timeEl = document.createElement('span');
    timeEl.textContent = formatTime(m.timestampMs);
    meta.appendChild(timeEl);

    if (isPending) {
        const tag = document.createElement('span');
        tag.className = 'msg-pending-tag';
        tag.textContent = '· sending…';
        meta.appendChild(tag);
    } else if (mine && m.serverSeq) {
        const sentEl = document.createElement('span');
        sentEl.textContent = '· #' + m.serverSeq;
        meta.appendChild(sentEl);
    }

    row.appendChild(meta);
    return row;
}

// ---------- Composer ----------
function autoResizeComposer() {
    composerInput.style.height = 'auto';
    const next = Math.min(composerInput.scrollHeight, 132);
    composerInput.style.height = next + 'px';
    composerInput.style.overflowY = composerInput.scrollHeight > 132 ? 'auto' : 'hidden';
}

function handleSendMessage() {
    if (!state.activeConv || !state.username) return;
    // NEVER trim or escape the body — send exactly what was typed!
    const rawBody = composerInput.value;
    if (rawBody.trim().length === 0) return;

    const isGroup = state.activeConv.startsWith('g:');
    const target = state.activeConv.slice(2);
    const msg = {
        type: 'CHAT',
        msgId: nextMsgId(),
        to: isGroup ? null : target,
        groupId: isGroup ? target : null,
        body: rawBody,
        timestampMs: Date.now()
    };

    composerInput.value = '';
    autoResizeComposer();
    submitMessage(msg);
}

composerForm.addEventListener('submit', (e) => {
    e.preventDefault();
    handleSendMessage();
});

composerInput.addEventListener('input', autoResizeComposer);
composerInput.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
        e.preventDefault();
        handleSendMessage();
    }
});

searchInput.addEventListener('input', () => {
    state.searchQuery = searchInput.value;
    renderSidebar();
});

// ---------- Group Creation Modal ----------
function openGroupModal() {
    groupNameInput.value = '';
    groupError.classList.add('hidden');
    groupError.textContent = '';
    groupMembersList.textContent = '';

    if (state.users.length < 2) {
        const p = document.createElement('p');
        p.className = 'conv-empty';
        p.textContent = 'Need at least 2 other registered users to create a group.';
        groupMembersList.appendChild(p);
    } else {
        for (const u of state.users) {
            const label = document.createElement('label');
            label.className = 'member-option';
            const cb = document.createElement('input');
            cb.type = 'checkbox';
            cb.value = u;
            const span = document.createElement('span');
            span.textContent = u;
            label.appendChild(cb);
            label.appendChild(span);
            groupMembersList.appendChild(label);
        }
    }

    groupModal.classList.remove('hidden');
    groupNameInput.focus();
}

function closeGroupModal() {
    groupModal.classList.add('hidden');
}

btnNewGroup.addEventListener('click', openGroupModal);
btnCloseModal.addEventListener('click', closeGroupModal);
btnCancelGroup.addEventListener('click', closeGroupModal);
groupModal.addEventListener('click', (e) => {
    if (e.target === groupModal) closeGroupModal();
});

groupForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const gid = groupNameInput.value.trim();
    if (!/^[A-Za-z0-9_-]{3,32}$/.test(gid)) {
        groupError.textContent = 'Group ID must be 3–32 letters, digits, _ or -.';
        groupError.classList.remove('hidden');
        return;
    }
    const checked = Array.from(groupMembersList.querySelectorAll('input[type="checkbox"]:checked'))
        .map((cb) => cb.value);
    if (checked.length < 2) {
        groupError.textContent = 'Select at least 2 other members (3 total with you).';
        groupError.classList.remove('hidden');
        return;
    }

    const msg = {
        type: 'GROUP_CREATE',
        msgId: nextMsgId(),
        groupId: gid,
        members: checked,
        timestampMs: Date.now()
    };
    closeGroupModal();
    // Wait for server GROUP_INFO before adding to sidebar; auto-open once confirmed
    state.pendingCreatedGroups.add(gid);
    submitMessage(msg);
});

// ---------- Auth Form & Navigation ----------
function submitAuth(isRegister) {
    const username = authUsername.value.trim();
    const password = authPassword.value;
    const proto = authProtocol.value || state.defaultProtocol;
    if (!username || !password) {
        showAuthError('Enter both username and password.');
        return;
    }
    startSession({ username, password, register: isRegister }, proto);
}

authForm.addEventListener('submit', (e) => {
    e.preventDefault();
    submitAuth(false);
});
btnRegister.addEventListener('click', () => submitAuth(true));
btnLogout.addEventListener('click', () => logout());
btnBack.addEventListener('click', () => {
    chatScreen.classList.remove('mobile-chat-open');
    state.activeConv = null;
    renderSidebar();
});

// ---------- Auto-reconnect triggers (no taps required!) ----------
window.addEventListener('online', () => {
    if (state.loggedIn && !state.connected) {
        state.backoffIdx = 0;
        scheduleReconnect(true);
    }
});

window.addEventListener('offline', () => {
    if (state.loggedIn) {
        // Actively abort any half-open socket so 'online' triggers immediate reconnect without waiting for TCP timeout
        if (state.transport) {
            state.transport.abort();
        } else {
            state.connected = false;
            setStatus('offline', 'Offline');
        }
    }
});

document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && state.loggedIn && !state.connected) {
        state.backoffIdx = 0;
        scheduleReconnect(true);
    }
});

// ---------- Boot ----------
async function init() {
    try {
        const res = await fetch('/api/config');
        if (res.ok) {
            const cfg = await res.json();
            if (Array.isArray(cfg.protocols) && cfg.protocols.length > 0) {
                state.availableProtocols = cfg.protocols;
            }
            if (cfg.defaultProtocol) {
                state.defaultProtocol = cfg.defaultProtocol;
            }
        }
    } catch (_) {
        // fallback to defaults A, B
    }

    authProtocol.textContent = '';
    for (const p of state.availableProtocols) {
        const opt = document.createElement('option');
        opt.value = p;
        opt.textContent = p === 'A'
            ? 'Protocol A — WebSocket (/ws)'
            : 'Protocol B — REST + SSE (/api/b)';
        authProtocol.appendChild(opt);
    }
    authProtocol.value = state.defaultProtocol;

    const savedToken = localStorage.getItem(STORAGE_TOKEN);
    const savedUser = localStorage.getItem(STORAGE_USER);
    const savedProto = localStorage.getItem(STORAGE_PROTO);
    if (savedToken && savedUser) {
        const proto = state.availableProtocols.includes(savedProto)
            ? savedProto
            : state.defaultProtocol;
        authProtocol.value = proto;
        startSession({ token: savedToken, username: savedUser }, proto);
    }
}

init();

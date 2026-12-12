/**
 * Air Bridge — WFT/1 Google Apps Script Signaling Dispatcher
 * Triển khai dưới dạng Web App: Execute as "Me", Who has access: "Anyone".
 */
const WFT_VERSION = 1;
const ROOM_TTL_MS = 10 * 60 * 1000;
const MAX_JOIN_FAILURES = 5;
const MAX_ACTIVE_ROOMS = 200;

function doGet() {
  return HtmlService.createHtmlOutputFromFile('index')
    .setTitle('Air Bridge — Web Host (WFT/1)')
    .setXFrameOptionsMode(HtmlService.XFrameOptionsMode.ALLOWALL);
}

function doPost(e) {
  try {
    const raw = e && e.postData && e.postData.contents ? e.postData.contents : '{}';
    const req = JSON.parse(raw);
    const res = dispatchApi_(req);
    return ContentService.createTextOutput(JSON.stringify(res))
      .setMimeType(ContentService.MimeType.JSON);
  } catch (err) {
    return ContentService.createTextOutput(
      JSON.stringify(errRes_('BAD_REQUEST', 'JSON không hợp lệ'))
    ).setMimeType(ContentService.MimeType.JSON);
  }
}

function api(request) {
  return dispatchApi_(request);
}

function dispatchApi_(req) {
  if (!req || typeof req !== 'object') {
    return errRes_('BAD_REQUEST', 'Thiếu payload JSON');
  }
  if (req.v !== WFT_VERSION) {
    return errRes_('VERSION_MISMATCH', 'Chỉ hỗ trợ giao thức WFT/1');
  }
  if (!req.action || !req.requestId) {
    return errRes_('BAD_REQUEST', 'Thiếu action hoặc requestId');
  }

  const lock = LockService.getScriptLock();
  if (!lock.tryLock(10000)) {
    return errRes_('SERVER_BUSY', 'Máy chủ đang bận, thử lại sau');
  }

  try {
    const cache = CacheService.getScriptCache();
    const idemKey = 'idem_' + String(req.requestId).slice(0, 64);
    const cached = cache.get(idemKey);
    if (cached && req.action !== 'poll') {
      return JSON.parse(cached);
    }

    const store = PropertiesService.getScriptProperties();
    const state = loadState_(store);
    pruneExpired_(state);

    let result;
    switch (req.action) {
      case 'create':
        result = handleCreate_(state, req);
        break;
      case 'join':
        result = handleJoin_(state, req);
        break;
      case 'approve':
        result = handleApprove_(state, req);
        break;
      case 'signal':
        result = handleSignal_(state, req);
        break;
      case 'poll':
        result = handlePoll_(state, req);
        break;
      case 'close':
        result = handleClose_(state, req);
        break;
      default:
        result = errRes_('BAD_REQUEST', 'Action không hợp lệ');
    }

    saveState_(store, state);
    if (req.action !== 'poll') {
      cache.put(idemKey, JSON.stringify(result), 120);
    }
    return result;
  } catch (e) {
    return errRes_('INTERNAL', 'Lỗi nội bộ máy chủ signaling');
  } finally {
    lock.releaseLock();
  }
}

function handleCreate_(state, req) {
  const activeCount = Object.keys(state.rooms).length;
  if (activeCount >= MAX_ACTIVE_ROOMS) {
    return errRes_('QUOTA', 'Vượt quá số phòng hoạt động đồng thời');
  }
  const pin = String(req.pin || '');
  const joinSecret = String(req.joinSecret || '');
  const hostToken = String(req.hostToken || '');
  const deviceName = String(req.deviceName || 'Laptop').slice(0, 60);

  if (!/^\d{6}$/.test(pin) || joinSecret.length < 16 || hostToken.length < 16) {
    return errRes_('BAD_REQUEST', 'PIN 6 số, joinSecret hoặc hostToken không đạt chuẩn');
  }

  for (const id of Object.keys(state.rooms)) {
    const r = state.rooms[id];
    if (r.pin === pin && r.state !== 'CLOSED' && r.state !== 'REJECTED') {
      return errRes_('PIN_IN_USE', 'Mã PIN đang được dùng bởi phòng khác');
    }
  }

  const now = Date.now();
  const roomId = Utilities.getUuid().replace(/-/g, '').slice(0, 16);
  const expiresAt = now + ROOM_TTL_MS;

  state.rooms[roomId] = {
    roomId: roomId,
    pin: pin,
    joinSecretHash: sha256Hex_(joinSecret),
    hostTokenHash: sha256Hex_(hostToken),
    guestTokenHash: null,
    hostName: deviceName,
    guestName: null,
    state: 'WAITING',
    expiresAt: expiresAt,
    nextSeq: 1,
    offerCount: 0,
    answerCount: 0,
    failedAttempts: 0,
    signals: [],
  };

  return okRes_({ roomId: roomId, expiresAt: expiresAt });
}

function handleJoin_(state, req) {
  const now = Date.now();
  const guestToken = String(req.guestToken || '');
  const deviceName = String(req.deviceName || 'Android').slice(0, 60);
  if (guestToken.length < 16) {
    return errRes_('BAD_REQUEST', 'Thiếu guestToken hợp lệ');
  }

  let room = null;
  if (req.roomId && req.joinSecret) {
    room = state.rooms[String(req.roomId)];
    if (!room) return errRes_('EXPIRED', 'Phòng không tồn tại hoặc đã hết hạn');
    if (room.failedAttempts >= MAX_JOIN_FAILURES) {
      return errRes_('RATE_LIMIT', 'Quá số lần thử thất bại cho phép');
    }
    if (room.joinSecretHash !== sha256Hex_(String(req.joinSecret))) {
      room.failedAttempts += 1;
      return errRes_('INVALID_PAIRING', 'Thông tin QR không hợp lệ');
    }
  } else if (req.pin) {
    const pin = String(req.pin);
    for (const id of Object.keys(state.rooms)) {
      if (state.rooms[id].pin === pin) {
        room = state.rooms[id];
        break;
      }
    }
    if (!room) {
      return errRes_('INVALID_PAIRING', 'Mã PIN không đúng hoặc đã hết hạn');
    }
  } else {
    return errRes_('BAD_REQUEST', 'Cần cung cấp roomId + joinSecret hoặc pin');
  }

  if (now > room.expiresAt) {
    room.state = 'EXPIRED';
    return errRes_('EXPIRED', 'Phòng đã hết hạn');
  }
  if (room.state !== 'WAITING') {
    return errRes_('ROOM_BUSY', 'Phòng đã có thiết bị tham gia hoặc đã đóng');
  }

  room.guestTokenHash = sha256Hex_(guestToken);
  room.guestName = deviceName;
  room.state = 'PENDING';

  return okRes_({
    roomId: room.roomId,
    state: room.state,
    expiresAt: room.expiresAt,
  });
}

function handleApprove_(state, req) {
  const room = state.rooms[String(req.roomId || '')];
  if (!room) return errRes_('EXPIRED', 'Phòng không tồn tại hoặc đã hết hạn');
  if (Date.now() > room.expiresAt) {
    room.state = 'EXPIRED';
    return errRes_('EXPIRED', 'Phòng đã hết hạn');
  }
  if (room.hostTokenHash !== sha256Hex_(String(req.token || ''))) {
    return errRes_('UNAUTHORIZED', 'Token không có quyền host');
  }
  if (room.state !== 'PENDING') {
    return errRes_('INVALID_STATE', 'Phòng không ở trạng thái chờ xác nhận');
  }
  room.state = req.accept === true ? 'APPROVED' : 'REJECTED';
  return okRes_({ state: room.state });
}

function handleSignal_(state, req) {
  const room = state.rooms[String(req.roomId || '')];
  if (!room) return errRes_('EXPIRED', 'Phòng không tồn tại hoặc đã hết hạn');
  if (Date.now() > room.expiresAt) {
    room.state = 'EXPIRED';
    return errRes_('EXPIRED', 'Phòng đã hết hạn');
  }
  if (room.state !== 'APPROVED') {
    return errRes_('INVALID_STATE', 'Chưa thể trao đổi SDP khi phòng chưa được chấp nhận');
  }

  const tokenHash = sha256Hex_(String(req.token || ''));
  const isHost = tokenHash === room.hostTokenHash;
  const isGuest = room.guestTokenHash && tokenHash === room.guestTokenHash;
  if (!isHost && !isGuest) {
    return errRes_('UNAUTHORIZED', 'Token không hợp lệ');
  }

  if (req.type === 'offer') {
    if (!isHost) return errRes_('UNAUTHORIZED', 'Chỉ host mới được gửi offer');
    if (room.offerCount >= 1) return errRes_('INVALID_STATE', 'Offer chỉ gửi tối đa một lần');
    room.offerCount += 1;
  } else if (req.type === 'answer') {
    if (!isGuest) return errRes_('UNAUTHORIZED', 'Chỉ guest mới được gửi answer');
    if (room.answerCount >= 1) return errRes_('INVALID_STATE', 'Answer chỉ gửi tối đa một lần');
    room.answerCount += 1;
  } else {
    return errRes_('BAD_REQUEST', 'type phải là offer hoặc answer');
  }

  const seq = room.nextSeq++;
  room.signals.push({
    seq: seq,
    senderRole: isHost ? 'host' : 'guest',
    type: req.type,
    sdp: String(req.sdp || ''),
  });

  return okRes_({ seq: seq });
}

function handlePoll_(state, req) {
  const room = state.rooms[String(req.roomId || '')];
  if (!room) return errRes_('EXPIRED', 'Phòng không tồn tại hoặc đã hết hạn');
  if (Date.now() > room.expiresAt) {
    room.state = 'EXPIRED';
    return okRes_({
      state: 'EXPIRED',
      peerName: null,
      expiresAt: room.expiresAt,
      signals: [],
    });
  }

  const tokenHash = sha256Hex_(String(req.token || ''));
  const isHost = tokenHash === room.hostTokenHash;
  const isGuest = room.guestTokenHash && tokenHash === room.guestTokenHash;
  if (!isHost && !isGuest) {
    return errRes_('UNAUTHORIZED', 'Token không hợp lệ');
  }

  const role = isHost ? 'host' : 'guest';
  const afterSeq = Number(req.afterSeq || 0);
  const filtered = room.signals
    .filter((s) => s.senderRole !== role && s.seq > afterSeq)
    .map((s) => ({ seq: s.seq, type: s.type, sdp: s.sdp }));

  return okRes_({
    state: room.state,
    peerName: isHost ? room.guestName : room.hostName,
    expiresAt: room.expiresAt,
    signals: filtered,
  });
}

function handleClose_(state, req) {
  const room = state.rooms[String(req.roomId || '')];
  if (!room) return okRes_({ state: 'CLOSED' });
  const tokenHash = sha256Hex_(String(req.token || ''));
  const isHost = tokenHash === room.hostTokenHash;
  const isGuest = room.guestTokenHash && tokenHash === room.guestTokenHash;
  if (!isHost && !isGuest) {
    return errRes_('UNAUTHORIZED', 'Token không hợp lệ');
  }
  room.state = 'CLOSED';
  return okRes_({ state: 'CLOSED' });
}

function loadState_(store) {
  const raw = store.getProperty('wft_rooms_v1');
  if (!raw) return { rooms: {} };
  try {
    return JSON.parse(raw);
  } catch (e) {
    return { rooms: {} };
  }
}

function saveState_(store, state) {
  store.setProperty('wft_rooms_v1', JSON.stringify(state));
}

function pruneExpired_(state) {
  const now = Date.now();
  for (const id of Object.keys(state.rooms)) {
    const r = state.rooms[id];
    if (now > r.expiresAt + 60000 || r.state === 'CLOSED') {
      delete state.rooms[id];
    }
  }
}

function sha256Hex_(input) {
  const digest = Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, input, Utilities.Charset.UTF_8);
  return digest.map((b) => ('0' + (b & 0xff).toString(16)).slice(-2)).join('');
}

function okRes_(data) {
  return { v: WFT_VERSION, ok: true, data: data };
}

function errRes_(code, message) {
  return { v: WFT_VERSION, ok: false, error: { code: code, message: message } };
}

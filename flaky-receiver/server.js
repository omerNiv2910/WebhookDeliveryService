// flaky-receiver: a mock webhook subscriber for the webhook delivery assignment.
// No dependencies. Node 18+.
//
// Point a subscription at:  http://receiver:9000/hook/<name>?<behaviour params>
// Every delivery attempt is recorded and can be inspected at GET /received.
//
// Behaviour params (all optional, combine freely):
//   fail_times=N     fail the first N attempts of each event (per <name> + X-Event-Id)
//   fail_status=S    status code used for those failures (default 500)
//   retry_after=SEC  add a Retry-After header (in seconds) to failure responses
//   fail_rate=R      after fail_times, fail randomly with probability R (0..1)
//   delay_ms=MS      wait MS before responding
//   delay_times=N    only apply delay_ms to the first N attempts (default: all)

const http = require('http');
const { URL } = require('url');

const PORT = Number(process.env.PORT || 9000);

// records: { name, event_id, attempt, received_at, responded_status, headers, body }
let records = [];
const attemptCounts = new Map(); // key: name|event_id -> attempts so far

function json(res, status, obj, extraHeaders = {}) {
  const body = JSON.stringify(obj);
  res.writeHead(status, { 'content-type': 'application/json', ...extraHeaders });
  res.end(body);
}

function readBody(req) {
  return new Promise((resolve) => {
    const chunks = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', () => resolve(''));
  });
}

const num = (v, d) => (v === null || v === undefined || v === '' ? d : Number(v));

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const path = url.pathname;

  if (req.method === 'GET' && path === '/health') return json(res, 200, { ok: true });

  if (req.method === 'GET' && path === '/received') {
    const name = url.searchParams.get('name');
    const eventId = url.searchParams.get('event_id');
    const list = records.filter(
      (r) => (!name || r.name === name) && (!eventId || r.event_id === eventId)
    );
    return json(res, 200, { count: list.length, records: list });
  }

  if (req.method === 'DELETE' && path === '/received') {
    records = [];
    attemptCounts.clear();
    return json(res, 200, { ok: true });
  }

  const m = path.match(/^\/hook\/([^/]+)$/);
  if (req.method === 'POST' && m) {
    const name = decodeURIComponent(m[1]);
    const rawBody = await readBody(req);
    let body;
    try { body = JSON.parse(rawBody); } catch { body = rawBody; }

    const eventId = req.headers['x-event-id'] || null;
    const key = `${name}|${eventId}`;
    const attempt = (attemptCounts.get(key) || 0) + 1;
    attemptCounts.set(key, attempt);

    const record = {
      name,
      event_id: eventId,
      attempt,
      received_at: Date.now(),
      responded_status: null,
      headers: req.headers,
      body,
    };
    records.push(record);

    const p = url.searchParams;
    const failTimes = num(p.get('fail_times'), 0);
    const failStatus = num(p.get('fail_status'), 500);
    const retryAfter = p.get('retry_after');
    const failRate = num(p.get('fail_rate'), 0);
    const delayMs = num(p.get('delay_ms'), 0);
    const delayTimes = num(p.get('delay_times'), Infinity);

    if (delayMs > 0 && attempt <= delayTimes) {
      await new Promise((r) => setTimeout(r, delayMs));
    }

    let status = 200;
    if (attempt <= failTimes) status = failStatus;
    else if (failRate > 0 && Math.random() < failRate) status = failStatus;

    record.responded_status = status;
    if (res.destroyed || res.writableEnded) return; // sender gave up (timeout)

    const headers = {};
    if (status >= 400 && retryAfter) headers['retry-after'] = String(retryAfter);
    return json(res, status, { ok: status < 400, attempt }, headers);
  }

  json(res, 404, { error: 'not found' });
});

server.listen(PORT, () => console.log(`flaky-receiver listening on :${PORT}`));

const shutdown = () => server.close(() => process.exit(0));
process.on('SIGTERM', shutdown);
process.on('SIGINT', shutdown);

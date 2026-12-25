# Home assignment: webhook delivery service

Hi Omer, thanks for coming in. As the next step, we’d like you to build a small backend service at home. We’ll then talk it through together in a follow-up interview.

- **Time:** about 4 hours of work. Please don’t go far beyond that, since we care more about your decisions than about polish.
- **Deadline:** within 5 days of receiving this.
- **Stack:** your choice of language, framework and datastore.
- **AI tools:** allowed and expected. Please write in your README where and how you used them. In the follow-up interview we’ll go through the code together, so make sure you understand and can explain every part of it.

## The problem

Build a service that accepts events and delivers them reliably to subscribers over HTTP (webhooks). Subscribers register a URL and the event types they care about. When an event comes in, every matching subscriber should receive it, even if their endpoint is slow, flaky or temporarily down, and even if your service crashes in the middle.

## API

These endpoints and shapes are fixed, because we test them automatically. Please follow them exactly.

**`POST /subscriptions`**: register a subscriber.

```json
{ "url": "http://receiver:9000/hook/a", "event_types": ["order.created", "order.paid"] }
```

Returns `201` with `{ "id": "<subscription id>" }`. Returns `400` if `url` is missing or `event_types` is missing or empty.

**`POST /events`**: submit an event.

```json
{ "id": "evt_123", "type": "order.created", "payload": { "any": "json" } }
```

Returns `202` with `{ "id": "evt_123" }` as soon as the event is safely accepted. Delivery happens in the background. The `id` is chosen by the caller and is an **idempotency key**: if the same `id` is submitted again (including concurrently), respond `200` or `202`, but don’t deliver it again.

**`GET /events/{id}/deliveries`**: delivery status for an event.

```json
{
  "event_id": "evt_123",
  "deliveries": [
    { "subscription_id": "...", "status": "pending", "attempts": 2, "last_error": "HTTP 503" }
  ]
}
```

`status` is one of `pending`, `delivered` or `failed`. There is one entry per matching subscriber. Returns `404` for an unknown event id.

**`GET /health`**: returns `200` once the service is ready to accept requests.

## Delivery rules

1. **Request format:** each delivery is a `POST` to the subscriber’s URL. The body is the event’s `payload` as JSON, with headers `Content-Type: application/json` and `X-Event-Id: <event id>`.
2. **Success:** any `2xx` response means the delivery is done.
3. **Retries:** retry on `5xx`, timeouts and connection errors, with exponential backoff. The wait before attempt *n+1* is `RETRY_BASE_DELAY_MS × 2^(n−1)` (e.g. 1s, 2s, 4s, 8s). Small jitter is fine.
4. **Rate limiting:** on `429`, wait for the `Retry-After` header (in seconds) before retrying. If the header is missing, use normal backoff.
5. **Permanent failures:** any other `4xx` is permanent. Mark the delivery `failed` without retrying.
6. **Giving up:** after `MAX_ATTEMPTS` total attempts, mark the delivery `failed`.
7. **Timeouts:** each attempt times out after `DELIVERY_TIMEOUT_MS`.
8. **Isolation:** a slow or failing subscriber must not delay deliveries to other subscribers.
9. **Crash safety:** if your service is killed (SIGKILL, no graceful shutdown) and restarted, pending deliveries must continue, and no accepted event may be lost. At-least-once delivery is fine. Exactly-once is not required.

## Configuration

Read these environment variables, with these defaults:

| Variable | Default | Meaning |
| --- | --- | --- |
| `RETRY_BASE_DELAY_MS` | `1000` | Base delay for exponential backoff |
| `DELIVERY_TIMEOUT_MS` | `5000` | Timeout for a single delivery attempt |
| `MAX_ATTEMPTS` | `5` | Total attempts before giving up |

Our test run overrides them with smaller values, so please don’t hard-code timings.

## Run contract

This part is strict. If the service doesn’t start this way, we can’t evaluate it.

- Submit a git repo with a `docker-compose.yml` at its root.
- **`docker compose up --build` must start everything**, with no manual steps, local installs, migrations to run by hand or seed scripts. A database, queue or anything else you need runs inside the compose setup.
- Your service is a compose service named **`app`**, published on **`localhost:8080`**.
- `GET /health` must return `200` within 60 seconds of startup.
- Include the test receiver (below) as a compose service named **`receiver`**, built from `./flaky-receiver` and published on port `9000`.
- Your own tests run with `docker compose run --rm tests` (a compose service named `tests`).

## The test receiver

We’ve attached `flaky-receiver`, a small mock subscriber. Put it in your repo as `./flaky-receiver` and don’t modify it, since we use the same receiver when we evaluate. You can control its behaviour through the subscription URL, for example `http://receiver:9000/hook/b?fail_times=2` fails twice and then succeeds. It also records every attempt it receives, which you can inspect at `GET http://localhost:9000/received`. Its README has the details.

## What to submit

A link to the git repo (or a zip), containing:

- The service and `docker-compose.yml`, as described above.
- Tests that run with `docker compose run --rm tests`.
- A `README.md` with:
  - Your design: how events flow, where state lives, how retries are scheduled.
  - The trade-offs you made and what you’d do differently with more time.
  - Known limitations.
  - Where you used AI tools.

## Optional extras

Only if you have time left. None of these are required.

- Deliver events to each subscriber in the order they were received, even with retries.
- Sign payloads with HMAC so subscribers can verify them.
- Make it safe to run 2 instances of `app` at the same time.

## What happens next

We’ll run an automated test suite against your service, covering every rule in this brief, including killing your service in the middle of delivering. Then we’ll meet for about 45 minutes. You’ll walk us through your design and code, and we’ll discuss how you’d extend and scale it.

If anything in this brief is unclear, email me. Asking is fine, and so is making a reasonable assumption and writing it down in your README.

Good luck!
